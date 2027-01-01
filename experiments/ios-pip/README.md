# iOS Picture in Picture — isolated feasibility probe

This branch is an experiment, not an iOS release. No Android behavior or main-branch release flow is changed.

## Hypothesis

iOS does not expose Android's arbitrary cross-app overlay API. A legitimate system video presentation can contain still reference pages as a silent, locally generated movie. Public AVKit Picture in Picture may keep that video visible while another app is foregrounded. This tests whether a constrained alternative is useful, not whether general-purpose overlay windows, custom controls, transparency or touch-through are available.

The default probe submits a single BGRA reference page to AVSampleBufferDisplayLayer using [AVKit's sample buffer content source](https://developer.apple.com/documentation/avkit/avpictureinpicturecontroller/contentsource-swift.class/init(samplebufferdisplaylayer:playbackdelegate:)). The live timeline has no seek range. Page changes, resume and render size changes can resubmit a frame. There is no timer, temporary movie or automatic page advance in this mode. The Test MP4 button switches to the AVQueuePlayer control, which loops two synthetic pages for 15 seconds each. Stop PiP before switching. Both modes use the same artwork, playback audio session and system PiP UI. Neither mode includes a sound track, user images or network access.

## Run

Requires macOS with Xcode and an installed iPhone simulator:

```bash
bash experiments/ios-pip/build-simulator.sh /tmp/PiPProbe.app
bash experiments/ios-pip/run-simulator.sh /tmp/PiPProbe.app /tmp/pip-evidence
```

Alternatively the GitHub Actions workflow **iOS Picture in Picture experiment** builds and runs only on this branch or manual dispatch. No paid developer account is needed for the simulator. The simulator script captures separate sample/ and movie/ evidence with delegate events and screenshots before and after switching to Settings. Use iOS 17.4+ for simulator checks because earlier sample layers lack display readiness KVO. The app still permits manual testing on iOS 16+. A successful CI build does not itself demonstrate PiP. The simulator may report unsupported or fail to start PiP; that result is inconclusive for real iPhones. Review screenshots and logs. Manual device testing using a signed Xcode app is required to establish actual behavior.

## Acceptance checks

| ID | Question | Evidence |
|---|---|---|
| IOS-PIP-01 | Do both modes compile, launch and display a reference frame? | CI build and fixture-frame-ready event. |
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


## Short real-device comparison

Use an iPhone with iOS 17.4+ for both modes in the same remote session. Record model, OS, commit and whether installation succeeded. Do not use personal accounts or images.

1. Launch the static sample. Verify green page 1, then select blue page 2. Capture the status including PiP availability. Enqueue alone does not prove rendering.
2. Start PiP manually. Check for pip-did-start, go Home and open Settings. Capture the entire screen after 5 and 60 seconds. The blue page must stay visible, readable and unchanged. Check dragging, resizing and closing.
3. Return to the probe and capture recent events before switching modes. Test MP4 and repeat. Expect automatic color changes across 15-second boundaries in this control.
4. Record black frames, disappearance, system pauses and any audio interruption separately. If remote streaming omits system windows, repeat on a physical device with an external camera before concluding failure. End the remote session promptly.

Only visible cross-app evidence on hardware satisfies IOS-PIP-03. A one-minute pass leaves long-session stability, game audio coexistence and App Review open. The system window does not offer Android-style arbitrary positioning, opacity controls or touch forwarding.
