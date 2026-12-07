"""Seed and verify user data across adb install -r on the disposable Test AVD."""
import json
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

package = "com.audiobookdownloader.test"
prefs = f"/data/data/{package}/shared_prefs/audiobook_downloader.xml"
fixture = {
    "shelves_v1": ("string", json.dumps([{"n":"Upgrade shelf","b":[{"t":"Upgrade book","u":"","c":""}]}])),
    "book_progress_position_Upgrade book": ("int", "54321"),
    "bookmarks_Upgrade book": ("string", '[{"t":1,"p":54321}]'),
    "experience_library_grid": ("boolean", "true"),
}

def adb(*args, **kwargs):
    return subprocess.run(["adb", *args], check=True, stdout=subprocess.PIPE, **kwargs).stdout

mode, = sys.argv[1:]
assert mode in ("seed", "verify")
adb("root")
adb("wait-for-device")
assert adb("shell", "id", "-u").strip() == b"0", "This gate requires the disposable aosp_atd emulator"
adb("shell", "am", "force-stop", package)
root = ET.fromstring(adb("exec-out", "cat", prefs))
holiday_fixture = Path("dist-test/holiday-upgrade-fixture.json")
if mode == "seed":
    applied = root.find("*[@name='holiday_fireplace_applied_v1']")
    already_applied = applied is not None and applied.get("value") == "true"
    holiday_fixture.write_text(json.dumps({"already_applied": already_applied}))
    # The disposable old installation starts in Graphite, a non-holiday theme.
    fixture["glass_theme"] = ("int", "10")
else:
    already_applied = json.loads(holiday_fixture.read_text())["already_applied"]
    fixture["glass_theme"] = ("int", "10" if already_applied else "11")
    applied = root.find("*[@name='holiday_fireplace_applied_v1']")
    assert applied is not None and applied.get("value") == "true", "holiday migration not applied"
    if not already_applied:
        previous = root.find("*[@name='holiday_fireplace_previous_theme']")
        assert previous is not None and previous.get("value") == "10", "previous theme not preserved"
    print("SIGNED_HOLIDAY", "manual theme retained" if already_applied else "automatically applied once")
for key, (kind, value) in fixture.items():
    node = root.find(f"*[@name='{key}']")
    if mode == "seed":
        if node is not None:
            root.remove(node)
        node = ET.SubElement(root, kind, {"name": key})
        if kind == "string":
            node.text = value
        else:
            node.set("value", value)
    else:
        assert node is not None and node.tag == kind, key
        actual = node.text if kind == "string" else node.get("value")
        assert actual == value, key
if mode == "seed":
    # The old app created this file. Overwrite its contents in place to preserve uid and SELinux label.
    adb("shell", "-T", f"cat > {prefs}", input=ET.tostring(root, encoding="utf-8", xml_declaration=True))
print("SIGNED_RETENTION", mode, "collection, chapter position, bookmark, library layout")

