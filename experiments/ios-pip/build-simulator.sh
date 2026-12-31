#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")" && pwd)"
app="${1:?output .app path required}"
mkdir -p "$app"
sdk="$(xcrun --sdk iphonesimulator --show-sdk-path)"
arch="$(uname -m)"
xcrun --sdk iphonesimulator swiftc -swift-version 5 -parse-as-library \
  -target "$arch-apple-ios16.0-simulator" -sdk "$sdk" \
  "$root/Probe.swift" -o "$app/PiPProbe"
cp "$root/Info.plist" "$app/Info.plist"
/usr/bin/plutil -lint "$app/Info.plist"
/usr/bin/codesign --force --sign - "$app"
