"""Exercise actual image selection, crop, page navigation and resource invalidation."""
import struct
import zlib
from playwright.sync_api import sync_playwright, expect

def png(width, height, rgb):
    """Build a synthetic RGB image without third-party image fixtures."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    pixels = b"".join(b"\0" + bytes(rgb) * width for _ in range(height))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b"")

def main():
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={"width": 390, "height": 844}, locale="ja-JP")
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto("http://127.0.0.1:8123/index.html")
        page.locator("#files").set_input_files([
            {"name":"one.png", "mimeType":"image/png", "buffer":png(120,240,[30,110,80])},
            {"name":"two.png", "mimeType":"image/png", "buffer":png(120,360,[40,80,160])},
        ])
        expect(page.locator("#page")).to_have_text("1 / 2")
        page.locator("#count").fill("3")
        expect(page.locator("#page")).to_have_text("1 / 4")
        page.locator("#overlap").fill("25")
        box = page.locator("#preview").bounding_box()
        page.mouse.move(box["x"]+2, box["y"]+2)
        page.mouse.down()
        page.mouse.move(box["x"]+box["width"]*.2, box["y"]+box["height"]*.2, steps=5)
        page.mouse.up()
        expect(page.locator("#reset")).to_be_enabled()
        page.locator("#reset").click()
        expect(page.locator("#reset")).to_be_disabled()
        page.locator("#next").click()
        expect(page.locator("#page")).to_have_text("2 / 4")
        page.get_by_role("button",name="Move later").first.click()
        expect(page.locator("#page")).to_have_text("1 / 4")
        page.get_by_role("button",name="Remove image").last.click()
        expect(page.locator("#page")).to_have_text("1 / 1")
        page.locator("#mode").select_option("live")
        page.locator("#prepare").click()
        expect(page.locator("#start")).to_be_enabled()
        page.locator("#stop").click()
        expect(page.locator("#start")).to_be_disabled()
        page.locator("#language").click()
        expect(page.locator("html")).to_have_attribute("lang","en")
        assert not errors, errors
        browser.close()

if __name__ == "__main__":
    main()
