"""Archive Race Logger URN for iPhone. The default run never signs or uploads."""

import argparse
import os
import plistlib
import re
import subprocess
import tempfile
from pathlib import Path

MOBILE = Path(__file__).resolve().parents[1] / "mobile"
BUNDLE_ID = "io.github.falconts50.urn.mobile"


def check_app(app, build):
    with (app / "Info.plist").open("rb") as file:
        info = plistlib.load(file)
    if info.get("CFBundleIdentifier") != BUNDLE_ID or info.get("CFBundleVersion") != build:
        raise SystemExit("Unexpected bundle identifier or build number")
    if "com.vgatemall" not in info.get("UISupportedExternalAccessoryProtocols", []):
        raise SystemExit("Missing vLinker MS protocol")
    icon = info.get("CFBundleIcons", {}).get("CFBundlePrimaryIcon", {})
    if icon.get("CFBundleIconName") != "AppIcon" or not (app / "Assets.car").is_file():
        raise SystemExit("Missing compiled app icon")
    with (app / "PrivacyInfo.xcprivacy").open("rb") as file:
        privacy = plistlib.load(file)
    if not privacy.get("NSPrivacyAccessedAPITypes"):
        raise SystemExit("Missing required reason API declarations")
    print(f"Verified {BUNDLE_ID} {info['CFBundleShortVersionString']} ({build})", flush=True)


def signing_credentials(work):
    if (os.getenv("GITHUB_EVENT_NAME"), os.getenv("GITHUB_REF")) != ("workflow_dispatch", "refs/heads/main"):
        raise SystemExit("Upload requires a manual run on main")
    team = os.getenv("APPLE_TEAM_ID", "").strip()
    key = os.getenv("ASC_KEY_ID", "").strip()
    issuer = os.getenv("ASC_ISSUER_ID", "").strip()
    private_key = os.environ.pop("ASC_PRIVATE_KEY", "").strip()
    if not all(re.fullmatch(r"[A-Z0-9]{10}", value) for value in (team, key)):
        raise SystemExit("Set APPLE_TEAM_ID and ASC_KEY_ID in the testflight environment")
    if not re.fullmatch(r"[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}", issuer):
        raise SystemExit("Set ASC_ISSUER_ID to the issuer UUID of a team key")
    if not private_key.startswith("-----BEGIN PRIVATE KEY-----") or not private_key.endswith("-----END PRIVATE KEY-----"):
        raise SystemExit("Set ASC_PRIVATE_KEY to the complete .p8 file contents")
    path = work / f"AuthKey_{key}.p8"
    path.touch(mode=0o600)
    path.write_text(private_key + "\n", encoding="utf-8")
    return team, [
        "-allowProvisioningUpdates", "-authenticationKeyPath", str(path),
        "-authenticationKeyID", key, "-authenticationKeyIssuerID", issuer,
    ]


def archive_release(work, upload):
    archive = work / "RaceLoggerURN.xcarchive"
    # Start above device build 4. A retry of a run also gets its own CFBundleVersion.
    build = f"{4 + int(os.environ.get('GITHUB_RUN_NUMBER', '1'))}.{int(os.environ.get('GITHUB_RUN_ATTEMPT', '1'))}"
    if upload:
        team, auth = signing_credentials(work)
        signing = [f"DEVELOPMENT_TEAM={team}", "CODE_SIGN_STYLE=Automatic", *auth]
    else:
        signing = ["CODE_SIGNING_ALLOWED=NO", "CODE_SIGNING_REQUIRED=NO", "CODE_SIGN_IDENTITY="]

    subprocess.run([
        "xcodebuild", "-project", "iosApp/iosApp.xcodeproj", "-scheme", "iosApp",
        "-configuration", "Release", "-destination", "generic/platform=iOS",
        "-archivePath", str(archive), "-derivedDataPath", str(work / "DerivedData"),
        f"CURRENT_PROJECT_VERSION={build}", *signing, "archive",
    ], cwd=MOBILE, check=True)
    app = archive / "Products/Applications/RaceLoggerURN.app"
    check_app(app, build)
    if not upload:
        return

    subprocess.run(["codesign", "--verify", "--strict", str(app)], check=True)
    options = work / "ExportOptions.plist"
    options.write_bytes(plistlib.dumps({
        "method": "app-store-connect",
        "destination": "upload",
        "teamID": team,
        "signingStyle": "automatic",
        "testFlightInternalTestingOnly": True,
        "manageAppVersionAndBuildNumber": False,
        "uploadSymbols": True,
    }))
    subprocess.run([
        "xcodebuild", "-exportArchive", "-archivePath", str(archive),
        "-exportPath", str(work / "export"), "-exportOptionsPlist", str(options), *auth,
    ], cwd=MOBILE, check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upload", action="store_true", help="Sign and send to internal TestFlight")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="urn-archive-", dir=os.getenv("RUNNER_TEMP")) as directory:
        archive_release(Path(directory), args.upload)
