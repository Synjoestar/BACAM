"""Run the staged English clip in real time on disposable Control."""
import argparse
import re
import subprocess
import time

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("serial")
mode = parser.add_mutually_exclusive_group()
mode.add_argument("--warm", action="store_true")
mode.add_argument("--lead", action="store_true", help="warm up then feed 500 ms of silence")
mode.add_argument("--drain", action="store_true", help="stop before binding with a stalled source")
args = parser.parse_args()
adb = [".sdk/platform-tools/adb.exe", "-s", args.serial, "shell"]
package = "id.surya.smartteleprompter.debug.speech"


def shell(command):
    return subprocess.check_output(adb + [command], timeout=20, text=True).strip()


if not args.serial.startswith("emulator-") or shell("getprop ro.boot.qemu.avd_name") != "Control":
    raise ValueError("Use disposable Control")
if shell(f"run-as {package} sha256sum files/fixture.pcm").split()[0] != (
        "2aa0a48c7e229970380a3b20853b34373fbd3067f1135a12fbbfadeddb003b9e"):
    raise ValueError("Stage the public fixture with --speech first")
marker = "lead-probe" if args.lead else "warm-probe" if args.warm else "cold-probe"
if args.drain:
    marker = "drain-probe"
if {"cold-probe", "warm-probe", "lead-probe", "drain-probe", "id-probe"}.intersection(shell(f"run-as {package} ls files").splitlines()):
    raise RuntimeError("Another fixture is active or an interrupted run left a probe directory")
shell(f"am force-stop {package}")
shell(f"run-as {package} mkdir files/{marker}")
try:
    shell(f"am start -W -n {package}/id.surya.smartteleprompter.MainActivity")
    pid = int(shell(f"pidof {package}"))
    for _ in range(10 if args.drain else 40):
        logs = shell(f"logcat -d --pid={pid} -s SpeechProbe:I")
        if args.drain and "drainWaitMs=" in logs:
            break
        if not args.drain and any(key in logs for key in ("drained", "unavailable", "overflow discarded")):
            break
        time.sleep(0.5)
    print(logs)
    if args.drain:
        waits = re.findall(r"drainWaitMs=(\d+)", logs)
        if "consumer started" not in logs or len(waits) != 1 or not 2900 <= int(waits[0]) <= 4500:
            raise AssertionError("Expected one bounded drain after binding")
    elif not all(key in logs for key in ("workerReadyMs=", "firstRoundTripMs=", "openingWords=3", "drained")):
        raise AssertionError("Missing startup timing, initial three words or drain")
finally:
    shell(f"run-as {package} rmdir files/{marker}")
    shell(f"am force-stop {package}")
