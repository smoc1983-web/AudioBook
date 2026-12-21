"""Consume only the immutable artifact of this run's successful emulator job."""
from pathlib import Path
import json
import os
import runpy
import subprocess

publisher = runpy.run_path("scripts/publish-verified-preview.py")
root = Path("candidate/dist")
evidence = root.parent / "startup-evidence"
apk = root / "Audiobook-Preview.apk"
metadata = root / "preview-update.json"
manifest = json.loads(metadata.read_text())
upgrade = json.loads((evidence / "installed-upgrade.json").read_text())
suites = json.loads((evidence / "primary-suites.json").read_text())
sha = os.environ["VERIFIED_SHA"]
source = os.environ["GITHUB_SHA"]
assert os.environ["GITHUB_REPOSITORY"] == publisher["REPOSITORY"]
assert os.environ["GITHUB_REF"] == "refs/heads/main" and os.environ["GITHUB_EVENT_NAME"] == "push"
assert sha == publisher["digest"](apk) == manifest["sha256"] == suites["sha256"]
assert manifest["commit"] == source and manifest["packageName"] == publisher["PACKAGE"]
assert manifest["certificateSha256"] == publisher["CERTIFICATE"]
assert manifest["size"] == apk.stat().st_size and manifest["apk"] == apk.name
assert manifest["versionCode"] == publisher["code"](manifest["versionName"]) == upgrade["newCode"] > upgrade["baselineCode"]
assert all(upgrade[key] is True for key in ("oldUpdaterOpenedSystemConfirmation", "androidPackageReplacementSucceeded",
           "certificateUnchanged", "privateAudioFileChecksumPreserved", "settingsCollectionFolderAndPrivateFilePreserved"))
assert list(suites["tests"]) == Path("scripts/primary-suites.txt").read_text().splitlines()
assert all(n > 0 for n in suites["tests"].values())
files = {p.name: p for p in (apk, metadata)}
compact_meta = root/'preview-arm64-v8a-update.json'
compact = json.loads(compact_meta.read_text())
arm = root/'Audiobook-Preview-arm64-v8a.apk'
arm_upgrade = json.loads((evidence/'installed-arm64.json').read_text())
assert upgrade['sha256']==sha
assert compact['apk']==arm.name and compact['size']==arm.stat().st_size < apk.stat().st_size
assert compact['sha256']==publisher['digest'](arm)==arm_upgrade['sha256']
for field in ('packageName','versionCode','versionName','certificateSha256','commit','changes'):
    assert compact[field]==manifest[field]
for field in ('baselineCode','newCode','oldUpdaterOpenedSystemConfirmation','androidPackageReplacementSucceeded',
              'certificateUnchanged','privateAudioFileChecksumPreserved','settingsCollectionFolderAndPrivateFilePreserved'):
    assert arm_upgrade[field]==upgrade[field]
files.update({arm.name:arm,compact_meta.name:compact_meta})
release = publisher["publish"](root, manifest["versionName"], source, manifest, files)
public = publisher["api"]("releases?per_page=30")
assert next(r for r in public if not r["draft"] and r["tag_name"].startswith("preview-v"))["id"] == release["id"]
for file in files.values():
    url = f'https://github.com/{publisher["REPOSITORY"]}/releases/download/{release["tag_name"]}/{file.name}'
    dest = file.with_suffix(".download")
    subprocess.run(["curl", "--fail", "--silent", "--location", "--retry", "5", "--retry-all-errors",
                    "--proto", "=https", "--max-time", "180", "-o", dest, url], check=True)
    assert publisher["digest"](dest) == publisher["digest"](file)
print(release["html_url"])
