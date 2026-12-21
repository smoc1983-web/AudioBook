"""Run all approved suites against the release installed by test-preview-upgrade."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

PKG = "com.audiobookdownloader.preview"
ROOT = "com.audiobookdownloader."


def adb(*args, timeout=90):
    return subprocess.check_output(["adb", *args], text=True, timeout=timeout).strip()


def passed(output, suites):
    codes = re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", output, re.M)
    done = codes.count("0")
    names = set(re.findall(r"^INSTRUMENTATION_STATUS: class=([\w.]+)", output, re.M))
    return (done > 0 and set(codes) <= {"0", "1", "2"} and codes.count("1") == done
            and set(suites) <= names and "INSTRUMENTATION_CODE: -1" in output
            and re.search(rf"OK \({done} tests?\)", output) is not None)


def main():
    assert os.environ["CI"] == "true" and adb("get-serialno").startswith("emulator-")
    assert int(adb("shell", "getprop", "ro.build.version.sdk")) >= 37
    apk = Path("dist/Audiobook-Preview.apk")
    expected = hashlib.sha256(apk.read_bytes()).hexdigest()
    installed = adb("shell", "pm", "path", PKG).removeprefix("package:")
    assert installed.startswith("/data/app/") and "\n" not in installed
    assert adb("shell", "sha256sum", installed).split()[0] == expected
    runner, = Path("app/build/outputs/apk/androidTest/release").glob("*.apk")
    assert "Success" in adb("install", "-t", str(runner))
    groups = Path("scripts/primary-suites.txt").read_text().splitlines()
    assert len(groups) == 6 and all(groups)
    counts = {}
    failures = []
    for group in groups:
        suites = [ROOT + name for name in group.split(",")]
        # As with connectedAndroidTest, start each batch with fresh fixture data.
        assert adb("shell", "pm", "clear", PKG) == "Success"
        output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class", ",".join(suites),
                     PKG + ".test/androidx.test.runner.AndroidJUnitRunner", timeout=900)
        if not passed(output, suites):
            # Report only test identifiers and exception types, never a UI dump.
            print("Failed batch", group, re.findall(r"(?m)^(?:[\w$.]+(?:Exception|Error)|INSTRUMENTATION_STATUS: test=\w+)",output)[-6:])
            failures.append(group)
            continue
        counts[group] = output.count("INSTRUMENTATION_STATUS_CODE: 0")
        print(group, counts[group], "passed", flush=True)
    assert adb("shell", "sha256sum", installed).split()[0] == expected
    if failures:
        raise RuntimeError(f"Failed, incomplete or skipped instrumentation in {len(failures)} batches")
    Path("startup-evidence/primary-suites.json").write_text(json.dumps({"sha256": expected, "tests": counts}))


if __name__ == "__main__":
    main()
