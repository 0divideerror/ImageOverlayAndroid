#!/usr/bin/env bash
# Build a separate, CI-only offline WebView fixture. Never included in ImageOverlay.apk.
set -euo pipefail
sdk="${ANDROID_HOME:?Android SDK required}"
tools="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
platform="$sdk/platforms/android-35/android.jar"
src=scripts/demo-browser
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes" "$work/dex"
javac --release 8 -cp "$platform" -d "$work/classes" "$src/BrowserActivity.java"
"$tools/d8" --lib "$platform" --min-api 28 --output "$work/dex" "$work/classes/io/github/zerodivideerror/demo/browser/"*.class
"$tools/aapt2" link -I "$platform" --manifest "$src/AndroidManifest.xml" -A "$src/assets" -o "$work/base.apk"
zip -q -j "$work/base.apk" "$work/dex/classes.dex"
"$tools/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
keytool -genkeypair -keystore "$work/signing.jks" -storepass android -keypass android -alias demo -keyalg RSA -keysize 2048 -validity 2 -dname "CN=CI demo fixture" >/dev/null 2>&1
"$tools/apksigner" sign --ks "$work/signing.jks" --ks-pass pass:android --key-pass pass:android --out "$1" "$work/aligned.apk"
