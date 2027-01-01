#!/usr/bin/env bash
# Prepare or boot exactly one disposable CI emulator. Never run on a user's device.
set -euo pipefail
: "${RUNNER_TEMP:?GitHub Actions runner required}"
sdk="${ANDROID_HOME:?ANDROID_HOME is required}"
manager="$sdk/cmdline-tools/latest/bin/sdkmanager"
tag="${CI_IMAGE_TAG:-google_apis}"
case "$tag" in
  default|google_apis) ;;
  *) echo "Unknown system image" >&2; exit 2 ;;
esac
image="$sdk/system-images/android-35/$tag/x86_64"
package="system-images;android-35;$tag;x86_64"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
name=imageoverlay-ci
unset ANDROID_SDK_HOME
export ANDROID_USER_HOME="$RUNNER_TEMP/imageoverlay-android"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
export ANDROID_SERIAL=emulator-5554
avd="$ANDROID_AVD_HOME/$name.avd"
marker="$ANDROID_AVD_HOME/.clean-quick-boot"
log="$RUNNER_TEMP/emulator.log"
pid=

# Install missing SDK packages and key the snapshot on their exact revisions and host compatibility.
prepare() {
  local packages=() started=$SECONDS
  [[ -x "$adb" ]] || packages+=("platform-tools")
  [[ -x "$emulator" && -f "$sdk/emulator/package.xml" ]] || packages+=("emulator")
  [[ -f "$image/system.img" && -f "$image/package.xml" ]] || packages+=("$package")
  if (( ${#packages[@]} )); then
    "$manager" --sdk_root="$sdk" "${packages[@]}"
  fi
  test -x "$adb"
  test -x "$emulator"
  test -c /dev/kvm
  sudo chmod a+rw /dev/kvm
  mkdir -p "$ANDROID_AVD_HOME"
  printf 'ANDROID_USER_HOME=%s\nANDROID_AVD_HOME=%s\nANDROID_SERIAL=%s\n' \
    "$ANDROID_USER_HOME" "$ANDROID_AVD_HOME" "$ANDROID_SERIAL" >> "$GITHUB_ENV"
  printf '%s\n' "$sdk/platform-tools" "$sdk/emulator" >> "$GITHUB_PATH"
  # The AVD .ini/config contain absolute paths. Never restore across different paths.
  # Match CPU features and OS image family, as VM snapshots are host-sensitive.
  fingerprint=$({
    sha256sum scripts/start_ci_emulator.sh .github/actions/android-emulator/action.yml "$image/package.xml" "$sdk/emulator/package.xml"
    printf '%s\n' "$sdk" "$ANDROID_AVD_HOME" "$package" "${ImageOS:-unknown}"
    uname -m
    awk -F: '/^vendor_id|^model name|^flags/ && !seen[$1]++ {print}' /proc/cpuinfo
  } | sha256sum | cut -d ' ' -f1)
  echo "fingerprint=$fingerprint" >> "$GITHUB_OUTPUT"
  echo "SDK ready in $((SECONDS - started))s; snapshot fingerprint=$fingerprint"
}

# Re-create the AVD in a private directory; no state from an earlier test survives.
create_clean_avd() {
  rm -rf -- "$ANDROID_AVD_HOME"
  mkdir -p "$ANDROID_AVD_HOME"
  echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd --force -n "$name" -k "$package" -p "$avd"
  test -f "$avd/config.ini"
  "$emulator" -list-avds | grep -Fx "$name"
}

# Launch the emulator and wait for Android, ADB and Package Manager to be usable.
boot() {
  local mode=$1 budget=$2 started=$SECONDS deadline
  local options=()
  case "$mode" in
    seed) options=(-no-snapshot-load) ;;
    quick) options=(-no-snapshot-save) ;;
    cold) options=(-no-snapshot) ;;
    *) return 2 ;;
  esac
  nohup "$emulator" -avd "$name" -port 5554 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect "${options[@]}" > "$log" 2>&1 &
  pid=$!
  deadline=$((SECONDS + budget))
  while (( SECONDS < deadline )); do
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "Emulator process exited before boot ($mode)" >&2
      tail -100 "$log" >&2
      return 1
    fi
    if [[ "$(timeout 5 "$adb" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]] &&
       timeout 5 "$adb" -s "$ANDROID_SERIAL" shell pm path android 2>/dev/null | grep -q '^package:'; then
      if timeout 5 "$adb" -s "$ANDROID_SERIAL" shell input keyevent KEYCODE_WAKEUP &&
         timeout 5 "$adb" -s "$ANDROID_SERIAL" shell wm dismiss-keyguard; then
        echo "Emulator ready: requested-mode=$mode elapsed=$((SECONDS - started))s"
        return 0
      fi
    fi
    sleep 2
  done
  echo "Emulator boot timed out ($mode)" >&2
  tail -100 "$log" >&2
  return 1
}

# Stop a seeded emulator gracefully so Quick Boot flushes the snapshot and disk files.
stop() {
  local deadline=$((SECONDS + 90))
  [[ -n "$pid" ]] || return 0
  if kill -0 "$pid" 2>/dev/null; then
    timeout 10 "$adb" -s "$ANDROID_SERIAL" emu kill || true
    while kill -0 "$pid" 2>/dev/null && (( SECONDS < deadline )); do sleep 1; done
  fi
  if kill -0 "$pid" 2>/dev/null; then
    kill -TERM "$pid" 2>/dev/null || true
    sleep 2
    kill -KILL "$pid" 2>/dev/null || true
    wait "$pid" 2>/dev/null || true
    pid=
    return 1
  fi
  local rc=0
  wait "$pid" || rc=$?
  pid=
  return "$rc"
}

# Snapshot only a freshly booted disposable AVD, before any APK or fixture is installed.
seed() {
  local started=$SECONDS
  log="$RUNNER_TEMP/emulator-seed.log"
  create_clean_avd
  "$adb" start-server
  trap 'stop || true' EXIT
  boot seed 240
  stop
  test -d "$avd/snapshots/default_boot"
  # Only a successfully stopped seed can be written to the cache; no host ADB keys.
  touch "$marker"
  echo 'ready=true' >> "$GITHUB_OUTPUT"
  echo "Clean snapshot generated in $((SECONDS - started))s"
}

# Try the clean cache, with a bounded wait, then discard it and cold boot on failure.
run() {
  "$adb" start-server
  if [[ -f "$marker" && -f "$avd/config.ini" && -d "$avd/snapshots/default_boot" ]]; then
    if boot quick 60; then return 0; fi
    echo '::warning::Quick Boot failed; discarding the AVD and retrying cold'
    cp "$log" "$RUNNER_TEMP/emulator-quick-failed.log"
    stop || true
  fi
  create_clean_avd
  if ! boot cold 240; then
    stop || true
    echo '::error::Clean emulator failed to boot'
    return 1
  fi
}

case "${1:-}" in
  prepare) prepare ;;
  seed) seed ;;
  run) run ;;
  *) echo 'Usage: start_ci_emulator.sh {prepare|seed|run}' >&2; exit 2 ;;
esac
