#!/usr/bin/env bash
# On disposable Linux runners keep the SDK path and snapshot keys unchanged.
set -euo pipefail

# The ~7 MiB Pillow cache precedes the two large downloads on the same runner.
# Use sdkmanager if cache transport is already stalling. Keep all SDK checks.
check_cache() {
  local elapsed=$(( $2 - $1 ))
  local skip=false
  if (( elapsed >= 10 )); then skip=true; fi
  echo "Dependency cache took ${elapsed}s; bypass large caches: $skip"
  echo "CI_SKIP_SDK_CACHE=$skip" >> "${GITHUB_ENV:?}"
}

prepare_image() {
  local sdk=$1 free_kib=$2 target cap tag=${CI_IMAGE_TAG:-google_apis}
  case "$tag" in
    default|google_apis) ;;
    *) echo "Unknown system image" >&2; return 2 ;;
  esac
  echo "Available memory before SDK restore: $((free_kib / 1024)) MiB"
  if (( free_kib >= 13 * 1024 * 1024 )); then
    target="$sdk/system-images/android-35/$tag"
    cap=8G
  elif (( free_kib >= 6656 * 1024 )) && [[ "$tag" == default && "${IMAGE_CACHE_HIT:-}" == true ]]; then
    # The API 35 AOSP image occupies 1.7 GiB. Leave at least 4 GiB to the VM.
    target="$sdk/system-images/android-35/$tag"
    cap=2560M
  elif (( free_kib >= 6 * 1024 * 1024 )) && [[ "${SDK_CACHE_HIT:-}" == true ]]; then
    # Leave the large system image on disk on 8 GiB runners. Only mount for a
    # known cache hit, since sdkmanager may need to rename its install directory.
    target="$sdk/emulator"
    cap=2G
  else
    echo "Using disk for SDK restore"
    return
  fi
  if [[ -e "$target" || -L "$target" ]]; then
    echo "Keeping existing SDK directory"
    return
  fi
  if mkdir -p "$target" && sudo -n mount -t tmpfs -o "size=$cap,nodev,nosuid,uid=$(id -u),gid=$(id -g),mode=0755" tmpfs "$target"; then
    echo "Using tmpfs for $target (limit $cap)"
  else
    echo "Using disk: temporary memory filesystem unavailable"
  fi
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  if [[ "${1:-}" == check-cache ]]; then
    check_cache "${PIP_CACHE_START:?}" "$(date +%s)"
    exit 0
  fi
  [[ "${CI_RUNNER_KIND:-}" == github-hosted && "${CI_SKIP_SDK_CACHE:-}" != true ]] || exit 0
  prepare_image "${ANDROID_HOME:?}" "$(awk '/^MemAvailable:/ {print $2}' /proc/meminfo)"
fi
