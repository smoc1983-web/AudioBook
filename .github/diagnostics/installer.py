"""One-off diagnostic: file manager -> Android PackageInstaller, no candidate adb install."""
import hashlib, re, subprocess as sp, sys, time
from pathlib import Path
import xml.etree.ElementTree as ET

pkg='com.audiobookdownloader.preview'
arm=sys.argv[1]=='arm'
name='Audiobook-Preview'+('-arm64-v8a' if arm else '')+'.apk'
apk=Path('dist')/name
expected=('e12ea6a9a1ac4e9b5f5c6b64746ea1427d37f8516e33181e5b8b15f1aced0d20' if arm else
          '43ad5d3980ce7573441d6ef9cbc30cbc510bd0d810ad165f5b7148eb333a0bfd')
def adb(*args):
    return sp.check_output(['adb',*args],text=True,timeout=40).strip()
def shell(*args):
    return adb('shell',*args)
def nodes():
    time.sleep(1)
    if 'dumped to' not in shell('uiautomator','dump','/sdcard/installer.xml'):
        return []
    root=ET.fromstring(adb('exec-out','cat','/sdcard/installer.xml'))
    return [n.attrib for n in root.iter('node')]
def tap(n):
    x,y,r,b=map(int,re.findall(r'\d+',n['bounds']))
    print('Tap',n['package'],n['text'][:50],flush=True)
    shell('input','tap',str((x+r)//2),str((y+b)//2))
def screen(ns):
    print('UI',list(dict.fromkeys((n['package'],n['text'][:64]) for n in ns
          if n['text'] and not n['package'].endswith('systemui')))[:16],flush=True)
def version():
    return re.search(r'versionCode=(\d+)',shell('dumpsys','package',pkg))[1]
def main():
    assert adb('get-serialno').startswith('emulator-')
    assert hashlib.sha256(apk.read_bytes()).hexdigest()==expected
    assert hashlib.sha256(Path('baseline.apk').read_bytes()).hexdigest()=='2a4ccee543bff297b7ef5e6c5dbc815d7612b7875eba99102cfddbf7816abb99'
    assert 'Success' in adb('install','--abi','arm64-v8a','baseline.apk')
    assert version()=='100151'
    dst='/sdcard/Download/'+name
    adb('push',str(apk),dst)
    assert shell('sha256sum',dst).split()[0]==expected
    shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file://'+dst)
    docs=next(n.split(':')[1] for n in shell('pm','list','packages','documentsui').splitlines() if n.endswith('.documentsui'))
    folder='content://com.android.externalstorage.documents/document/primary%3ADownload'
    shell('am','start','-W','-a','android.intent.action.VIEW','-d',folder,'-t','vnd.android.document/directory','-p',docs)
    confirmed=False
    for i in range(24):
        if confirmed and version()=='100152': break
        ns=nodes()
        if not ns:continue
        screen(ns)
        clicked=False
        for n in sorted(ns,key=lambda item: not item['text'].lower().startswith('audiobook')):
            text=n['text'].lower()
            owner=n['package']
            if owner==docs and (text.startswith('audiobook') or text in ('download','downloads')):
                tap(n);clicked=True;break
            if owner.endswith(('.packageinstaller','.permissioncontroller')) and text=='update':
                tap(n);confirmed=True;clicked=True;break
            if owner.endswith(('.packageinstaller','.permissioncontroller')) and text=='settings':
                tap(n);clicked=True;break
            if owner=='com.android.settings' and n.get('checkable')=='true' and n['checked']=='false' and any('allow from this source' in m['text'].lower() for m in ns):
                tap(n);time.sleep(1)
                if any(m['package']==owner for m in nodes()):shell('input','keyevent','4')
                clicked=True;break
        if not confirmed and i==3:shell('am','start','-a','android.intent.action.VIEW_DOWNLOADS')
        if not clicked and i>=8:break
    print('Update tapped:',confirmed,'installed version:',version())
    assert confirmed and version()=='100152'
    path=shell('pm','path',pkg).removeprefix('package:')
    assert shell('sha256sum',path).split()[0]==expected
    print('UI update verified',name,expected)
try:
    main()
except Exception:
    logs=shell('logcat','-t','1200','-v','brief')
    print('Package errors:',sorted(set(re.findall(r'INSTALL_[A-Z_]+|STATUS_FAILURE_[A-Z_]+',logs))))
    raise
