"""Contract for the read-only test branch. Does not dispatch Actions."""
from pathlib import Path
import re
import unittest

flow = Path('.github/workflows/build-test.yml').read_text()

class ChecksOnly(unittest.TestCase):
    def test_never_packages_or_publishes(self):
        for token in ('contents: write','secrets.', 'assemble', 'connectedDebugAndroidTest',
                      'gh release', 'package-test-release', 'test-update.json',
                      'audiobookChannel=test','PREVIEW_KEYSTORE', 'test-v'):
            self.assertNotIn(token, flow, token)
        self.assertIn('contents: read', flow)
        self.assertIn('cancel-in-progress: true', flow)
        self.assertIn('scripts/no-apks.gradle',flow)

    def test_all_offline_checks(self):
        for token in ('current/check.py','test-additional-sources.cjs','test-nova-sources.cjs',
                      'testDebugUnitTest','testReleaseUnitTest','lintRelease','check-android-lint.py',
                      'compileDebugAndroidTestKotlin','compileDebugAndroidTestJavaWithJavac'):
            self.assertIn(token, flow, token)

    def test_release_handoff(self):
        gate = Path('scripts/test-preview-upgrade.py').read_text()
        self.assertIn('preview_device_checks',gate,'Missing release handoff')
        import preview_device_checks as device
        self.assertEqual(len(set(device.SUITES)),12)
        self.assertIn('MiniPlayerSwipeTest', device.SUITES)
        self.assertIn('CycleSubscriptionsNavigationTest', device.SUITES)
        for name in device.SUITES:
            self.assertTrue(device.cases(name), name)

    def test_skipped_duplicate_and_missing(self):
        import preview_device_checks as device
        ok = 'INSTRUMENTATION_STATUS: test=ok\nINSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_CODE: -1'
        device.validate(ok,['ok'])
        for bad in [ok+chr(10)+ok,ok.replace(': 0',': -3'),ok.replace(': 0',': -4'),
                    ok.replace('test=ok','test=different'),'']:
            with self.assertRaises(ValueError):
                device.validate(bad,['ok'])

if __name__ == '__main__':
    unittest.main()
