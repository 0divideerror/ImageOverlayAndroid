# e2e framework PoC

This is an experimental suite using [e2e](https://github.com/e2e-inc/e2e)
and its Android engine. It does not replace the ADB smoke suite or gate a release.

## Deterministic (no API key)
Install the debug APK on a disposable Android API 35 emulator. Node 24.8+
and Python 3 are required, along with Android SDK / ADB on PATH.

```sh
cd e2e
npm ci
export ANDROID_SERIAL=emulator-5554
export E2E_TELEMETRY_DISABLED=1
npm run list
npm test
```

**Only use a dedicated disposable emulator.** The fixture refuses non-emulator
serials and a non-debug package; it clears the preview app's data before every
test and creates a synthetic image and English settings. The release package
and personal images are never used. The CI workflow configures its own device.
The test uses accessibility locators rather than screen coordinates; the
report and failure artifacts are in `.e2e/`.

## Optional natural-language PoC (local, opt-in)

For a ChatGPT subscription, explicitly sign in and choose an available model:

```sh
npx e2e login openai
npx e2e models openai
export E2E_CHATGPT_MODEL=gpt-6-luna  # replace with an available model if needed
npm run list:agent
npm run test:agent
```

This uses the separate agent config and may consume subscription allowance.
It sends the synthetic test screen/context to the selected model provider.
The outcome is checked by a deterministic locator. No credentials are
committed and CI never runs it. Its results/cache are ignored by Git.
Consult [e2e subscriptions](https://e2e.com/docs/subscriptions) for details.
