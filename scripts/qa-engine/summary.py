"""Write paired QA medians from device observations; reject missing or duplicate trials."""
import json
import statistics
import sys
from pathlib import Path


def summarize(root):
    print("### PlaybackService on Android 36")
    print("Median of 3 starts per source. CPU and PSS refer to the app process.")
    print()
    print("|Engine|Source|Service start, ms|First published position, ms|Observed buffering, ms|Process CPU, ms|PSS, KiB|Unsigned release APK, bytes|")
    print("|---|---|---:|---:|---:|---:|---:|---:|")
    for engine in ("platform", "media3"):
        path = root / engine
        rows = [json.loads(line) for line in (path / "samples.jsonl").read_text().splitlines()]
        expected = {(mode, n) for mode in ("local", "online") for n in range(3)}
        if (len(rows) != len(expected) or {(r["mode"], r["round"]) for r in rows} != expected
                or any(r["engine"] != engine for r in rows)):
            raise ValueError(f"{engine}: incomplete or mismatched samples")
        size = int((path / "release-bytes.txt").read_text())
        for mode in ("local", "online"):
            metrics = ["serviceStartedMs", "firstPublishedPositionMs", "observedBufferingMs",
                       "processCpuMs", "appPssKiB"]
            values = [statistics.median(r[key] for r in rows if r["mode"] == mode) for key in metrics]
            print("|" + "|".join(map(str, (engine, mode, *values, size))) + "|")


if __name__ == "__main__":
    summarize(Path(sys.argv[1]))
