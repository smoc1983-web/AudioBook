#!/usr/bin/env bash
# The two APKs run on the same Android image. Reset only the disposable QA install.
set -euo pipefail
results="$RUNNER_TEMP/engine-comparison"
python3 scripts/qa-engine/fixture.py > "$results/http.log" 2>&1 &
server_pid=$!
trap 'kill "$server_pid" 2>/dev/null || true' EXIT
adb reverse tcp:8765 tcp:8765
failed=0
for engine in platform media3; do
    inputs="$results/$engine"
    pkg="com.audiobookdownloader.test.qa01.$engine"
    adb install -r -t "$inputs/app.apk"
    adb install -r -t "$inputs/test.apk"
    adb shell pm clear "$pkg"
    adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
    runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
    classes=SeekHistoryAndroidTest,LocalContinuationPlaybackTest,BookProgressWidgetTest,BookmarkUiTest,PlaybackOptionsUiTest,IdlePlaybackTest
    classes=com.audiobookdownloader.${classes//,/,com.audiobookdownloader.}
    adb shell am instrument -w -e qaEngine "$engine" -e class com.audiobookdownloader.EngineComparisonTest "$runner" | tee "$inputs/benchmark.txt"
    if ! grep -Eq '^OK \([1-9][0-9]* tests?\)' "$inputs/benchmark.txt"; then failed=1; fi
    adb shell am force-stop "$pkg"
    adb shell am instrument -w -e class "$classes" "$runner" | tee "$inputs/instrumentation.txt"
    if ! grep -Eq '^OK \([1-9][0-9]* tests?\)' "$inputs/instrumentation.txt"; then failed=1; fi
    adb exec-out run-as "$pkg" cat files/qa-engine.jsonl > "$inputs/samples.jsonl" || failed=1
    if [[ $(wc -l < "$inputs/samples.jsonl") != 6 ]]; then failed=1; fi
    cat "$inputs/samples.jsonl"
    adb shell am force-stop "$pkg"
done
exit "$failed"
