# Physical Safari release verification

This is a test-only branch and must not be merged or distributed. The production assets here are from candidate d15136e. The verify.html page differs from the production HTML only by a test-only fixture module, which supplies two synthetic PNG files via FileList and exercises the production image-input handler and page division. No production JS/CSS was modified.

The Appium test uses the pinned HTTPS preview of commit 150ae3d5e9d77bf0f82dc9e3d423c49b41c588a7. Bundle requirements.txt and tests/test_fixture.py in a ZIP and run the same APPIUM_WEB_PYTHON Safari-native test spec described in experiments/ios-pip/web/README.md (experiment/ios-pip branch). Use a physical iPhone. The native test confirms actual colored overlays over Settings, not just UI events. At a later candidate, rebuild dist and pin its new preview revision before testing.

2027-01-02: iPhone 18 Pro Max, iOS 27.0. Successful test: import two files, split first image with overlap (three pages total), show first page in system PiP, maintain readable overlay at 5/20/60 seconds, stop, advance to second image, show it in PiP, stop again. The native Photos picker itself remained unverified due to Device Farm instability. No test fixtures are published on Pages.
