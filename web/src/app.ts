import {
  MAX_IMAGES,
  fullCrop,
  moveCrop,
  moveCut,
  even,
  bounds,
  flatten,
  outputSize,
} from "./geometry.ts";
import type { Rectangle } from "./geometry.ts";
import { encodePages, pageTime, timePage } from "./page-video.ts";
type SafariVideo = HTMLVideoElement & {
  webkitPresentationMode?: "inline" | "picture-in-picture" | "fullscreen";
  webkitSupportsPresentationMode?: (mode: "picture-in-picture") => boolean;
  webkitSetPresentationMode?: (mode: "inline" | "picture-in-picture") => void;
};
interface ImageItem {
  file: File;
  url: string;
  img: HTMLImageElement;
  fingerprint: string;
  crop: Rectangle;
  cuts: number[];
  overlap: number;
}
interface Drag {
  id: number;
  item: ImageItem;
  x: number;
  y: number;
  crop: Rectangle;
  cuts: number[];
  handle: string;
  cut: number;
}
function element<T extends HTMLElement>(id: string, kind: { new (): T }): T {
  const node = document.getElementById(id);
  if (!(node instanceof kind)) throw Error(`Missing or invalid element: ${id}`);
  return node;
}
const elements = {
  preview: element("preview", HTMLCanvasElement),
  output: element("output", HTMLCanvasElement),
  video: element("video", HTMLVideoElement),
  files: element("files", HTMLInputElement),
  count: element("count", HTMLInputElement),
  overlap: element("overlap", HTMLInputElement),
  mode: element("mode", HTMLSelectElement),
  start: element("start", HTMLButtonElement),
  stop: element("stop", HTMLButtonElement),
  prev: element("prev", HTMLButtonElement),
  next: element("next", HTMLButtonElement),
  reset: element("reset", HTMLButtonElement),
  language: element("language", HTMLButtonElement),
  "android-link": element("android-link", HTMLAnchorElement),
  "platform-note": element("platform-note", HTMLDetailsElement),
  gallery: element("gallery", HTMLElement),
  empty: element("empty", HTMLElement),
  editor: element("editor", HTMLElement),
  status: element("status", HTMLElement),
  "count-value": element("count-value", HTMLOutputElement),
  "overlap-value": element("overlap-value", HTMLOutputElement),
  "overlap-row": element("overlap-row", HTMLElement),
  "page-hint": element("page-hint", HTMLElement),
  page: element("page", HTMLOutputElement),
};
const $ = <K extends keyof typeof elements>(id: K) => elements[id];
const preview = $("preview"),
  output = $("output"),
  video: SafariVideo = $("video");
function context(canvas: HTMLCanvasElement): CanvasRenderingContext2D {
  const ctx = canvas.getContext("2d");
  if (!ctx) throw Error("Canvas unavailable");
  return ctx;
}
let images: ImageItem[] = [],
  active = 0,
  page = 0,
  generation = 0,
  loading = false,
  preparing = false;
let stream: MediaStream | null = null,
  record: MediaRecorder | null = null,
  movieURL: string | null = null,
  timer: number | null = null,
  ready = false,
  pagedMovie = false,
  opening = false,
  openingTimeout: number | null = null,
  openingAttempt = 0,
  inPiP = false,
  drag: Drag | null = null;
