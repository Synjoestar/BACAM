"""Exercise one permission on the disposable API 34 Control emulator."""
import argparse
import re
import subprocess
import time
import xml.etree.ElementTree as ET


PACKAGE = "id.surya.smartteleprompter.debug"


def exercise(adb, serial, permission):
    def shell(*args):
        return subprocess.check_output(
            [adb, "-s", serial, "shell", *args], timeout=45, text=True
        ).strip()

    def wait_for(package, **attrs):
        for _ in range(6):
            dump = shell("xml=/data/local/tmp/r1permission.xml; : > $xml && "
                         "uiautomator dump $xml >/dev/null && cat $xml")
            if "</hierarchy>" in dump:
                root = ET.fromstring(dump.split("</hierarchy>")[0] + "</hierarchy>")
                for node in root.iter("node"):
                    if node.get("package") == package and all(
                        node.get(k) == v for k, v in attrs.items()
                    ):
                        return node
            time.sleep(1)
        raise AssertionError(f"Missing {package} {attrs}")

    def tap(node):
        x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
        shell("input", "tap", str((x + right) // 2), str((y + bottom) // 2))

    if not re.fullmatch(r"emulator-\d+", serial) or shell("getprop", "ro.boot.qemu.avd_name") != "Control":
        raise RuntimeError("Use the disposable Control emulator")
    if shell("getprop", "ro.build.version.sdk") != "34":
        raise RuntimeError("Expected API 34")
    for name in ("CAMERA", "RECORD_AUDIO"):
        if f"android.permission.{name}: granted=true" not in shell("dumpsys", "package", PACKAGE):
            raise RuntimeError("Start with both permissions granted")

    target = "android.permission." + permission
    shell("am", "force-stop", PACKAGE)
    try:
        shell("pm", "revoke", PACKAGE, target)
        shell("pm", "clear-permission-flags", PACKAGE, target, "user-set", "user-fixed")
        shell("am", "start", "-W", "-n", PACKAGE + "/id.surya.smartteleprompter.MainActivity")
        tap(wait_for("com.google.android.permissioncontroller", **{
            "resource-id": "com.android.permissioncontroller:id/permission_deny_button"
        }))
        button = wait_for(PACKAGE, text="Buka setelan", enabled="true")
        for grant in (False, True):
            tap(button)
            wait_for("com.android.settings", text="Uji Rekaman")
            if grant:
                shell("pm", "grant", PACKAGE, target)
            shell("input", "keyevent", "BACK")
            label = "Mulai merekam" if grant else "Buka setelan"
            button = wait_for(PACKAGE, text=label, enabled="true")
            print(permission, label)
    finally:
        shell("pm", "grant", PACKAGE, target)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("permission", choices=["CAMERA", "RECORD_AUDIO"])
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    exercise(args.adb, args.serial, args.permission)
