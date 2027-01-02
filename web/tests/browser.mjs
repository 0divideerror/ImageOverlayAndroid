/** Exercise the production build, using synthetic images and no external services. */
import assert from "node:assert/strict";
import { crc32, deflateSync } from "node:zlib";
import { chromium } from "playwright";

function png(width, height, rgb) {
  function chunk(name, data) {
    const type = Buffer.from(name);
    const header = Buffer.alloc(4);
    header.writeUInt32BE(data.length);
    const crc = Buffer.alloc(4);
    crc.writeUInt32BE(crc32(Buffer.concat([type, data])));
    return Buffer.concat([header, type, data, crc]);
  }
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width);
  header.writeUInt32BE(height, 4);
  header[8] = 8;
  header[9] = 2;
  const row = Buffer.alloc(1 + width * 3);
  for (let x = 0; x < width; x++) row.set(rgb, 1 + x * 3);
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk("IHDR", header),
    chunk("IDAT", deflateSync(Buffer.concat(Array(height).fill(row)))),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

const browser = await chromium.launch();
try {
  const page = await browser.newPage({
    viewport: { width: 390, height: 844 },
    locale: "ja-JP",
  });
  const errors = [];
  page.on("pageerror", (error) => errors.push(String(error)));
  const requests = [];
  page.on("request", (r) => requests.push(r.url()));
  const port = 8123;
  // Exercise the app lifecycle without relying on headless Chromium's native PiP window.
  await page.addInitScript(() => {
    let active = null;
    window.pipTest = { attempts: 0, rejectNext: false };
    Object.defineProperty(document, "pictureInPictureElement", {
      get: () => active,
      configurable: true,
    });
    HTMLVideoElement.prototype.requestPictureInPicture = async function () {
      window.pipTest.attempts++;
      if (window.pipTest.rejectNext) {
        window.pipTest.rejectNext = false;
        throw new DOMException(
          "Fresh user gesture required",
          "NotAllowedError",
        );
      }
      active = this;
      this.dispatchEvent(new Event("enterpictureinpicture"));
      return {};
    };
    document.exitPictureInPicture = async () => {
      const old = active;
      active = null;
      old?.dispatchEvent(new Event("leavepictureinpicture"));
    };
  });
  await page.goto(`http://127.0.0.1:${port}/index.html`);
  // Platform guidance and Android download link follow the selected language.
  assert.equal(
    (await page.locator("#platform-title").textContent()).trim(),
    "対応環境・Android版アプリ",
  );
  assert.equal(
    await page.locator("#android-link").getAttribute("href"),
    "https://0divideerror.github.io/imageoverlay-site/",
  );
  // Non-Android clients start collapsed and can open and close the notice.
  assert.equal(
    await page.locator("#platform-note").evaluate((el) => el.open),
    false,
  );
  assert.equal(await page.locator("#android-link").isVisible(), false);
  await page.locator("#platform-title").click();
  assert.equal(await page.locator("#android-link").isVisible(), true);
  await page.locator("#platform-title").click();
  assert.equal(await page.locator("#android-link").isVisible(), false);

  // Android visitors see the native app link immediately; closing it remains
  // respected when the user switches the UI language.
  const android = await browser.newPage({
    userAgent:
      "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
    locale: "ja-JP",
  });
  try {
    await android.goto(`http://127.0.0.1:${port}/index.html`);
    assert.equal(
      await android.locator("#platform-note").evaluate((el) => el.open),
      true,
    );
    assert.equal(await android.locator("#android-link").isVisible(), true);
    await android.locator("#platform-title").click();
    await android.locator("#language").click();
    assert.equal(
      await android.locator("#platform-note").evaluate((el) => el.open),
      false,
    );
    assert.equal(await android.locator("#android-link").isVisible(), false);
    await android.locator("#platform-title").click();
    assert.equal(await android.locator("#android-link").isVisible(), true);
    assert.equal(
      await android.locator("#android-link").getAttribute("href"),
      "https://0divideerror.github.io/imageoverlay-site/en/",
    );
  } finally {
    await android.close();
  }
  const text = async (id, expected) =>
    page.waitForFunction(
      ([id, value]) => document.getElementById(id)?.textContent === value,
      [id, expected],
    );
  const disabled = async (id, expected) =>
    page.waitForFunction(
      ([id, value]) => document.getElementById(id)?.disabled === value,
      [id, expected],
    );
  await page.locator("#files").setInputFiles([
    {
      name: "one.png",
      mimeType: "image/png",
      buffer: png(120, 240, [30, 110, 80]),
    },
    {
      name: "two.png",
      mimeType: "image/png",
      buffer: png(120, 360, [40, 80, 160]),
    },
  ]);
  await text("page", "1 / 2");
  await page.locator("#count").fill("3");
  await text("page", "1 / 4");
  await page.locator("#overlap").fill("25");
  await page.locator("#preview").scrollIntoViewIfNeeded();
  const box = await page.locator("#preview").boundingBox();
  assert.ok(box);
  await page.mouse.move(box.x + 2, box.y + 2);
  await page.mouse.down();
  await page.mouse.move(box.x + box.width * 0.2, box.y + box.height * 0.2, {
    steps: 5,
  });
  await page.mouse.up();
  await disabled("reset", false);
  await page.locator("#reset").click();
  await disabled("reset", true);
  await page.locator("#next").click();
  await text("page", "2 / 4");
  await page.getByRole("button", { name: "Move later" }).first().click();
  await text("page", "1 / 4");
  await page.getByRole("button", { name: "Remove image" }).last().click();
  await text("page", "1 / 1");
  await page.locator("#language").click();
  await page.waitForFunction(() => document.documentElement.lang === "en");
  assert.equal(
    (await page.locator("#platform-title").textContent()).trim(),
    "Browser support & Android app",
  );
  assert.equal(
    await page.locator("#android-link").getAttribute("href"),
    "https://0divideerror.github.io/imageoverlay-site/en/",
  );
  assert.equal(await page.locator("#prepare").count(), 0);
  await disabled("start", false);
  // A single click prepares a recorded video and opens PiP.
  await page.locator("#start").click();
  await disabled("start", true);
  await text("status", "PiP active");
  assert.equal(await page.evaluate(() => window.pipTest.attempts), 1);
  await page.locator("#stop").click();
  await text("status", "Stopped.");
  await disabled("start", false);

  // A rejected automatic start retains the recorded Blob for a second tap.
  await page.evaluate(() => {
    window.pipTest.rejectNext = true;
  });
  await page.locator("#start").click();
  await text("status", "Ready. Your browser requires another tap on Display.");
  await disabled("start", false);
  const preparedSource = await page.locator("#video").getAttribute("src");
  assert.ok(preparedSource?.startsWith("blob:"));
  await page.locator("#start").click();
  await text("status", "PiP active");
  assert.equal(
    await page.locator("#video").getAttribute("src"),
    preparedSource,
  );
  assert.equal(await page.evaluate(() => window.pipTest.attempts), 3);
  await page.locator("#stop").click();

  // Cancellation during recording cannot reopen PiP asynchronously.
  await page.locator("#start").click();
  await text("status", "Preparing video…");
  await page.locator("#stop").click();
  await text("status", "Stopped.");
  await page.waitForTimeout(4500);
  assert.equal(await page.evaluate(() => window.pipTest.attempts), 3);
  assert.equal(await page.locator("#video").getAttribute("src"), null);
  await disabled("start", false);

  // Retain support for the existing experimental live mode.
  await page.locator("#mode").selectOption("live");
  await page.locator("#start").click();
  await text("status", "PiP active");
  await page.locator("#stop").click();
  await disabled("start", false);
  // Multi-page preparation uses a native-seek timeline where AVC is supported.
  await page.locator("#mode").selectOption("record");
  await page.locator("#count").fill("3");
  const supportsAvc = await page.evaluate(async () => {
    const canvas = document.querySelector("#output");
    if (!globalThis.VideoEncoder) return false;
    try {
      return (
        await VideoEncoder.isConfigSupported({
          codec: "avc1.42001f",
          width: Math.max(2, Math.ceil(canvas.width / 2) * 2),
          height: Math.max(2, Math.ceil(canvas.height / 2) * 2),
          bitrate: 2_000_000,
          framerate: 2,
          latencyMode: "realtime",
          avc: { format: "avc" },
        })
      ).supported;
    } catch {
      return false;
    }
  });
  await page.locator("#start").click();
  if (supportsAvc) {
    await text("status", "PiP active");
    const source = await page.locator("#video").getAttribute("src");
    await page.waitForFunction(() => {
      const v = document.querySelector("#video");
      return (
        v.paused &&
        Math.abs(v.duration - 30) < 0.1 &&
        Math.abs(v.currentTime - 5) < 0.1
      );
    });
    for (const [time, label] of [
      [15, "2 / 3"],
      [25, "3 / 3"],
      [15, "2 / 3"],
    ]) {
      await page.evaluate((time) => {
        document.querySelector("#video").currentTime = time;
      }, time);
      await text("page", label);
    }
    await page.locator("#prev").click();
    await text("page", "1 / 3");
    assert.equal(await page.locator("#video").getAttribute("src"), source);
    await text("status", "PiP active");
  } else {
    await text(
      "status",
      "PiP page navigation is unavailable. Change pages here and display again.",
    );
  }
  await page.locator("#stop").click();
  await disabled("start", false);
  assert.deepEqual(errors, []);
  assert.ok(
    requests.every(
      (url) =>
        url.startsWith(`http://127.0.0.1:${port}/`) || url.startsWith("blob:"),
    ),
    "Unexpected external request",
  );
  console.log("Browser interaction and local-only network checks passed");
} finally {
  await browser.close();
}
