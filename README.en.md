# ImageOverlay

[日本語](README.md) | **English**

**Keep the image you need on top of the app you're using.**

A simple native Android image overlay app. Keep walkthroughs, instructions, checklists and reference images visible while using another app.

![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?logo=kotlin&logoColor=white)
[![Android stable](https://img.shields.io/github/v/release/0divideerror/ImageOverlayAndroid?display_name=tag&label=Android%20stable&color=335E55)](https://0divideerror.github.io/imageoverlay-site/en/)
![License](https://img.shields.io/badge/license-non--commercial-blue)

## Download and web edition

- **[Android app and official download page](https://0divideerror.github.io/imageoverlay-site/en/)** — Download the signed APK.
- **[Open the web edition (Safari on iPhone recommended)](https://0divideerror.github.io/imageoverlay-site/web/)** — No installation required. Supports multiple images, cropping and pagination.

The web edition uses system Picture in Picture. In video mode, each 10-second skip changes one page where those controls are available. Controls depend on the OS and browser; we recommend the native Android app on Android devices. See [Web edition requirements](docs/web.md) for details.

## Demo

<!-- demo:start -->
<p align="center">
  <img src="docs/demo/crop.png" width="230" alt="Cropping and visible region">
  <img src="docs/demo/overlay.png" width="230" alt="Displaying over another app">
  <img src="docs/demo/my-sets.png" width="230" alt="Saving and restoring My Sets">
</p>

<p align="center">
  <img src="docs/demo/demo.gif" width="320" alt="App demonstration">
</p>

[Screen recording (MP4)](docs/demo/demo.mp4) · [My Sets recording](docs/demo/my-sets.mp4) · [Step-by-step demos](docs/usage.en.md)

Recorded from the actual Android 15 emulator app using a fictional checklist. UI labels in the recordings are Japanese.
<!-- demo:end -->

## Features

- **Image overlay** — Keep a reference image visible over other apps.
- **Move and resize** — Drag to move the overlay and pinch to resize it.
- **Zoomable preview** — Pinch or use the zoom buttons, then pan with two fingers. Load additional detail from the original image for precise editing.
- **Non-destructive cropping** — Drag the crop handles directly in the preview without modifying the original image.
- **Pagination** — Split long images into up to 16 pages and adjust the boundaries in the preview. Adjacent pages can overlap by 0–50%. Tap the overlay to reveal page navigation.
- **Opacity and touch-through** — Start at 100% opacity and optionally interact with the app underneath.
- **Auto-hiding close button** — Tap the overlay to reveal the close button, which hides after 2.5 seconds.
- **Saved settings** — Keep your selected image, crop, opacity, overlay position and size on your device.
- **My Sets** — Save and restore named configurations with the image, crop, pagination, overlap and current page. Search, rename, update and delete saved sets in a dedicated screen, with saved dates and optional image previews. Original images are neither permanently copied nor deleted; a temporary private cache is used only between input validation and decoding.

Network access is used only to check for updates on the official website; the app does not request broad storage access or transmit images or settings. Automatic checks are on by default; preview updates are off by default. Standard connection information such as your IP address reaches the distribution site; your installed version and device identifiers are not sent. Open **About ImageOverlay** at the bottom of the editor to read the privacy notice, permission explanations and full license offline. Both About and Check for updates link to the [official website](https://0divideerror.github.io/imageoverlay-site/en/).

## Installation

Requires Android 9 (API 28) or newer.

Signed APKs are available on the [official download page](https://0divideerror.github.io/imageoverlay-site/en/). The app is not distributed through Google Play.

1. Obtain the APK and install it on your Android device.
2. Open ImageOverlay and tap the empty preview to select an image.
3. Tap the overlay display button at the top or bottom, then grant the Android permission to display over other apps.

If Android restricts permissions for a sideloaded app, refer to [Google's restricted settings guide](https://support.google.com/android/answer/12623953?hl=en). Grant permissions only if you trust the app and its source.

## Language

Japanese and English are supported. The initial setting follows the device language, falling back to Japanese for unsupported languages. Switch at any time using the globe icon at the top right.

## Usage

See the [illustrated usage guide](docs/usage.en.md) for step-by-step instructions.

| Action | How |
| --- | --- |
| Select an image | Tap the empty preview or + to add images. Tap either side or swipe to switch images. In Manage images, long-press an image card and drag it directly |
| Zoom and pan the preview | Pinch or use − / + to zoom, pan with two fingers, or reset to fit the whole image |
| Adjust the visible region | Drag the corners or edges of the crop rectangle |
| Reset cropping | Tap the reset crop icon below the preview |
| Move the crop rectangle | Drag inside the crop rectangle |
| Split a long image into pages | Set the page count with − / + below the preview and drag the green boundaries |
| Adjust page overlap | Use the overlap slider; yellow areas are included on both adjacent pages |
| My Sets | Save, load or delete configurations in My Sets. A set cannot be loaded if its source image has been deleted |
| Change the displayed page | Tap the overlay and use ‹ / › |
| Move or resize the overlay | Drag or pinch with two fingers |
| Clear the selected image | Tap × for the current image or the trash icon for all images. Originals are preserved |
| Close the overlay | Tap the overlay and press ×, or stop it from the notification or red stop button |
| Interact with the app underneath | Enable touch-through; disable it from the notification or app screen |

### Android limitations

- Android 12 and newer impose opacity limits while touch-through is enabled.
- Android or other apps may hide overlays for security reasons.
- The overlay does not start automatically after a device restart. If a source image becomes unavailable, reloading clears the selection and stops the overlay.
- Large images are decoded from the selected page at up to 2048 px (1024 px for the preview). Formats without region decoding or with orientation metadata are downsampled before cropping. Original images are not modified.

## License

[PolyForm Noncommercial 1.0.0 with ImageOverlay additional terms](LICENSE) (source-available, non-commercial). Personal use, non-commercial modifications, forks and redistribution are permitted. Selling the app, distributing ad-supported derivatives, subscriptions and other commercial use or distribution are prohibited.

Using or showing the app in videos, streams, articles or their production is permitted even if that content is monetized through advertising or sponsorship. Monetizing the app itself is not covered by this permission. Commercial use of the software requires separate written permission from the copyright holder.

Refer to the English LICENSE for the authoritative terms.

---

[Developer guide](docs/development.en.md) · [Design and verification documents](docs/README.md)

