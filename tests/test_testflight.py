import os
import plistlib
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tools import testflight


class TestFlightTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.work = Path(temporary.name)
        self.app = self.work / "RaceLoggerURN.xcarchive/Products/Applications/RaceLoggerURN.app"
        self.app.mkdir(parents=True)
        self.info = {
            "CFBundleIdentifier": "io.github.falconts50.urn.mobile",
            "CFBundleVersion": "5.1",
            "CFBundleShortVersionString": "0.1.1",
            "UISupportedExternalAccessoryProtocols": ["com.vgatemall"],
            "CFBundleIcons": {"CFBundlePrimaryIcon": {"CFBundleIconName": "AppIcon"}},
        }
        (self.app / "Info.plist").write_bytes(plistlib.dumps(self.info))
        (self.app / "Assets.car").touch()
        privacy = testflight.MOBILE / "iosApp/iosApp/PrivacyInfo.xcprivacy"
        (self.app / privacy.name).write_bytes(privacy.read_bytes())
        self.enterContext(patch.dict(os.environ, {}, clear=True))
        self.run_command = self.enterContext(patch("tools.testflight.subprocess.run"))

    def test_unsigned_archive_never_exports(self):
        testflight.archive_release(self.work, upload=False)
        self.run_command.assert_called_once()
        command = self.run_command.call_args.args[0]
        self.assertIn("CODE_SIGNING_ALLOWED=NO", command)
        self.assertNotIn("-allowProvisioningUpdates", command)
        self.assertFalse(list(self.work.glob("*.p8")))

    def test_upload_requires_manual_main_and_credentials_before_xcode(self):
        for event, ref, expected in [
            ("push", "refs/heads/main", "manual run"),
            ("workflow_dispatch", "refs/heads/feature", "manual run"),
            ("workflow_dispatch", "refs/heads/main", "APPLE_TEAM_ID"),
        ]:
            with self.subTest(event=event, ref=ref):
                os.environ.update(GITHUB_EVENT_NAME=event, GITHUB_REF=ref)
                with self.assertRaisesRegex(SystemExit, expected):
                    testflight.archive_release(self.work, upload=True)
        self.run_command.assert_not_called()

    def test_retry_uploads_only_to_internal_testflight(self):
        os.environ.update(
            GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_REF="refs/heads/main",
            GITHUB_RUN_NUMBER="12", GITHUB_RUN_ATTEMPT="2",
            APPLE_TEAM_ID="TESTTEAM01", ASC_KEY_ID="TESTKEY001",
            ASC_ISSUER_ID="00000000-0000-0000-0000-000000000000",
            ASC_PRIVATE_KEY="-----BEGIN PRIVATE KEY-----\nfixture\n-----END PRIVATE KEY-----",
        )
        self.info["CFBundleVersion"] = "16.2"
        (self.app / "Info.plist").write_bytes(plistlib.dumps(self.info))
        testflight.archive_release(self.work, upload=True)
        archive, verify, export = [call.args[0] for call in self.run_command.call_args_list]
        self.assertIn("CURRENT_PROJECT_VERSION=16.2", archive)
        self.assertNotIn("ASC_PRIVATE_KEY", os.environ)
        self.assertEqual(verify[:2], ["codesign", "--verify"])
        self.assertIn("-exportArchive", export)
        options = plistlib.loads(Path(export[export.index("-exportOptionsPlist") + 1]).read_bytes())
        self.assertEqual(options["destination"], "upload")
        self.assertTrue(options["testFlightInternalTestingOnly"])
        self.assertFalse(options["manageAppVersionAndBuildNumber"])

    def test_rejects_incomplete_compiled_app(self):
        for key in ("CFBundleIdentifier", "CFBundleVersion", "UISupportedExternalAccessoryProtocols", "CFBundleIcons"):
            with self.subTest(missing=key):
                info = self.info.copy()
                del info[key]
                (self.app / "Info.plist").write_bytes(plistlib.dumps(info))
                with self.assertRaises(SystemExit):
                    testflight.check_app(self.app, "5.1")
