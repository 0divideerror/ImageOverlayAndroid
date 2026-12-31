#!/usr/bin/env bash
set -euo pipefail
# Package an actual arm64 iOS app for Device Farm's re-signing process.
# The ad-hoc signature is not sufficient for installing on a normal iPhone.
root="$(cd "$(dirname "$0")" && pwd)"
out="${1:?absolute output .ipa path required}"
[[ "$out" = /* && "$out" = *.ipa ]]
mkdir -p "$(dirname "$out")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
app="$work/Payload/PiPProbe.app"
mkdir -p "$app"
sdk="$(xcrun --sdk iphoneos --show-sdk-path)"
xcrun --sdk iphoneos swiftc -swift-version 5 -parse-as-library \
  -target arm64-apple-ios16.0 -sdk "$sdk" \
  "$root/Probe.swift" -o "$app/PiPProbe"
cp "$root/Info.plist" "$app/Info.plist"
/usr/libexec/PlistBuddy -c 'Add :CFBundleSupportedPlatforms array' "$app/Info.plist"
/usr/libexec/PlistBuddy -c 'Add :CFBundleSupportedPlatforms:0 string iPhoneOS' "$app/Info.plist"
/usr/libexec/PlistBuddy -c 'Add :DTPlatformName string iphoneos' "$app/Info.plist"
/usr/bin/plutil -lint "$app/Info.plist"
xcrun lipo "$app/PiPProbe" -verify_arch arm64
xcrun vtool -show-build "$app/PiPProbe" | grep -E 'platform IOS[[:space:]]*$'
/usr/bin/codesign --force --sign - "$app"
/usr/bin/codesign --verify --strict "$app"
/usr/bin/ditto -c -k --keepParent "$work/Payload" "$out"
/usr/bin/unzip -t "$out"
