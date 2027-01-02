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
  prepare: element("prepare", HTMLButtonElement),
  start: element("start", HTMLButtonElement),
  stop: element("stop", HTMLButtonElement),
  prev: element("prev", HTMLButtonElement),
  next: element("next", HTMLButtonElement),
  reset: element("reset", HTMLButtonElement),
  language: element("language", HTMLButtonElement),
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
  movieURLs: string[] = [],
  timer: number | null = null,
  ready = false,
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
  prepare: "Prepare",
  start: "Open PiP",
  stop: "Stop",
  limitations:
    "Use Safari on iPhone. Move and resize using system PiP controls. Prepare again after changing pages.",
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
  ready: ["準備完了。PiPで表示を押してください。", "Ready. Tap Open PiP."],
  unsupported: [
    "このブラウザでは選択した方式を利用できません。",
    "This browser does not support the selected method.",
  ],
  active: ["PiP表示中", "PiP active"],
  stopped: ["表示を終了しました。", "Stopped."],
  failed: [
    "表示できませんでした。方式を変えて再試行してください。",
    "Could not display. Try another method.",
  ],
  changed: [
    "表示するページが変わりました。再準備してください。",
    "Page changed. Prepare again.",
  ],
};
/** Localize labels without changing editing or playback state. */
function localize() {
  document.documentElement.lang = lang;
  $("language").textContent = lang === "ja" ? "English" : "日本語";
  for (const e of document.querySelectorAll<HTMLElement>("[data-t]")) {
    const key = e.dataset.t ?? "";
    if (Object.hasOwn(en, key))
      e.textContent = lang === "ja" ? ja[key] : en[key as keyof typeof en];
  }
  render();
}
type StatusKey = keyof typeof messages | "";
function status(key: StatusKey) {
  $("status").textContent = key ? messages[key][lang === "ja" ? 0 : 1] : "";
}
/** Synchronize buttons with the current resource generation and actual PiP events. */
function controls() {
  $("prepare").disabled = !images.length || loading || preparing || inPiP;
  $("start").disabled = !ready || preparing || loading || inPiP;
  $("stop").disabled = !ready && !preparing && !inPiP;
  $("files").disabled = loading || images.length >= MAX_IMAGES;
  $("prev").disabled = preparing || page === 0;
  $("next").disabled = preparing || page >= flatten(images).length - 1;
}
/** Stop playback, release all tracks/URLs, and invalidate outstanding completion callbacks. */
function stopPlayback(message: StatusKey = "") {
  generation++;
  ready = false;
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
  movieURLs.forEach((url) => URL.revokeObjectURL(url));
  movieURLs = [];
  for (const action of ["previoustrack", "nexttrack"] as const) {
    try {
      navigator.mediaSession?.setActionHandler(action, null);
    } catch {}
  }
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
  const p = pages[page],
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
  [output.width, output.height] = outputSize(r - l, b - t);
  context(output).drawImage(
    img,
    l,
    t,
    r - l,
    b - t,
    0,
    0,
    output.width,
    output.height,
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
$("prev").onclick = () => {
  if (page > 0) {
    page--;
    edit();
  }
};
$("next").onclick = () => {
  if (page < flatten(images).length - 1) {
    page++;
    edit();
  }
};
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
$("prepare").onclick = async () => {
  stopPlayback();
  const id = generation;
  preparing = true;
  controls();
  status("preparing");
  try {
    if (!output.captureStream) throw Error("unsupported");
    // Continuous duplicate frames keep a static reference available to media pipelines.
    const frame = document.createElement("canvas");
    frame.width = Math.max(2, Math.ceil(output.width / 2) * 2);
    frame.height = Math.max(2, Math.ceil(output.height / 2) * 2);
    const ctx = context(frame);
    const draw = () => {
      ctx.fillStyle = "#000";
      ctx.fillRect(0, 0, frame.width, frame.height);
      const scale = Math.min(
        frame.width / output.width,
        frame.height / output.height,
      );
      const w = output.width * scale;
      const h = output.height * scale;
      ctx.drawImage(output, (frame.width - w) / 2, (frame.height - h) / 2, w, h);
    };
    draw();
    stream = frame.captureStream(10);
    timer = window.setInterval(draw, 100);
    if ($("mode").value === "live") {
      video.srcObject = stream;
    } else {
      const mime = [
        "video/mp4;codecs=avc1.42E01E",
        "video/mp4",
        "video/webm;codecs=vp8",
        "video/webm",
      ].find((m) => globalThis.MediaRecorder?.isTypeSupported(m));
      if (!mime) throw Error("unsupported");
      const selectedPage = page;
      const total = flatten(images).length;
      for (let i = 0; i < total; i++) {
        page = i;
        renderOutput();
        draw();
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
        if (!blob.size) throw Error("empty recording");
        movieURLs.push(URL.createObjectURL(blob));
      }
      page = selectedPage;
      renderOutput();
      if (timer !== null) clearInterval(timer);
      timer = null;
      stream?.getTracks().forEach((t) => t.stop());
      stream = null;
      record = null;
      video.src = movieURLs[page];
      for (const [action, delta] of [
        ["previoustrack", -1],
        ["nexttrack", 1],
      ] as const) {
        try {
          navigator.mediaSession?.setActionHandler(action, () => {
            if (!ready || id !== generation) return;
            const target = page + delta;
            if (target < 0 || target >= movieURLs.length) return;
            page = target;
            renderOutput();
            controls();
            video.src = movieURLs[page];
            video.play().catch(() => {
              if (id === generation) status("failed");
            });
          });
        } catch {}
      }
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
        video.load();
      });
    }
    if (id !== generation) return;
    video.hidden = false;
    output.hidden = true;
    ready = true;
    status("ready");
  } catch {
    if (id === generation) stopPlayback("unsupported");
  } finally {
    if (id === generation) {
      preparing = false;
      controls();
    }
  }
};
/** Start directly inside the user's click to preserve Safari activation. */
$("start").onclick = () => {
  if (!ready) return;
  const id = generation;
  try {
    video.play().catch(() => {
      if (id === generation) stopPlayback("failed");
    });
    if (
      video.webkitSupportsPresentationMode?.("picture-in-picture") &&
      video.webkitSetPresentationMode
    )
      video.webkitSetPresentationMode("picture-in-picture");
    else if (video.requestPictureInPicture)
      video.requestPictureInPicture().catch(() => {
        if (id === generation) stopPlayback("failed");
      });
    else stopPlayback("unsupported");
  } catch {
    stopPlayback("failed");
  }
};
function pipChanged() {
  inPiP =
    video.webkitPresentationMode === "picture-in-picture" ||
    document.pictureInPictureElement === video;
  if (inPiP) status("active");
  else if (ready) status("ready");
  controls();
}
for (const e of [
  "webkitpresentationmodechanged",
  "enterpictureinpicture",
  "leavepictureinpicture",
])
  video.addEventListener(e, pipChanged);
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
localize();
