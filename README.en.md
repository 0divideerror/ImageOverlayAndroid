# ImageOverlay

[日本語](README.md) | **English**

**Keep the image you need on top of the app you're using.**

A simple native Android image overlay app. Keep walkthroughs, instructions, checklists and reference images visible while using another app.

![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?logo=kotlin&logoColor=white)
![Version](https://img.shields.io/badge/version-1.5.2-335E55)
![License](https://img.shields.io/badge/license-non--commercial-blue)

## Demo

<!-- demo:start -->
Screenshots and a screen recording from the Android emulator are being prepared.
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

The app does not request network permissions or broad storage access, and does not transmit images or settings. Open **About ImageOverlay** at the bottom of the editor to read the privacy notice, permission explanations and full license offline.

## Installation

Requires Android 9 (API 28) or newer.

Signed APKs are planned for [GitHub Releases](../../releases). Public releases are currently being prepared. The app is not distributed through Google Play.

1. Obtain the APK and install it on your Android device.
2. Open ImageOverlay and tap the empty preview to select an image.
3. Tap the overlay display button at the top or bottom, then grant the Android permission to display over other apps.

If Android restricts permissions for a sideloaded app, refer to [Google's restricted settings guide](https://support.google.com/android/answer/12623953?hl=en). Grant permissions only if you trust the app and its source.

## Language

Japanese and English are supported. The initial setting follows the device language, falling back to Japanese for unsupported languages. Switch at any time using the globe icon at the top right.

## Usage

| Action | How |
| --- | --- |
| Select an image | Tap the empty preview, or change the currently selected image |
| Zoom and pan the preview | Pinch or use − / + to zoom, pan with two fingers, or reset to fit the whole image |
| Adjust the visible region | Drag the corners or edges of the crop rectangle |
| Reset cropping | Tap the reset crop icon below the preview |
| Move the crop rectangle | Drag inside the crop rectangle |
| Split a long image into pages | Set the page count with − / + below the preview and drag the green boundaries |
| Adjust page overlap | Use the overlap slider; yellow areas are included on both adjacent pages |
| My Sets | Save, load or delete configurations in My Sets. A set cannot be loaded if its source image has been deleted |
| Change the displayed page | Tap the overlay and use ‹ / › |
| Move or resize the overlay | Drag or pinch with two fingers |
| Clear the selected image | Tap the trash icon below the preview (the original image is not deleted) |
| Close the overlay | Tap the overlay and press ×, or stop it from the notification or red stop button |
| Interact with the app underneath | Enable touch-through; disable it from the notification or app screen |

### Android limitations

- Android 12 and newer impose opacity limits while touch-through is enabled.
- Android or other apps may hide overlays for security reasons.
- The overlay does not start automatically after a device restart. If a source image becomes unavailable, reloading clears the selection and stops the overlay.
- Large images are decoded from the selected page at up to 2048 px (1024 px for the preview). Formats without region decoding or with orientation metadata are downsampled before cropping. Original images are not modified.

## Development

See the [design documentation](docs/README.md) for the specification, architecture and scope of formal verification with Lean 4. The detailed design documents are currently primarily in Japanese.

Kotlin / Android SDK / native Views / WindowManager (TYPE_APPLICATION_OVERLAY) / Foreground Service / Storage Access Framework.

Requires JDK 17, Gradle 8.11.1 and Android SDK 35.

```bash
gradle testDebugUnitTest jacocoDebugUnitTestReport lintDebug assembleDebug
```

GitHub Actions runs tests, lint and the APK build and uploads HTML and XML JaCoCo coverage reports. Debug APKs are available from successful [Actions](../../actions) runs.

The debug application ID is `io.github.zerodivideerror.imageoverlay.preview`, and the release ID is `io.github.zerodivideerror.imageoverlay`. Both may coexist with the legacy app. Debug signing keys may differ between runners; use the same release signing key for updates.

### Android E2E tests

No API key is required for the deterministic tests. Install the debug APK on a dedicated disposable Android emulator (API 35, already booted), then drive the real UI through Python, Pillow and ADB. These tests modify debug app settings; do not run them on your everyday device.

```bash
adb install -g app/build/outputs/apk/debug/app-debug.apk
python scripts/capture_demo.py --e2e-only
```

**Android CI** reuses the built debug APK and verifies image selection, cropping, page navigation, clearing selections, language switching, and My Sets updates, renaming, searching, restoration, deletion and missing source images. The **Android E2E and demo** workflow can also be launched to record a demonstration.

### Release signing

Generate a keystore once with JDK keytool (or in another trusted environment). Back up the keystore and passwords securely. Never commit private keys to Git.

```bash
keytool -genkeypair -keystore imageoverlay.jks -keyalg RSA -keysize 2048 -validity 10000 -alias imageoverlay
```

Configure these repository secrets under Settings → Secrets and variables → Actions:

- ANDROID_KEYSTORE_BASE64: base64-encoded keystore without line breaks
- ANDROID_STORE_PASSWORD
- ANDROID_KEY_ALIAS
- ANDROID_KEY_PASSWORD

On Windows PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path .\imageoverlay.jks)))`

Push a tag such as `v1.0.0` to build and verify the signed release APK and publish it to GitHub Releases after the required checks pass. Releases in private repositories are available only to authorized users. Keep the same signing key and increment versionCode for updates.

## License

[PolyForm Noncommercial 1.0.0 with ImageOverlay additional terms](LICENSE) (source-available, non-commercial). Personal use, non-commercial modifications, forks and redistribution are permitted. Selling the app, distributing ad-supported derivatives, subscriptions and other commercial use or distribution are prohibited.

Using or showing the app in videos, streams, articles or their production is permitted even if that content is monetized through advertising or sponsorship. Monetizing the app itself is not covered by this permission. Commercial use of the software requires separate written permission from the copyright holder.

Refer to the English LICENSE for the authoritative terms.

### e2e framework (PoC)

In addition to the ADB tests, [e2e](https://github.com/e2e-inc/e2e) provides Android UI tests. Regular Android CI uses locator-driven tests on the same disposable emulator without an API key. Natural-language tests can use local OAuth or the opt-in **AI-driven Android E2E** GitHub workflow with an OpenAI API key stored in GitHub Secrets. The paid workflow runs only through manual dispatch or an explicit request on main; normal CI does not invoke paid models.

There are 16 API-free and 8 AI-driven scenarios. See [e2e/README.md](e2e/README.md) for setup and the specification-to-test traceability matrix.

### Security

- [Image input security review](docs/security-review.md)
- [Dependency auditing and automated updates](docs/dependency-security.md)
