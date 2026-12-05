#!/usr/bin/env bash
# Called only by the signed Test upgrade on a disposable Android emulator.
set -euo pipefail
version="$1"
package=com.audiobookdownloader.test
activity="$package/com.audiobookdownloader.MainActivity"
dir=dist-test/performance
mkdir -p "$dir"
adb shell am start -W -n "$activity" >/dev/null
sleep 3
for sample in 1 2 3; do
    adb shell am force-stop "$package"
    adb shell am start -W -n "$activity" > "$dir/$version-launch-$sample.txt"
    grep -Eq '^Status: ok' "$dir/$version-launch-$sample.txt"
    sleep 3
    adb shell dumpsys meminfo "$package" > "$dir/$version-memory-$sample.txt"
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
    return [int(re.search(regex, p.read_text(), re.M).group(1)) for p in sorted(folder.glob(f"{tag}-{kind}-*.txt"))]
cold = samples("launch", r"^TotalTime:\s*(\d+)")
pss = samples("memory", r"TOTAL PSS:\s*(\d+)")
print(f"SIGNED_PROFILE {tag} cold_ms={cold} median={statistics.median(cold)} pss_kib={pss} median={statistics.median(pss)}")
PY
