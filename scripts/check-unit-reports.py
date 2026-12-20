"""Both JVM variants must execute a nonempty suite without skipped tests."""
from pathlib import Path
import xml.etree.ElementTree as ET

for variant in ('testDebugUnitTest', 'testReleaseUnitTest'):
    folder = Path('app/build/test-results') / variant
    tests = [t for report in folder.glob('TEST-*.xml') for t in ET.parse(report).iter('testcase')]
    if not tests or any(t.find(tag) is not None for t in tests for tag in ('error','failure','skipped')):
        raise SystemExit(f'{variant}: missing, failed or skipped unit tests')
    print(variant, len(tests), 'passed')
