#!/usr/bin/env bash
# Boot exactly one clean CI emulator. Do not run on a user's device.
set -euo pipefail
: "${RUNNER_TEMP:?GitHub Actions runner required}"
sdk="${ANDROID_HOME:?ANDROID_HOME is required}"
manager="$sdk/cmdline-tools/latest/bin/sdkmanager"
image="$sdk/system-images/android-35/google_apis/x86_64"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
packages=()
[[ -x "$adb" ]] || packages+=("platform-tools")
[[ -x "$emulator" ]] || packages+=("emulator")
[[ -f "$image/system.img" && -f "$image/package.xml" ]] || packages+=("system-images;android-35;google_apis;x86_64")
if (( ${#packages[@]} )); then
  "$manager" --sdk_root="$sdk" "${packages[@]}"
fi
test -x "$adb"
test -x "$emulator"
test -c /dev/kvm
sudo chmod a+rw /dev/kvm
# Both avdmanager and emulator must use exactly the same private AVD directories.
unset ANDROID_SDK_HOME
export ANDROID_USER_HOME="$RUNNER_TEMP/imageoverlay-android"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
export ANDROID_SERIAL=emulator-5554
mkdir -p "$ANDROID_AVD_HOME"
echo "ANDROID_USER_HOME=$ANDROID_USER_HOME" >> "$GITHUB_ENV"
echo "ANDROID_AVD_HOME=$ANDROID_AVD_HOME" >> "$GITHUB_ENV"
echo "ANDROID_SERIAL=$ANDROID_SERIAL" >> "$GITHUB_ENV"
echo "$sdk/platform-tools" >> "$GITHUB_PATH"
echo "$sdk/emulator" >> "$GITHUB_PATH"

name=imageoverlay-ci
"$adb" start-server
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd --force -n "$name" -k "system-images;android-35;google_apis;x86_64" -p "$ANDROID_AVD_HOME/$name.avd"
test -f "$ANDROID_AVD_HOME/$name.avd/config.ini"
"$emulator" -list-avds
"$emulator" -list-avds | grep -Fx "$name" || {
  echo "::error::AVD manager and emulator disagree about AVD location"
  ls -la "$ANDROID_AVD_HOME"
  exit 1
}
log="$RUNNER_TEMP/emulator.log"
nohup "$emulator" -avd "$name" -port 5554 -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect > "$log" 2>&1 &
pid=$!
# Poll the process and device together. A dead emulator must fail immediately,
# rather than wasting five minutes waiting for an absent ADB device.
deadline=$((SECONDS + 240))
while (( SECONDS < deadline )); do
  if ! kill -0 "$pid" 2>/dev/null; then
    echo "::error::Emulator process exited before boot"
    tail -100 "$log"
    exit 1
  fi
  if [[ "$(timeout 5 "$adb" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; then
    "$adb" -s "$ANDROID_SERIAL" shell input keyevent KEYCODE_WAKEUP
    "$adb" -s "$ANDROID_SERIAL" shell wm dismiss-keyguard
    echo "Emulator booted"
    exit 0
  fi
  sleep 3
done
echo "::error::Emulator boot timed out"
tail -100 "$log"
exit 1
