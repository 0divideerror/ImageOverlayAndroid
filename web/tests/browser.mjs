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
  await page.goto(`http://127.0.0.1:${port}/index.html`);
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
  await page.locator("#mode").selectOption("live");
  await page.locator("#prepare").click();
  await disabled("start", false);
  await page.locator("#stop").click();
  await disabled("start", true);
  await page.locator("#language").click();
  await page.waitForFunction(() => document.documentElement.lang === "en");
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