let lang = navigator.language.startsWith("ja") ? "ja" : "en";
const en = {
  images: "Images",
  add: "+ Add images",
  empty: "Select up to 16 images",
  crop: "Crop",
  reset: "Reset",
  hint: "Drag the edges or corners to crop, or drag inside to move.",
  pages: "Pages",
  overlap: "Overlap",
  divider: "Drag the yellow dividers to adjust page boundaries.",
  overlay: "Overlay preview",
  method: "Method",
  record: "Video (recommended)",
  live: "Live (experimental)",
  start: "Display",
  stop: "Stop",
  platform: "Browser support & Android app",
  platformHint:
    "We recommend Safari on iPhone. The web edition uses system Picture in Picture (PiP). Controls such as page navigation differ on Android; we recommend the native app instead.",
  androidLink: "Android app & download",
  usageTitle: "Display and page navigation",
  startHint:
    "Tap Display to prepare the video and start PiP. If your browser requires another tap, tap Display again.",
  pageNavigation:
    "In video mode, each 10-second skip in PiP changes one page when the controls are available. If they are missing, select a page here and display it again.",
  pipLimits:
    "Controls, movement and resizing depend on your OS and browser. Pages with different aspect ratios may have black margins.",
  privacy: "Images are processed on your device and cleared when you reload.",
};
const ja: Record<string, string> = Object.fromEntries(
  [...document.querySelectorAll<HTMLElement>("[data-t]")].map((e) => [
    e.dataset.t ?? "",
    e.textContent ?? "",
  ]),
);
const messages = {
  loading: ["画像を読み込み中…", "Loading images…"],
  invalid: [
    "画像を読み込めませんでした。既存の選択は保持されます。",
    "Could not load images. Previous selection retained.",
  ],
  limit: ["最大16枚、各64MiBまでです。", "Limit: 16 images, 64 MiB each."],
  preparing: ["表示用動画を準備中…", "Preparing video…"],
  opening: ["PiPを開始中…", "Opening PiP…"],
  retry: [
    "準備完了。ブラウザの制限により、もう一度「表示」を押してください。",
    "Ready. Your browser requires another tap on Display.",
  ],
  ready: [
    "準備完了。「表示」で再開できます。",
    "Ready. Tap Display to reopen.",
  ],
  unsupported: [
    "このブラウザでは選択した方式を利用できません。",
    "This browser does not support the selected method.",
  ],
  active: ["PiP表示中", "PiP active"],
  stopped: ["表示を終了しました。", "Stopped."],
  failed: [
    "表示できませんでした。「表示」を再試行するか、方式を変えてください。",
    "Could not display. Tap Display again or try another method.",
  ],
  pageUnsupported: [
    "このブラウザではPiP内ページ送りを利用できません。ページを変更して再表示してください。",
    "PiP page navigation is unavailable. Change pages here and display again.",
  ],
  changed: [
    "表示するページが変わりました。「表示」を押してください。",
    "Page changed. Tap Display again.",
  ],
};
/** Localize labels without changing editing or playback state. */
function localize() {
  document.documentElement.lang = lang;
  $("language").textContent = lang === "ja" ? "English" : "日本語";
  $("android-link").href =
    lang === "ja"
      ? "https://0divideerror.github.io/imageoverlay-site/"
      : "https://0divideerror.github.io/imageoverlay-site/en/";
  for (const e of document.querySelectorAll<HTMLElement>("[data-t]")) {
    const key = e.dataset.t ?? "";
    if (Object.hasOwn(en, key))
      e.textContent = lang === "ja" ? ja[key] : en[key as keyof typeof en];
  }
  status(currentStatus);
  render();
}
type StatusKey = keyof typeof messages | "";
let currentStatus: StatusKey = "";
function status(key: StatusKey) {
  currentStatus = key;
  $("status").textContent = key ? messages[key][lang === "ja" ? 0 : 1] : "";
}
/** Synchronize buttons with the current resource generation and actual PiP events. */
function controls() {
  $("start").disabled =
    !images.length || loading || preparing || opening || inPiP;
  $("stop").disabled = !ready && !preparing && !opening && !inPiP;
  $("files").disabled = loading || images.length >= MAX_IMAGES;
  $("prev").disabled = page === 0;
  $("next").disabled = page >= flatten(images).length - 1;
}
function finishOpening() {
  opening = false;
  if (openingTimeout !== null) clearTimeout(openingTimeout);
  openingTimeout = null;
}
/** Stop playback, release all tracks/URLs, and invalidate outstanding completion callbacks. */
function stopPlayback(message: StatusKey = "") {
  generation++;
  finishOpening();
  ready = false;
  pagedMovie = false;
  video.loop = true;
  preparing = false;
  inPiP = false;
  if (timer !== null) clearInterval(timer);
  timer = null;
  if (record && record.state !== "inactive") {
    try {
      record.stop();
    } catch {}
  }
  record = null;
  if (document.pictureInPictureElement === video)
    document.exitPictureInPicture().catch(() => {});
  if (video.webkitPresentationMode === "picture-in-picture")
    try {
      video.webkitSetPresentationMode?.("inline");
    } catch {}
  video.pause();
  video.srcObject = null;
  video.removeAttribute("src");
  video.load();
  stream?.getTracks().forEach((t) => t.stop());
  stream = null;
  if (movieURL) URL.revokeObjectURL(movieURL);
  movieURL = null;
  video.hidden = true;
  output.hidden = false;
  status(message);
  controls();
}
/** Add a batch atomically. Decode within explicit input limits and keep only browser-owned files. */
$("files").addEventListener("change", async () => {
  const files = Array.from($("files").files ?? []);
  $("files").value = "";
  if (!files.length) return;
  if (
    images.length + files.length > MAX_IMAGES ||
    files.some((f) => f.size > 64 * 1024 * 1024)
  ) {
    status("limit");
    return;
  }
  loading = true;
  controls();
  status("loading");
  const pending: ImageItem[] = [];
  try {
    for (const file of files) {
      const fingerprint = [file.name, file.size, file.lastModified].join("\0");
      if ([...images, ...pending].some((x) => x.fingerprint === fingerprint))
        continue;
      const url = URL.createObjectURL(file),
        img = new Image();
      try {
        img.src = url;
        await img.decode();
        if (
          !img.naturalWidth ||
          !img.naturalHeight ||
          Math.max(img.naturalWidth, img.naturalHeight) > 65536 ||
          img.naturalWidth * img.naturalHeight > 100000000
        )
          throw Error("size");
      } catch (e) {
        URL.revokeObjectURL(url);
        throw e;
      }
      pending.push({
        file,
        url,
        img,
        fingerprint,
        crop: fullCrop(),
        cuts: [],
        overlap: 0,
      });
    }
    if (pending.length) {
      stopPlayback();
      active = images.length;
      images.push(...pending);
      page = 0;
    }
    status("");
  } catch {
    pending.forEach((x) => URL.revokeObjectURL(x.url));
    status("invalid");
  } finally {
    loading = false;
    render();
  }
});
/** Render the image management controls; preserve edits across reorder and removal. */
function renderGallery() {
  const gallery = $("gallery");
  gallery.replaceChildren();
  images.forEach((item, i) => {
    const card = document.createElement("div");
    card.className = "thumb" + (i === active ? " active" : "");
    const edit = document.createElement("button"),
      img = document.createElement("img");
    img.src = item.url;
    img.alt = item.file.name;
    edit.append(img, document.createTextNode(String(i + 1)));
    edit.setAttribute("aria-label", item.file.name);
    edit.setAttribute("aria-pressed", String(i === active));
    edit.onclick = () => {
      if (!loading) {
        active = i;
        render();
      }
    };
    const actions = document.createElement("div");
    actions.className = "actions";
    const action = (
      label: string,
      aria: string,
      disabled: boolean,
      fn: () => void,
    ) => {
      const b = document.createElement("button");
      b.textContent = label;
      b.setAttribute("aria-label", aria);
      b.disabled = disabled || loading;
      b.onclick = fn;
      actions.append(b);
    };
    function reorder(j: number) {
      if (loading) return;
      stopPlayback("changed");
      [images[i], images[j]] = [images[j], images[i]];
      active = images.indexOf(item);
      page = 0;
      render();
    }
    action("←", "Move earlier", i === 0, () => reorder(i - 1));
    action("→", "Move later", i === images.length - 1, () => reorder(i + 1));
    action("×", "Remove image", false, () => {
      if (loading) return;
      stopPlayback();
      const edited = images[active];
      URL.revokeObjectURL(item.url);
      images.splice(i, 1);
      active = Math.max(0, images.indexOf(edited));
      page = 0;
      render();
    });
    card.append(edit, actions);
    gallery.append(card);
  });
}
/** Draw editor guide in source-normalized coordinates and the independently selected page. */
function renderPreview() {
  const item = images[active];
  if (!item) return;
  const { img, crop, cuts } = item,
    s = Math.min(640 / img.naturalWidth, 640 / img.naturalHeight, 1);
  preview.width = Math.max(1, Math.round(img.naturalWidth * s));
  preview.height = Math.max(1, Math.round(img.naturalHeight * s));
  const w = preview.width,
    h = preview.height,
    [l, t, r, b] = crop,
    ctx = context(preview);
  ctx.drawImage(img, 0, 0, w, h);
  ctx.fillStyle = "#0008";
  ctx.fillRect(0, 0, w, t * h);
  ctx.fillRect(0, b * h, w, h - b * h);
  ctx.fillRect(0, t * h, l * w, (b - t) * h);
  ctx.fillRect(r * w, t * h, w - r * w, (b - t) * h);
  ctx.strokeStyle = "#fff";
  ctx.lineWidth = 2;
  ctx.strokeRect(l * w, t * h, (r - l) * w, (b - t) * h);
  ctx.fillStyle = "#fff";
  for (const x of [l, (l + r) / 2, r])
    for (const y of [t, (t + b) / 2, b])
      if (x !== (l + r) / 2 || y !== (t + b) / 2)
        ctx.fillRect(x * w - 4, y * h - 4, 8, 8);
  ctx.strokeStyle = "#ffda4e";
  for (const cut of cuts) {
    ctx.beginPath();
    ctx.moveTo(l * w, (t + (b - t) * cut) * h);
    ctx.lineTo(r * w, (t + (b - t) * cut) * h);
    ctx.stroke();
  }
  $("count").value = String(cuts.length + 1);
  $("count-value").textContent = String(cuts.length + 1);
  $("overlap").value = String(item.overlap);
  $("overlap-value").textContent = item.overlap + "%";
  $("overlap-row").hidden = $("page-hint").hidden = !cuts.length;
  $("reset").disabled = crop.every((v, i) => v === fullCrop()[i]);
}
function renderOutput() {
  const pages = flatten(images);
  page = Math.min(Math.max(0, page), Math.max(0, pages.length - 1));
  $("page").textContent = pages.length
    ? page + 1 + " / " + pages.length
    : "0 / 0";
  if (!pages.length) {
    output.width = 1;
    output.height = 1;
    return;
  }
  drawPage(output, page);
}
/** Draw one cropped page, optionally contained in a fixed video canvas. */
function drawPage(canvas: HTMLCanvasElement, index: number, fixed = false) {
  const p = flatten(images)[index],
    im = images[p.image],
    img = im.img;
  const [l, t, r, b] = bounds(
    im.crop,
    im.cuts,
    im.overlap,
    p.page,
    img.naturalWidth,
    img.naturalHeight,
  );
  if (!fixed) [canvas.width, canvas.height] = outputSize(r - l, b - t);
  const ctx = context(canvas);
  const scale = Math.min(canvas.width / (r - l), canvas.height / (b - t));
  const w = fixed ? (r - l) * scale : canvas.width;
  const h = fixed ? (b - t) * scale : canvas.height;
  ctx.fillStyle = "#000";
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.drawImage(
    img,
    l,
    t,
    r - l,
    b - t,
    (canvas.width - w) / 2,
    (canvas.height - h) / 2,
    w,
    h,
  );
}
function render() {
  renderGallery();
  $("empty").hidden = !!images.length;
  $("editor").hidden = !images.length;
  renderPreview();
  renderOutput();
  controls();
}
function edit() {
  stopPlayback("changed");
  renderPreview();
  renderOutput();
  controls();
}
$("reset").onclick = () => {
  images[active].crop = fullCrop();
  edit();
};
$("count").oninput = () => {
  images[active].cuts = even(+$("count").value);
  page = 0;
  edit();
};
$("overlap").oninput = () => {
  images[active].overlap = +$("overlap").value;
  edit();
};
/** Page buttons share the prepared timeline instead of tearing down PiP. */
function selectPage(target: number) {
  if (target < 0 || target >= flatten(images).length || target === page) return;
  page = target;
  if (ready && pagedMovie) {
    video.pause();
    video.currentTime = pageTime(page);
    renderOutput();
    controls();
  } else edit();
}
$("prev").onclick = () => selectPage(page - 1);
$("next").onclick = () => selectPage(page + 1);
$("mode").onchange = () => stopPlayback("changed");
/** Resolve a pointer to the closest crop handle or divider, then use the initial crop for the entire gesture. */
function point(e: PointerEvent) {
  const rect = preview.getBoundingClientRect();
  return [
    (e.clientX - rect.left) / rect.width,
    (e.clientY - rect.top) / rect.height,
    20 / rect.width,
    20 / rect.height,
  ];
}
preview.onpointerdown = (e) => {
  if (loading || drag || !images.length) return;
  const item = images[active],
    [x, y, ex, ey] = point(e),
    [l, t, r, b] = item.crop;
  if (x < l - ex || x > r + ex || y < t - ey || y > b + ey) return;
  const horizontal =
    Math.abs(x - l) < ex ? "w" : Math.abs(x - r) < ex ? "e" : "";
  const vertical = Math.abs(y - t) < ey ? "n" : Math.abs(y - b) < ey ? "s" : "";
  const cut =
    !horizontal && !vertical
      ? item.cuts.findIndex((c) => Math.abs(y - (t + (b - t) * c)) < ey / 2)
      : -1;
  drag = {
    id: e.pointerId,
    item,
    x,
    y,
    crop: [...item.crop],
    cuts: [...item.cuts],
    handle: horizontal + vertical || "move",
    cut,
  };
  preview.setPointerCapture(e.pointerId);
  stopPlayback("changed");
};
preview.onpointermove = (e) => {
  if (!drag || drag.id !== e.pointerId || drag.item !== images[active]) return;
  const [x, y] = point(e),
    d = drag;
  if (d.cut >= 0)
    d.item.cuts = moveCut(
      d.cuts,
      d.cut,
      (y - d.crop[1]) / (d.crop[3] - d.crop[1]),
    );
  else d.item.crop = moveCrop(d.crop, d.handle, x - d.x, y - d.y);
  renderPreview();
  renderOutput();
};
preview.onpointerup = preview.onpointercancel = () => {
  drag = null;
  controls();
};
/** Record a bounded local stream or attach it directly. No image bytes leave the browser. */
async function prepareAndOpen() {
  stopPlayback();
  const id = generation;
  preparing = true;
  controls();
  status("preparing");
  try {
    const total = flatten(images).length;
    if ($("mode").value === "record" && total > 1) {
      const frame = document.createElement("canvas");
      frame.width = Math.max(2, Math.ceil(output.width / 2) * 2);
      frame.height = Math.max(2, Math.ceil(output.height / 2) * 2);
      try {
        const blob = await encodePages(
          frame,
          total,
          (index) => drawPage(frame, index, true),
          () => id === generation,
        );
        if (id !== generation) return;
        movieURL = URL.createObjectURL(blob);
        pagedMovie = true;
        video.loop = false;
        video.src = movieURL;
        video.load();
        // Safari's tested seek workflow starts decoding before the first seek.
        video.play().catch(() => {});
      } catch {
        if (id !== generation) return;
        // Preserve the existing single-page mode when AVC encoding fails.
        status("pageUnsupported");
      }
    }
    if (!pagedMovie) {
      if (!output.captureStream) throw Error("unsupported");
      // Continuous duplicate frames keep a static reference available to media pipelines.
      const frame = document.createElement("canvas");
      frame.width = Math.max(2, Math.ceil(output.width / 2) * 2);
      frame.height = Math.max(2, Math.ceil(output.height / 2) * 2);
      const ctx = context(frame);
      const draw = () => {
        ctx.fillStyle = "#000";
        ctx.fillRect(0, 0, frame.width, frame.height);
        ctx.drawImage(output, 0, 0, frame.width, frame.height);
      };
      draw();
      stream = frame.captureStream(10);
      timer = window.setInterval(draw, 100);
      if ($("mode").value === "live") {
        video.srcObject = stream;
        // Start decoding while the original user gesture is still active.
        video.play().catch(() => {});
      } else {
        const mime = [
          "video/mp4;codecs=avc1.42E01E",
          "video/mp4",
          "video/webm;codecs=vp8",
          "video/webm",
        ].find((m) => globalThis.MediaRecorder?.isTypeSupported(m));
        if (!mime) throw Error("unsupported");
        const rec = new MediaRecorder(stream, {
          mimeType: mime,
          videoBitsPerSecond: 1500000,
        });
        record = rec;
        const chunks: Blob[] = [];
        rec.ondataavailable = (e) => {
          if (e.data.size) chunks.push(e.data);
        };
        const blob = await new Promise<Blob>((resolve, reject) => {
          rec.onerror = () => reject(Error("recording failed"));
          rec.onstop = () => resolve(new Blob(chunks, { type: rec.mimeType }));
          rec.start();
          setTimeout(() => {
            if (rec.state === "recording") rec.stop();
          }, 4000);
        });
        if (id !== generation) return;
        if (timer !== null) clearInterval(timer);
        stream?.getTracks().forEach((t) => t.stop());
        stream = null;
        record = null;
        if (!blob.size) throw Error("empty recording");
        movieURL = URL.createObjectURL(blob);
        video.src = movieURL;
        video.load();
      }
    }
    // Live streams can also need a moment before PiP becomes available.
    await new Promise<void>((resolve, reject) => {
      if (video.readyState >= 2) {
        resolve();
        return;
      }
      const onReady = () => {
        clearTimeout(timeout);
        resolve();
      };
      const timeout = setTimeout(() => {
        video.removeEventListener("loadeddata", onReady);
        reject(Error("frame timeout"));
      }, 8000);
      video.addEventListener("loadeddata", onReady, { once: true });
    });
    if (id !== generation) return;
    if (pagedMovie) {
      video.pause();
      video.currentTime = pageTime(page);
      await new Promise<void>((resolve, reject) => {
        if (!video.seeking) {
          resolve();
          return;
        }
        const done = () => {
          clearTimeout(timeout);
          resolve();
        };
        const timeout = setTimeout(() => {
          video.removeEventListener("seeked", done);
          reject(Error("seek timeout"));
        }, 8000);
        video.addEventListener("seeked", done, { once: true });
      });
      if (id !== generation) return;
    }
    video.hidden = false;
    output.hidden = true;
    ready = true;
  } catch {
    if (id === generation) stopPlayback("unsupported");
  } finally {
    if (id === generation) {
      preparing = false;
      controls();
    }
  }
  if (id === generation && ready) openPiP(true);
}
function actualPiP() {
  return (
    video.webkitPresentationMode === "picture-in-picture" ||
    document.pictureInPictureElement === video
  );
}
/** Try after preparation; a browser may still require a fresh user gesture. */
function openPiP(automatic: boolean) {
  if (!ready || opening || inPiP) return;
  const id = generation,
    attempt = ++openingAttempt;
  opening = true;
  status("opening");
  controls();
  const current = () => id === generation && attempt === openingAttempt;
  const rejected = () => {
    if (!current() || !opening) return;
    if (actualPiP()) {
      pipChanged();
      return;
    }
    finishOpening();
    video.pause();
    // Keep the prepared video so a fresh tap can retry without recording again.
    status(automatic ? "retry" : "failed");
    controls();
  };
  openingTimeout = window.setTimeout(rejected, 3000);
  try {
    const safari =
      video.webkitSupportsPresentationMode?.("picture-in-picture") &&
      video.webkitSetPresentationMode;
    if (!safari && !video.requestPictureInPicture) {
      stopPlayback("unsupported");
      return;
    }
    video.play().catch(rejected);
    if (safari) {
      video.webkitSetPresentationMode?.("picture-in-picture");
      if (actualPiP()) pipChanged();
    } else {
      video.requestPictureInPicture().then(() => {
        if (current() && actualPiP()) pipChanged();
        else if (!ready && document.pictureInPictureElement === video)
          document.exitPictureInPicture().catch(() => {});
      }, rejected);
    }
  } catch {
    rejected();
  }
}
$("start").onclick = () => {
  if (ready) openPiP(false);
  else if (!preparing && images.length) void prepareAndOpen();
};
function pipChanged() {
  if (!ready) return;
  inPiP = actualPiP();
  if (inPiP) {
    finishOpening();
    if (pagedMovie) video.pause();
    status(
      !pagedMovie && $("mode").value === "record" && flatten(images).length > 1
        ? "pageUnsupported"
        : "active",
    );
  } else if (!opening) status("ready");
  controls();
}
for (const e of [
  "webkitpresentationmodechanged",
  "enterpictureinpicture",
  "leavepictureinpicture",
])
  video.addEventListener(e, pipChanged);
/** Native skip controls seek the same fixed-size video while it is paused. */
video.addEventListener("seeked", () => {
  if (!ready || !pagedMovie || !Number.isFinite(video.currentTime)) return;
  page = timePage(video.currentTime, flatten(images).length);
  // At the OS seek limits, return to the center so the next opposite skip
  // still moves exactly one page.
  if (video.currentTime === 0 || video.currentTime >= video.duration)
    video.currentTime = pageTime(page);
  renderOutput();
  controls();
});
video.addEventListener("play", () => {
  if (ready && pagedMovie && inPiP) video.pause();
});
$("stop").onclick = () => stopPlayback("stopped");
$("language").onclick = () => {
  lang = lang === "ja" ? "en" : "ja";
  localize();
};
window.addEventListener("pagehide", () => {
  stopPlayback();
  images.forEach((x) => URL.revokeObjectURL(x.url));
  images = [];
});
// The Android app recommendation is expanded only on initial Android visits.
$("platform-note").open = /Android/i.test(navigator.userAgent);
localize();
