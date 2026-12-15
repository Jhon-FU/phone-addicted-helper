"""Check the packaged release manifest, including the private shortcut entry."""
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile


def check_entry(manifest: str) -> None:
    # Restrict checks to the activity's own attributes, never a sibling's or a child's.
    activities = re.findall(r"^ +E: activity .*\n((?: +A: .*\n)+)", manifest, re.MULTILINE)
    name = '="io.github.jhonfu.daodian.entry.EntryActivity"'
    entries = [attrs for attrs in activities if name in attrs]
    if len(entries) != 1:
        raise SystemExit("Missing or duplicate shortcut entry activity")
    for attr, value in (("exported", "false"), ("excludeFromRecents", "true"), ("noHistory", "true")):
        if not re.search(rf"android:{attr}\(0x[0-9a-fA-F]+\)={value}$", entries[0], re.MULTILINE):
            raise SystemExit(f"Expected shortcut entry android:{attr}={value}")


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
    check_entry(subprocess.check_output(
        [tool, "dump", "xmltree", "--file", "AndroidManifest.xml", path], encoding="utf-8"
    ))
    with ZipFile(path) as apk:
        bad = [n for n in apk.namelist() if n.lower().endswith(
            (".jks", ".p12", ".keystore", ".pem", ".dpapi", ".log", "local.properties"))]
        if bad:
            raise SystemExit(f"Unexpected private files: {bad}")
    print("Release package, SDK range, permissions, shortcut entry and file checks passed.")


if __name__ == "__main__":
    check(Path(sys.argv[1]))
