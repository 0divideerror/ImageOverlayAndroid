#!/usr/bin/env bash
set -euo pipefail
app="${1:?app path required}"
out="${2:?evidence path required}"
mkdir -p "$out"
bundle="io.github.zerodivideerror.imageoverlay.pipprobe"
xcrun simctl list devices available -j > "$out/devices.json"
# Select the first available iPhone on the newest installed iOS runtime.
udid="$(python3 - "$out/devices.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1]))["devices"]
for runtime in sorted(d,key=lambda x: tuple(int(n) for n in x.split(".iOS-")[-1].split("-") if n.isdigit()),reverse=True):
    if ".iOS-" not in runtime: continue
    for device in d[runtime]:
        if device.get("isAvailable") and device["name"].startswith("iPhone"):
            print(device["udid"]); raise SystemExit(0)
raise SystemExit("No available iPhone simulator")
PY
)"
trap 'xcrun simctl shutdown "$udid" || true' EXIT
xcrun simctl boot "$udid" || true
xcrun simctl bootstatus "$udid" -b
xcrun simctl install "$udid" "$app"
# Isolate event files and screenshots so a previous run cannot satisfy the next check.
capture_mode() {
local mode="$1" out="$2"
shift 2
mkdir -p "$out"
container="$(xcrun simctl get_app_container "$udid" "$bundle" data)"
rm -f "$container/Documents/pip-probe.json"
xcrun simctl launch "$udid" "$bundle" --probe "$@"
container="$(xcrun simctl get_app_container "$udid" "$bundle" data)"
# Wait for actual playback and a PiP result, not merely a successful process launch.
for _ in $(seq 1 45); do
  if [[ -f "$container/Documents/pip-probe.json" ]] &&
     grep -Eq 'fixture-frame-ready|verify-first-frame-visually|sample-render-error' "$container/Documents/pip-probe.json" &&
     grep -Eq 'pip-did-start|pip-unsupported|pip-start-failed|pip-not-possible' "$container/Documents/pip-probe.json"; then break; fi
  sleep 1
done
xcrun simctl io "$udid" screenshot "$out/foreground.png"
cp "$container/Documents/pip-probe.json" "$out/pip-probe.json"
xcrun simctl launch "$udid" com.apple.Preferences
sleep 4
xcrun simctl io "$udid" screenshot "$out/other-app.png"
cp "$container/Documents/pip-probe.json" "$out/pip-probe.json"
xcrun simctl terminate "$udid" "$bundle" || true
}

# Evaluate both sources after collecting both sets of screenshots.
capture_mode sample "$out/sample"
capture_mode movie "$out/movie" --movie

for mode in sample movie; do
python3 - "$out/$mode/pip-probe.json" "$mode" <<'PY'
import json,sys
events=json.load(open(sys.argv[1]))
print(json.dumps(events,ensure_ascii=False,indent=2))
if "mode-" + sys.argv[2] not in events: raise SystemExit("Unexpected playback source")
if "fixture-frame-ready" not in events: raise SystemExit("Fixture did not produce a display-ready frame")
if "pip-did-start" in events:
    print("PiP start delegate received. Review other-app.png for visible cross-app evidence.")
else:
    print("INCONCLUSIVE: Simulator did not confirm PiP start. Real-device validation is required.")
PY
done
