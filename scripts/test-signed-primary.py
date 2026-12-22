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


def diagnostics(output):
    # Only class names, methods and source positions from the synthetic emulator.
    # No exception messages, user strings, file paths or URLs.
    for block in re.split(r"(?m)^INSTRUMENTATION_STATUS: stack=", output):
        causes = re.findall(r"(?m)(?:^|Caused by: |: )([a-zA-Z_$][\w$.]*(?:Exception|Error))\b", block)
        if not causes:
            continue
        tests = re.findall(r"(?m)^INSTRUMENTATION_STATUS: test=(\w+)",block)
        frames = re.findall(r"\bat ([\w.$<>]+\([\w.$:-]+\))",block)
        project = [f for f in frames if f.startswith(("com.audiobookdownloader.", "androidx.startup.", "androidx.work."))]
        print("CI failure", tests[:1], causes[:8], (project[:6]+frames[:3]+frames[-3:]),flush=True)
        for cause in re.split("Caused by: ",block)[1:6]:
            print("Cause frames", re.findall(r"\bat ([\w.$<>]+\([\w.$:-]+\))",cause)[:5], flush=True)
        for method in re.findall(r'NoSuchMethodError: [^\n]*?method ([\w$./;()\[<>-]+)',block):
            print("Missing method", method[:160], flush=True)
        for cls in re.findall(r'(?:class "|descriptor: L|ClassNotFoundException: )([a-zA-Z0-9_.$/]+)',block):
            if cls.startswith(("androidx.", "androidx/", "com.audiobookdownloader.", "com/audiobookdownloader/")):
                print("Missing class", cls, flush=True)


def main():
    assert os.environ["CI"] == "true" and adb("get-serialno").startswith("emulator-")
    assert int(adb("shell", "getprop", "ro.build.version.sdk")) >= 37
    apk = Path("dist/Audiobook-Preview.apk")
    expected = hashlib.sha256(apk.read_bytes()).hexdigest()
    installed = adb("shell", "pm", "path", PKG).removeprefix("package:")
    assert installed.startswith("/data/app/") and "\n" not in installed
    assert adb("shell", "sha256sum", installed).split()[0] == expected
    # Finish the upgrade probe before registering the second instrumentation
    # package against the same target. Keep the upgraded app and its data.
    assert "Success" in adb("uninstall", PKG + ".upgradeprobe")
    launched = adb("shell", "am", "start", "-S", "-W", "-n", PKG + "/" + ROOT + "MainActivity")
    assert "Status: ok" in launched
    assert adb("shell", "pidof", PKG)
    print("Signed app launched after upgrade", flush=True)
    runner, = Path("app/build/outputs/apk/androidTest/release").glob("*.apk")
    assert "Success" in adb("install", "-r", "-t", str(runner))
    groups = Path("scripts/primary-suites.txt").read_text().splitlines()
    assert len(groups) == 6 and all(groups)
    counts = {}
    failures = []
    # Two distinct instrumentation processes with no data clear between them.
    suite = ROOT + "LibraryRootsTest"
    method = "realReadOnlyPersistentGrantSurvivesReconnectAndRevocationDoesNotClearTheOtherRoot"
    for phase in ("seed", "verify"):
        adb("shell", "am", "force-stop", PKG)
        output = adb("shell", "am", "instrument", "-w", "-r", "-e", "roots_phase", phase,
                     "-e", "class", suite + "#" + method, PKG + ".test/androidx.test.runner.AndroidJUnitRunner")
        if not passed(output, [suite]):
            diagnostics(output)
            raise RuntimeError("Storage verification failed in " + phase)
        counts["folder-" + phase] = 1
        print("Storage", phase, "passed", flush=True)
    for group in groups:
        suites = [ROOT + name for name in group.split(",")]
        # As with connectedAndroidTest, start each batch with fresh fixture data.
        assert adb("shell", "pm", "clear", PKG) == "Success"
        adb("logcat", "-c")
        live = "ShelfSourceTest" in group and os.environ.get("APP_NUMBER") == "154"
        args = ["-e", "shelf_live", "1"] if live else []
        output = adb("shell", "am", "instrument", "-w", "-r", *args, "-e", "class", ",".join(suites),
                     PKG + ".test/androidx.test.runner.AndroidJUnitRunner", timeout=900)
        if not passed(output, suites):
            diagnostics(output)
            diagnostics(adb("logcat", "-b", "crash", "-d", "-v", "raw"))
            print("Failed batch", group, re.findall(r"(?m)^(?:[\w$.]+(?:Exception|Error)|INSTRUMENTATION_STATUS: test=\w+)",output)[-6:])
            failures.append(group)
            continue
        if live:
            observations = re.findall(r"(?m)^INSTRUMENTATION_STATUS: shelf=(SHELF_[0-9]+_[a-z_]+)\s*$", output)
            print("External observations (separate from offline assertions)", observations, flush=True)
        counts[group] = output.count("INSTRUMENTATION_STATUS_CODE: 0")
        print(group, counts[group], "passed", flush=True)
    assert adb("shell", "sha256sum", installed).split()[0] == expected
    if failures:
        raise RuntimeError(f"Failed, incomplete or skipped instrumentation in {len(failures)} batches")
    Path("startup-evidence/primary-suites.json").write_text(json.dumps({"sha256": expected, "tests": counts}))


if __name__ == "__main__":
    main()
