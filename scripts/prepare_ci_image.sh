#!/usr/bin/env bash
# Use memory only for the system image on disposable, high-memory hosted runners.
# Keep the absolute SDK path so existing SDK and Quick Boot keys stay valid.
set -euo pipefail

prepare_image() {
  local sdk=$1 free_kib=$2
  local target="$sdk/system-images/android-35/google_apis"
  # Reserve at least 5 GiB beyond the image cap for the guest and host processes.
  echo "Available memory before SDK restore: $((free_kib / 1024)) MiB"
  if (( free_kib < 13 * 1024 * 1024 )) || [[ -e "$target" || -L "$target" ]]; then
    echo "Using disk or existing SDK image"
    return
  fi
  if mkdir -p "$target" && sudo -n mount -t tmpfs -o "size=8G,nodev,nosuid,uid=$(id -u),gid=$(id -g),mode=0755" tmpfs "$target"; then
    echo "Using tmpfs for the API 35 image (8 GiB maximum)"
  else
    echo "Using disk: temporary memory filesystem unavailable"
  fi
}

if [[ "${BASH_SOURCE[0]}" == "$0" && "${CI_RUNNER_KIND:-}" == github-hosted ]]; then
  prepare_image "${ANDROID_HOME:?}" "$(awk '/^MemAvailable:/ {print $2}' /proc/meminfo)"
fi
