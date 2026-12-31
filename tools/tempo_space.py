"""Check Space on a paused BACAM sample in Baca saja. Advances the sample briefly."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "id.surya.bacam"
READER = PACKAGE + "/id.surya.smartteleprompter.data.ReaderActivity"
SAMPLE = (
    "Selamat datang di BACAM.\n\nTarik napas, lihat ke arah kamera, lalu mulai bercerita.\n\n"
    "Geser teks untuk mengatur posisi baca. Tekan Putar untuk latihan atau tombol merah untuk merekam.\n\n"
    "Buka Skrip untuk menulis atau mengimpor teks sendiri."
)


def adb(*args):
    return subprocess.check_output([ROOT / ".sdk/platform-tools/adb.exe", "-d", *args], timeout=15)


def guard():
    if READER.encode() not in adb("shell", "dumpsys window | grep mCurrentFocus"):
        raise RuntimeError("Open the personal BACAM reader on the USB phone")


def remaining():
    guard()
    xml = adb("exec-out", "uiautomator", "dump", "/dev/tty")
    tree = ET.fromstring(xml[xml.index(b"<hierarchy"):xml.index(b"</hierarchy>") + 12])
    nodes = [n for n in tree.iter("node") if n.get("package") == PACKAGE]
    labels = {n.get("content-desc", "") for n in nodes}
    focused = any(n.get("text") == SAMPLE and n.get("focused") == "true" for n in nodes)
    if not {"Putar", "Aktifkan kamera"} <= labels or not focused:
        raise RuntimeError("Pause in Baca saja with visible controls and focus the built-in sample")
    duration = next(re.fullmatch(r"Durasi (\d+):(\d+)", s) for s in labels if s.startswith("Durasi "))
    return int(duration[1]) * 60 + int(duration[2])


def check():
    start = remaining()
    if start < 10:
        raise RuntimeError("Leave at least ten seconds of sample text")
    for delay in (0, 2.5):
        time.sleep(delay)
        guard()
        adb("shell", "input keyevent KEYCODE_SPACE")
    time.sleep(0.5)
    paused = remaining()
    if not 1 <= start - paused <= 5:
        raise AssertionError(f"Space did not play and pause the reader ({start} -> {paused} seconds)")
    if remaining() != paused:
        raise AssertionError("Playback did not stay paused")
    print(f"Space advanced {start - paused} seconds and paused with controls visible")


if __name__ == "__main__":
    check()
