"""Exercise a repeated explicit launch on a single USB phone with BACAM idle."""
import re
import time

from tempo_space import PACKAGE, READER, adb, guard


def stack():
    history = adb("shell", f"dumpsys activity activities | grep 'Hist.*{READER}'")
    return re.findall(rb"ActivityRecord\{(\w+)", history)


def check():
    guard()
    before = stack()
    if len(before) != 1 or b"running" in adb("shell", "cmd", "appops", "get", PACKAGE, "RECORD_AUDIO"):
        raise RuntimeError("Start with one idle BACAM reader and no active microphone")
    guard()
    adb("shell", "am", "start", "-W", "-n", READER)
    time.sleep(1)
    guard()
    after = stack()
    if after != before:
        raise AssertionError(f"Reader changed after relaunch ({len(before)} -> {len(after)} entries)")
    print("The same single reader survived an explicit relaunch")


if __name__ == "__main__":
    check()
