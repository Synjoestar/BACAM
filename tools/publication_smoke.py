"""Test interrupted or deferred MediaStore publication on the disposable Control AVD."""
import argparse
import hashlib
import re
import struct
import subprocess
import tempfile
import time
from pathlib import Path
import uuid
import xml.etree.ElementTree as ET

PACKAGE = "id.surya.smartteleprompter.debug"
COLLECTION = "content://media/external_primary/video/media"


def exercise(adb, serial, ffmpeg, low_space=False):
    device = [adb, "-s", serial]

    def shell(command):
        return subprocess.check_output(
            device + ["shell", "-T", command], timeout=120
        ).decode().strip()

    def private(command):
        return shell(f"run-as {PACKAGE} sh -c '{command}'")

    def launch():
        shell(f"am start -n {PACKAGE}/id.surya.smartteleprompter.MainActivity")

    def wait_until_ready():
        for _ in range(36):
            dump = shell("xml=/data/local/tmp/r1publication.xml; : > $xml && "
                         "uiautomator dump $xml >/dev/null && cat $xml")
            if "</hierarchy>" in dump:
                root = ET.fromstring(dump.split("</hierarchy>")[0] + "</hierarchy>")
                if any(node.get("package") == PACKAGE and node.get("enabled") == "true"
                       and node.get("text") == "Mulai merekam" for node in root.iter("node")):
                    return dump
            time.sleep(1)
        raise AssertionError("Recorder did not become ready")

    if not re.fullmatch(r"emulator-\d+", serial) or shell("getprop ro.boot.qemu.avd_name") != "Control":
        raise RuntimeError("Use the disposable Control emulator")
    if shell("getprop ro.build.version.sdk") != "34" or shell("getprop sys.boot_completed") != "1":
        raise RuntimeError("Wait for API 34 to boot")
    grants = shell(f"dumpsys package {PACKAGE}")
    for permission in ("CAMERA", "RECORD_AUDIO"):
        if f"android.permission.{permission}: granted=true" not in grants:
            raise RuntimeError("Grant both permissions before testing")

    take = str(uuid.uuid4())
    directory = f"no_backup/takes/{take}"
    name = f"Smart-{take}.mp4"
    print("Take", take, flush=True)
    shell(f"am force-stop {PACKAGE}")
    remote = f"/data/local/tmp/{take}.mp4"
    with tempfile.TemporaryDirectory() as tmp:
        video = Path(tmp) / name
        subprocess.run([
            ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=30",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "3",
            "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", str(video)
        ], check=True)
        # Extend the copy window without increasing decoder workload.
        padding = (192 if low_space else 64) * 1024 * 1024
        with video.open("ab") as stream:
            stream.write(struct.pack(">I4s", padding, b"free"))
            stream.truncate(stream.tell() + padding - 8)
        length = video.stat().st_size
        with video.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        subprocess.run(device + ["push", str(video), remote], check=True)
        try:
            shell(f"cat {remote} | run-as {PACKAGE} sh -c 'mkdir -p no_backup/takes && "
                  f"mkdir {directory} && cat > {directory}/source.mp4'")
        finally:
            shell(f"rm {remote}")
    if private(f"sha256sum {directory}/source.mp4").split()[0] != digest:
        raise AssertionError("Fixture transfer failed")
    private(f"cd {directory} && touch captured export")
    if low_space:
        def free_kib():
            return int(shell("df -k /data").splitlines()[-1].split()[3])

        def check_pressure():
            remaining = free_kib()
            print("Available KiB", remaining, flush=True)
            if not 160 * 1024 <= remaining < length // 1024 + 64 * 1024:
                raise AssertionError("Outside the storage test window")

        filler = f"/data/local/tmp/{take}.reserve"
        allocation = free_kib() - 208 * 1024
        if not 512 * 1024 <= allocation <= 6 * 1024 * 1024:
            raise RuntimeError("Unexpected free space on Control")
        print("Temporary reservation", filler, flush=True)
        try:
            shell(f"fallocate -l {allocation * 1024} {filler}")
            check_pressure()
            launch()
            if "video belum masuk galeri" not in wait_until_ready():
                raise AssertionError("Missing deferred export warning")
            check_pressure()
            private(f"cd {directory} && test -f captured && test -f export && "
                    "test ! -e destination && test ! -e published")
            if private(f"sha256sum {directory}/source.mp4").split()[0] != digest:
                raise AssertionError("Private source changed")
            rows = shell(f"content query --uri '{COLLECTION}?includePending=1' "
                         f"--projection _id --where \"_display_name='{name}'\"")
            if rows != "No result found.":
                raise AssertionError(rows)
            shell(f"am force-stop {PACKAGE}")
        finally:
            shell(f"rm -f {filler}")
        print("Restored KiB", free_kib(), flush=True)
        uri = None
    else:
        launch()
        # Stop the app before Android can restart it and finish the export.
        private(f"cd {directory} || exit 1; "
                "for i in $(seq 1 2000); do if test -f destination; then "
                f"sleep 0.04; kill -9 $(pidof {PACKAGE}); exit $?; fi; sleep 0.01; done; exit 1")
        shell(f"am force-stop {PACKAGE}")
        uri = private(f"cat {directory}/destination")

    def check_row(uri, pending):
        if not re.fullmatch(COLLECTION + r"/\d+", uri):
            raise AssertionError(uri)
        rows = shell(f"content query --uri '{COLLECTION}?includePending=1' "
                     f"--projection _id:_display_name:is_pending --where \"_display_name='{name}'\"")
        expected = f"Row: 0 _id={uri.split('/')[-1]}, _display_name={name}, is_pending={pending}"
        if rows != expected:
            raise AssertionError(rows)
        print(rows, flush=True)

    if not low_space:
        check_row(uri, 1)
        size = int(shell(f"stat -c %s /sdcard/Movies/Smart\\ Teleprompter/.pending-*-{name}"))
        print("Interrupted at", size, "of", length, flush=True)
        if not 0 < size < length:
            raise AssertionError("Missed the partial copy window")
        if private(f"sha256sum {directory}/source.mp4").split()[0] != digest:
            raise AssertionError("Private source changed")
    for attempt in range(2):
        if attempt:
            shell(f"am force-stop {PACKAGE}")
        launch()
        wait_until_ready()
        destination = private(f"cat {directory}/destination")
        if uri is not None and destination != uri:
            raise AssertionError("Destination changed")
        uri = destination
        check_row(uri, 0)
        reopened = subprocess.check_output(device + ["exec-out", "content", "read", "--uri", uri], timeout=120)
        if hashlib.sha256(reopened).hexdigest() != digest:
            raise AssertionError("Reopened URI differs from source")
        private(f"test ! -e {directory}/source.mp4 && test -f {directory}/published")
        print("Verified", uri, digest)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--low-space", action="store_true")
    args = parser.parse_args()
    exercise(args.adb, args.serial, args.ffmpeg, args.low_space)
