#!/usr/bin/env bash
# Called only by the signed Test upgrade on a disposable Android emulator.
set -euo pipefail
version="$1"
package="${PROFILE_TARGET:-com.audiobookdownloader.test}"
[[ "$package" == com.audiobookdownloader.test || "$package" == com.audiobookdownloader.preview ]]
[[ "${CI:-}" == true && "$(adb get-serialno)" == emulator-* ]]
activity="$package/com.audiobookdownloader.MainActivity"
dir=dist-test/performance
if [[ "$package" == com.audiobookdownloader.preview ]]; then dir="${PREVIEW_UPGRADE_EVIDENCE_DIR:-startup-evidence}/performance"; fi
mkdir -p "$dir"
adb shell am start -W -n "$activity" >/dev/null
sleep 3
for sample in 1 2 3; do
    launch="$dir/$version-launch-$sample.txt"
    adb shell am start -S -W -n "$activity" | tr -d '\r' > "$launch"
    if ! grep -Fxq "Activity: $activity" "$launch" || ! grep -Eq '^TotalTime: [1-9][0-9]*$' "$launch"; then
        cat "$launch" >&2
        echo "Expected a cold launch of $activity" >&2
        exit 1
    fi
    sleep 3
    pid="$(adb shell pidof -s "$package" | tr -d '\r')"
    test -n "$pid"
    adb shell dumpsys meminfo "$pid" > "$dir/$version-memory-$sample.txt"
done
adb shell dumpsys batterystats --reset >/dev/null
adb shell dumpsys battery unplug >/dev/null
sleep 15
adb shell dumpsys batterystats "$package" > "$dir/$version-batterystats.txt"
adb shell dumpsys battery reset >/dev/null
python3 - "$version" "$dir" <<'PY'
import pathlib, re, statistics, sys
tag, folder = sys.argv[1], pathlib.Path(sys.argv[2])
def samples(kind, regex):
    values = []
    for index in range(1, 4):
        path = folder / f"{tag}-{kind}-{index}.txt"
        match = re.search(regex, path.read_text(), re.M)
        if not match:
            raise SystemExit(f"Missing {kind} measurement in {path}")
        values.append(int(match.group(1)))
    return values
cold = samples("launch", r"^TotalTime:\s*(\d+)")
pss = samples("memory", r"TOTAL PSS:\s*(\d+)")
print(f"SIGNED_PROFILE {tag} cold_ms={cold} median={statistics.median(cold)} pss_kib={pss} median={statistics.median(pss)}")
PY
