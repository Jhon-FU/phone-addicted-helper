"""Fail CI on a release manifest that exceeds the reviewed Android permission set."""
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile


def check(path: Path) -> None:
    sdk = Path(os.environ["ANDROID_HOME"])
    command = "aapt2.exe" if os.name == "nt" else "aapt2"
    tool = sdk / "build-tools" / "36.0.0" / command
    info = subprocess.check_output([tool, "dump", "badging", path], encoding="utf-8")
    expected = {
        "android.permission.RECEIVE_BOOT_COMPLETED",
        "android.permission.SCHEDULE_EXACT_ALARM",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
        "io.github.jhonfu.daodian.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    }
    actual = set(re.findall(r"^uses-permission[^:]*: name='([^']+)'", info, re.MULTILINE))
    if expected != actual:
        raise SystemExit(f"Unexpected permission changes: {sorted(actual ^ expected)}")
    for token in ("name='io.github.jhonfu.daodian'", "minSdkVersion:'26'", "targetSdkVersion:'37'",
                  "launchable-activity: name='io.github.jhonfu.daodian.MainActivity'"):
        if token not in info:
            raise SystemExit(f"Missing release property: {token}")
    if "application-debuggable" in info:
        raise SystemExit("Debuggable release")
    with ZipFile(path) as apk:
        bad = [n for n in apk.namelist() if n.lower().endswith(
            (".jks", ".p12", ".keystore", ".pem", ".dpapi", ".log", "local.properties"))]
        if bad:
            raise SystemExit(f"Unexpected private files: {bad}")
    print("Release package, SDK range, permissions and file checks passed.")


if __name__ == "__main__":
    check(Path(sys.argv[1]))
