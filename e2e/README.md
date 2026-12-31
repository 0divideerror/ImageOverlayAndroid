# Android E2E suite

This suite uses [e2e](https://github.com/e2e-inc/e2e)
and its Android engine. Deterministic cases are part of Android CI and the release gate; AI cases remain opt-in. The independent ADB regression suite also runs.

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
Tests use accessibility locators rather than screen coordinates; the
report and failure artifacts are in `.e2e/`.

## Optional natural-language PoC (subscription login, local only)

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
committed and CI never runs this OAuth variant. Its results/cache are ignored by Git.
Consult [e2e subscriptions](https://e2e.com/docs/subscriptions) for details.


## Live AI-driven E2E (OpenAI API, manual GitHub Actions)

1. Create an API key for a dedicated test project at
   [OpenAI API keys](https://platform.openai.com/api-keys). Configure API billing and
   appropriate project usage limits/alerts separately from a ChatGPT subscription.
2. In the repository, go to **Settings → Secrets and variables → Actions →
   New repository secret**, name it `OPENAI_API_KEY`, and save the key there.
   Never put it in a commit, workflow input, issue, chat, or log.
3. Go to **Actions → AI-driven Android E2E (opt-in) → Run workflow**,
   select the trusted `main` branch, choose a suite (all, smoke, editor, or my-sets) and an accessible OpenAI API
   model (default: `gpt-4.1-mini`). The model needs tool calling; image
   input is useful for agent screenshots.
4. Download the **imageoverlay-ai-e2e-results** artifact: JUnit XML,
   Markdown summary, JSON report, traces and recordings as provided by the
   mobile engine. Evidence is kept for 7 days, including on test failure.
   Because the repository may be public, the workflow uses only a
   disposable emulator and the synthetic fixture. The evidence gate also
   rejects files containing the literal API key (not a complete leak guarantee).

The API workflow is opt-in: manual dispatch or an explicit change to .github/ai-e2e-request.json on main. Normal code pushes, PRs, and the regular Android CI do not call a paid model. A maintainer or authorized development assistant can request a run by changing the request identifier and selecting a suite and model in that file. It contains no credentials. Do not change it as part of routine commits. It checks the secret before provisioning the emulator,
uses read-only repository permissions and does not retain checkout credentials.
The secret is scoped to credential checks and the test step, not the build.
The configuration sets cache off, one worker, no retries, a four-minute
test timeout and at most 20 model-call turns and 20 actions per agent step. Each current case uses one agent step, so the all-suite run (eight cases) has a configured maximum of 160 model-call turns,
subject also to the 45-minute job timeout. A single run is bounded but its actual API cost still depends on token
usage and provider pricing. GitHub's job timeout adds a separate limit.
Only run code you trust with the secret. The API sends the test instructions
and synthetic screen context to OpenAI; no personal photos or release app data.

Local API alternative (with a dedicated disposable emulator and the debug APK):

```sh
cd e2e
# Supply OPENAI_API_KEY securely via your shell/secret manager.
export E2E_OPENAI_MODEL=gpt-4.1-mini
npm run list:agent:api
npm run test:agent:api
```

The local OAuth option above is unchanged. Test discovery does not need an API
key; actual API-backed execution does. The scenarios verify accessibly visible controls/results and/or independently read debug preferences and service state. The agent's success claim alone is never enough.


## 仕様との対応（scenario coverage）

Each case starts with a freshly reset preview package and synthetic data. Fixture setup is not counted as a user operation. Tests use specification IDs from [docs/specification.md](../docs/specification.md).

| 仕様 | Deterministic | AI (opt-in) |
|---|---|---|
| IMG-01 | Existing/empty picker cancellation; verify system picker actually opened | — |
| IMG-04/05, SEC-IMG-01 | Clear selection; invalid and missing source; original/set retention | Clear selection with set retained |
| EDIT-01/02/03/04 | Zoom, crop reset, page count and overlap retention | Reset crop and split into three overlapping pages |
| OVL-01/02/05/06 | Start/stop, permission denial, restart and touch-through persistence | Start actual service |
| SET-01/02/03/04/05/06/07/08 | Create/rename/search/delete; update confirmation; restore after clear; unavailable original; duplicate-name/cancel handling | Create, rename/search, restore, missing source, delete one |
| LOC-02 | Language change and persistence | — |
| INFO-01, INFO-02 | Bilingual privacy and bundled license information; unchanged selection | — |

There are **16 deterministic cases and 8 AI cases**. The ADB suite additionally exercises crop/page-divider dragging, overlay movement/page controls, rotation and the two toggles. The fixture uses debug-only private synthetic images rather than SAF for selected-image setup; actual SAF selection success, strict memory exhaustion, storage write failure, permission revocation races, multi-touch/visual fidelity and decoder exploit resistance are not proved by these cases. These are separate validation tasks. Unit tests and Lean cover state rules beyond E2E.

Use npm test -- --grep 'SET-05' or npm run test:agent:api -- --grep 'SET-05' to target a specification ID, rather than spending API calls on the whole suite.
