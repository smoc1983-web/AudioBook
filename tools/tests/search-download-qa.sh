#!/usr/bin/env bash
# Each group starts a fresh instrumentation process on the same Android 36 emulator.
# Preserve results even when a different group or the device WebView fails.
set -euo pipefail

reports=app/build/reports/search-download-qa
mkdir -p "$reports"
failed=0
run_suite() {
  local group="$1" classes="$2"
  local result="$reports/$group"
  mkdir -p "$result"
  local selected="com.audiobookdownloader.${classes//,/,com.audiobookdownloader.}"
  adb logcat -c
  adb logcat -b crash -c
  if ! GITHUB_RUN_NUMBER=104 gradle :app:connectedDebugAndroidTest -PaudiobookChannel=test \
      "-Pandroid.testInstrumentationRunnerArguments.class=$selected" --max-workers=2 --console=plain; then
    failed=1
    # Capture crash evidence before subsequent suites clear the buffers.
    adb logcat -b crash -d -v threadtime > "$result/crash.txt" || true
    adb logcat -d -v threadtime -s AndroidRuntime:E DEBUG:E libc:F ActivityManager:W '*:S' > "$result/process-errors.txt" || true
    cat "$result/crash.txt"
  fi
  if [[ -d app/build/outputs/androidTest-results/connected/debug ]]; then
    cp -R app/build/outputs/androidTest-results/connected/debug "$result/"
  fi
  adb logcat -d -s AudioBookSearchQA:I AudioBookDownloadQA:I '*:S' | tee "$result/measurements.txt"
}

run_suite ui CycleSubscriptionsNavigationTest,CollectionTransferTest,NovaListeningFeaturesTest,SearchScrollTest,SearchFiltersTest,RankedAudioSearchTest,UpdateScreenTest,LatestMenuRegressionTest,LibraryExperienceTest,OfficialSeriesTest,EditionDownloadTest,MiniPlayerSwipeTest
run_suite search SearchConcurrencyAndroidTest,SearchEditionsTest
run_suite discovery DiscoveryHomeTest
run_suite holiday HolidayAppearanceTest
run_suite bittorrent TorrentEngineTest,TorrentContentsUiTest,TorrentAppearanceTest
run_suite downloads DownloadRetryTest,DurableQueueTest,DownloadQueueStoreTest
run_suite playback FayrollPlaybackRegressionTest
run_suite library BookDeletionTest,CollectionDownloadTest,Stage8ProgressFolderTest
exit "$failed"
