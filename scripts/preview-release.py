"""Publish only an isolated, signed APK. No credentials enter the manifest or APK."""
import hashlib,json,os,re,shutil,subprocess
from pathlib import Path
abi=os.environ.get('PREVIEW_PACKAGE_ABI','universal')
assert abi in ('universal','arm64-v8a')
apk_name='Audiobook-Preview.apk' if abi=='universal' else 'Audiobook-Preview-arm64-v8a.apk'
metadata_name='preview-update.json' if abi=='universal' else 'preview-arm64-v8a-update.json'
apk=Path('app/build/outputs/apk/release/app-release.apk')
build_tools=Path(os.environ['ANDROID_HOME'])/'build-tools/35.0.0'
identity=subprocess.check_output([str(build_tools/'aapt'),'dump','badging',str(apk)],text=True)
m=re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",identity)
assert m and m[1]=='com.audiobookdownloader.preview', 'Refusing to publish the stable package'
assert 'application-debuggable' not in identity
version=int(m[2]);assert version==100000+int(os.environ['GITHUB_RUN_NUMBER'])
manifest_tree=subprocess.check_output([str(build_tools/'aapt'),'dump','xmltree',str(apk),'AndroidManifest.xml'],text=True)
assert "application-label:'Audiobook'" in identity, 'Application must be named Audiobook'
assert 'com.audiobookdownloader.preview.updates' in manifest_tree
assert 'com.audiobookdownloader.preview.diagnostic_reports' in manifest_tree
certificate=subprocess.check_output([str(build_tools/'apksigner'),'verify','--verbose','--print-certs',str(apk)],text=True)
fingerprint=re.search(r'Signer #1 certificate SHA-256 digest: ([0-9a-f]+)',certificate)[1]
EXPECTED_PREVIEW_SIGNER='3a4cecd14bb3e983843871766909c3f07b3dc64379800f3e270e4a27d39affb7'
assert fingerprint==EXPECTED_PREVIEW_SIGNER, 'Preview signing identity differs from installed releases; refusing publication'
# Compare with the latest published identity before exposing a newly signed APK.
old=json.loads(subprocess.check_output(['gh','api',f"repos/{os.environ['GITHUB_REPOSITORY']}/releases?per_page=30"],text=True))
for release in old:
    if not release['draft'] and release['tag_name'].startswith('preview-v'):
        asset=next((a for a in release['assets'] if a['name']=='preview-update.json'),None)
        if asset:
            previous=json.loads(subprocess.check_output(['gh','api','-H','Accept: application/octet-stream',f"repos/{os.environ['GITHUB_REPOSITORY']}/releases/assets/{asset['id']}?download=1"],text=True))
            assert previous['certificateSha256']==fingerprint, 'Preview signing identity changed; refusing publication'
            assert version>previous['versionCode'], 'Version must increase; refusing to replace a published release'
        break
out=Path('dist');out.mkdir(exist_ok=True)
subprocess.run(['python','scripts/audit-installable-apk.py','--apk',str(apk),'--build-tools',str(build_tools),'--output',str(out/'permission-audit.json')],check=True)
shutil.copyfile(apk,out/apk_name)
manifest={'packageName':m[1],'versionCode':version,'versionName':m[3],'size':apk.stat().st_size,
    'sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),'certificateSha256':fingerprint,
    'apk':apk_name,'commit':os.environ['GITHUB_SHA']}
import zipfile
with zipfile.ZipFile(apk) as archive:
    manifest['changes']=json.loads(archive.read('assets/release-notes.json'))['changes'][:12]
    actual={x.filename.split('/')[1] for x in archive.infolist() if x.filename.startswith('lib/') and x.filename.endswith('.so')}
    expected={'armeabi-v7a','arm64-v8a','x86','x86_64'} if abi=='universal' else {'arm64-v8a'}
    assert actual==expected,(abi,actual)
    for arch in expected:
        with archive.open('lib/'+arch+'/libtorrent4j.so') as native:
            assert native.read(4)==b'\x7fELF',arch
if abi=='arm64-v8a':
    universal=json.loads((out/'preview-update.json').read_text())
    for key in ('packageName','versionCode','versionName','certificateSha256','commit','changes'):
        assert universal[key]==manifest[key],key
    assert manifest['size']<universal['size']
    print('ARM64 bytes:',manifest['size'],'universal:',universal['size'])
(out/metadata_name).write_text(json.dumps(manifest,indent=2)+'\n')
if abi=='universal': (out/'tag.txt').write_text(f'preview-v{version}\n')
print(json.dumps(manifest,indent=2))
