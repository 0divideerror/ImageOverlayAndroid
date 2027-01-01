# Developer guide

[App overview](../README.en.md) · [日本語](development.ja.md) | **English**

## Build and development environment

See the [design documentation](README.md) for the specification, architecture and scope of formal verification with Lean 4. The detailed design documents are currently primarily in Japanese.

Kotlin / Android SDK / native Views / WindowManager (TYPE_APPLICATION_OVERLAY) / Foreground Service / Storage Access Framework.

Requires JDK 17, Gradle 9.5.0 and Android SDK 35.

```bash
gradle testDebugUnitTest jacocoDebugUnitTestReport lintDebug assembleDebug
```

Use ktlint 1.8.0 for application and UI driver sources, tests and Gradle Kotlin DSL. Commit bulk formatting separately. Preserve English KDoc and descriptive backtick test names. CI requires both the format check and Android Lint. The Maven audit includes the isolated formatter dependencies, which stay out of the APK.

```bash
gradle ktlintFormat
gradle ktlintCheck
```

GitHub Actions runs tests, lint and the APK build and uploads HTML and XML JaCoCo coverage reports. Debug APKs are available from successful [Actions](../../../actions) runs.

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

### e2e framework (PoC)

In addition to the ADB tests, [e2e](https://github.com/e2e-inc/e2e) provides Android UI tests. Regular Android CI uses locator-driven tests on the same disposable emulator without an API key. Natural-language tests can use local OAuth or the opt-in **AI-driven Android E2E** GitHub workflow with an OpenAI API key stored in GitHub Secrets. The paid workflow runs only through manual dispatch or an explicit request on main; normal CI does not invoke paid models.

There are 16 API-free and 8 AI-driven scenarios. See [e2e/README.md](../e2e/README.md) for setup and the specification-to-test traceability matrix.

### Security

- [Application security audit](application-security.md)

- [Image input security review](security-review.md)
- [Dependency auditing and automated updates](dependency-security.md)

## Recording demos

Run `python scripts/capture_demo.py --demo-only` on a disposable emulator to capture actual UI video and screenshots using synthetic images. **Android E2E and demo** publishes these assets into both READMEs and usage guides. Regular CI runs regression checks independently with `--e2e-only`.

## Release notes

Add a reviewed bilingual `release-notes/<versionName>.json` record for each new app version. CI checks its version and translations and uploads automatically generated Markdown previews. Only tagged releases that pass signing, test and audit gates generate publication metadata with the APK SHA-256 and both languages in `latest.json`. These assets may also be reused for a future Pages site. Create release tags only after publication is approved.
