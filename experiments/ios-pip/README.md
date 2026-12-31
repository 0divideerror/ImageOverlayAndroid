# iOS Picture in Picture — isolated feasibility probe

This branch is an experiment, not an iOS release. No Android behavior or main-branch release flow is changed.

## Hypothesis

iOS does not expose Android's arbitrary cross-app overlay API. A legitimate system video presentation can contain still reference pages as a silent, locally generated movie. Public AVKit Picture in Picture may keep that video visible while another app is foregrounded. This tests whether a constrained alternative is useful, not whether general-purpose overlay windows, custom controls, transparency or touch-through are available.

The app creates a looping two-page synthetic reference video (15 seconds per page) with AVAssetWriter and displays it using AVPlayerLayer, AVQueuePlayer and AVPictureInPictureController. In-app page buttons seek to each still. All system PiP UI is left to iOS. No user images, networking, audio track, private API, signing secrets or external frameworks are used. Its background mode is configured for video playback. Another public approach worth comparing later is AVSampleBufferDisplayLayer with AVPictureInPictureSampleBufferPlaybackDelegate, avoiding a temporary movie entirely.

## Run

Requires macOS with Xcode and an installed iPhone simulator:

```bash
bash experiments/ios-pip/build-simulator.sh /tmp/PiPProbe.app
bash experiments/ios-pip/run-simulator.sh /tmp/PiPProbe.app /tmp/pip-evidence
```

Alternatively the GitHub Actions workflow **iOS Picture in Picture experiment** builds and runs only on this branch or manual dispatch. No paid developer account is needed for the simulator. It records actual PiP delegate events, screenshots before and after switching to Settings and simulator inventory. A successful CI build does not itself demonstrate PiP. The simulator may report unsupported or fail to start PiP; that result is inconclusive for real iPhones. Review screenshots and logs. Manual device testing using a signed Xcode app is required to establish actual behavior.

## Acceptance checks

| ID | Question | Evidence |
|---|---|---|
| IOS-PIP-01 | Does the app compile, launch and play the locally generated still-image video? | CI build and fixture-frame-ready event. |
| IOS-PIP-02 | Is system PiP supported/possible and does start complete? | AVKit support/possible checks and didStart delegate. |
| IOS-PIP-03 | Does the still reference remain visible when switching to another app? | Foreground and Settings screenshots; real device mandatory if simulator inconclusive. |
| IOS-PIP-04 | Can system controls move, resize, close and navigate to another page? | Manual device test; system UI and seek behavior are not freely customizable. |
| IOS-PIP-05 | Does playback stay visible and stable over a typical game session, without excessive battery/memory? | Real device measurement; not established by the CI smoke test. |
| IOS-PIP-06 | Is the constrained video-based use suitable for public distribution? | App Review assessment before public release; no acceptance promise. |

Public API references: [AVPictureInPictureController](https://developer.apple.com/documentation/avkit/avpictureinpicturecontroller), [ContentSource](https://developer.apple.com/documentation/avkit/avpictureinpicturecontroller/contentsource-swift.class), [App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/).

Decision gate: merge nothing into main automatically. Proceed with a separate iOS implementation only if actual cross-app reference viewing is useful, the system controls suffice, and the distribution constraints are acceptable.


## Real-device package (AWS Device Farm)

The experiment workflow also produces `ios-pip-device-ipa`, an arm64 iPhoneOS build with an ad-hoc signature. This is a test artifact, not an installable App Store release. Device Farm normally re-signs iOS applications using its own signing infrastructure; actual upload, re-signing and installation must still be verified. Do not disable Device Farm re-signing.

In a public iPhone remote-access session, install the IPA, launch PiPProbe, wait for playback, tap Start Picture in Picture, switch to Settings, and inspect whether the reference remains visible. End the session immediately afterwards; Device Farm usage may be billed. Record the actual result separately from the simulator result. No signing key or user image is embedded.

References: [Device Farm app re-signing](https://docs.aws.amazon.com/devicefarm/latest/developerguide/apps.html), [remote access app installation](https://docs.aws.amazon.com/devicefarm/latest/developerguide/how-to-use-session.html).
