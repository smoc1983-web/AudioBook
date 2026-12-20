"""Run the former test-branch suites against the installed, signed primary app."""
from collections import Counter
import hashlib
from pathlib import Path
import re
import subprocess

SUITES = (
    'CollectionTransferTest', 'NovaListeningFeaturesTest', 'SearchScrollTest',
    'SearchFiltersTest', 'RankedAudioSearchTest', 'UpdateScreenTest',
    'LatestMenuRegressionTest', 'LibraryExperienceTest', 'OfficialSeriesTest',
    'EditionDownloadTest', 'MiniPlayerSwipeTest', 'CycleSubscriptionsNavigationTest',
)
NAMESPACE = 'com.audiobookdownloader'
PACKAGE = NAMESPACE + '.preview'


def cases(name):
    folder = Path('app/src/androidTest/java/com/audiobookdownloader')
    path, = folder.glob(name + '.*')
    src = path.read_text()
    names = re.findall(r'@Test(?:\([^)]*\))?\s*(?:public\s+void|fun)\s+(\w+)\s*\(', src)
    if not names or src.count('@Test') != len(names):
        raise ValueError(f'Check test declarations in {name}')
    return names


def validate(output, expected):
    completed = []
    method = None
    for line in output.splitlines():
        if line.startswith('INSTRUMENTATION_STATUS: test='):
            method = line.split('=', 1)[1]
        if line.startswith('INSTRUMENTATION_STATUS_CODE: '):
            status = int(line.rsplit(' ', 1)[1])
            if status == 0:
                completed.append(method)
            elif status not in (1, 2):
                raise ValueError(f'Failure or skip: {method}, status {status}')
            method = None
    if Counter(completed) != Counter(expected) or 'INSTRUMENTATION_CODE: -1' not in output.splitlines():
        raise ValueError('Missing, duplicate or incomplete Android tests')


def run_signed_suites(apk, runner, cert, run):
    # The release job supplies its existing instrumentation, never a second build of the app.
    if not runner.is_file() or cert(runner) != cert(apk):
        raise ValueError('Matching signed Android instrumentation is required')
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    installed = run('adb','shell','pm','path',PACKAGE).strip().removeprefix('package:')
    if run('adb','shell','sha256sum',installed).split()[0] != digest:
        raise ValueError('Unexpected installed package bytes')
    if 'Success' not in run('adb','install','-r','-t',str(runner)):
        raise ValueError('Instrumentation installation failed')
    for name in SUITES:
        print('Checking', name, flush=True)
        report = subprocess.check_output([
            'adb','shell','am','instrument','-w','-r','-e','class',NAMESPACE+'.'+name,
            PACKAGE+'.test/androidx.test.runner.AndroidJUnitRunner'
        ], text=True, timeout=600)
        validate(report, cases(name))
    return digest
