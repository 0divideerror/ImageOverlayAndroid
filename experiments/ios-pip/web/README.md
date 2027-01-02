# Safari reference image probe

Open index.html over HTTPS in iPhone Safari. This page contains the control H.264 clip inline and does not need an app install. Use synthetic data on shared devices. No upload logic or external scripts are included in the HTML.

1. Select MP4 (six-second blue moving control), Canvas MP4 (four-second recording of a green still), or Live (red canvas stream). Wait for loadeddata. For a local photo, Choose File starts Canvas MP4 automatically. Reload to return to synthetic fixtures.
2. Tap Play source and then Start PiP. Open Settings and check for a readable label and yellow rule. Return to Safari, tap Stop and repeat.
3. Check the image, not just the PiP event. A paused frame with persistent controls can cover reference text. An unchanged live image cannot show whether JavaScript continues drawing in the background.

## Automated hardware run

Zip requirements.txt, tests/test_safari.py and index.html at the package root. Use Device Farm APPIUM_WEB_PYTHON on a physical iPhone. The test loads a pinned public copy via raw.githack.com. Change the URL in the test when testing new revisions. The bundled HTML is for provenance. The default Web Appium 3 Python spec dated 2026-11-20 was modified in two places:

- In the iOS server default capabilities replace browserName Safari with appium:bundleId com.apple.mobilesafari. This avoids requiring a Safari Web Inspector session.
- Run python -m pytest -s tests/ with the existing JUnit output argument. This includes reduced JPEG previews in the test log. The full screenshots and XML go to DEVICEFARM_LOG_DIR. Use only the synthetic test page on a clean device.

The automated assertions cover interaction failures. Visual review is required. The test never selects a personal photo.

## Physical test, 2027-01-02 JST

iPhone 18 Pro Max, iOS 27.0, Safari. The test ran against HTML revision 1cee6ebf. A previous build could enter PiP while paused and leave controls across the still. The updated page explicitly starts playback and uses a distinct Play source button.

| Source | Visual observations in Settings |
| --- | --- |
| Prebuilt blue MP4 | MP4 01 readable at 5 and 20 seconds. The moving dot changed position. |
| Canvas to local MP4 | Safari recorded 17,517 bytes. STILL 02 and the yellow line were visible without controls at 5, 20, 40 and 60 seconds. |
| Live canvas | LIVE 03 readable at 5 and 15 seconds. |

These are individual screenshots, not continuous verification. Other devices, selected photo imports, gameplay with audio and prolonged use remain untested. No changes to Android or GitHub Pages are needed to run this probe.
