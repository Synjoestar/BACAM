"""Exercise storage guards, rotation or isolated speech on the disposable Control AVD with host audio disabled."""
import argparse
import base64
import hashlib
import wave
from contextlib import contextmanager
from pathlib import Path
import re
import subprocess
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET

from publication_smoke import PACKAGE as CONTROL
from timeline import report as report_timeline


def first_ack(logs, tap_ms):
    """Bound time to first accepted packet using device epoch timestamps."""
    before, after = tap_ms
    for line in logs.splitlines():
        if "SpeechProbe: startupMs=" in line:
            ack = round(float(line.split()[0]) * 1000)
            if ack >= before:
                return max(0, ack - after), ack - before
    return None


def stop_metrics(logs, tap_ms):
    """Bracket the current Finalize event and distinguish codec timeouts from source idle."""
    before, after = tap_ms
    timeouts = []
    for line in logs.splitlines():
        if not line.strip() or line.startswith("---------"):
            continue
        when = round(float(line.split()[0]) * 1000)
        if when < before:
            continue
        if "Recorder: Sending VideoRecordEvent Finalize" in line:
            return max(0, when - after), when - before, timeouts
        match = re.search(r"(AudioEncoder|VideoEncoder): .*expected timestamp before timeout", line)
        if match:
            timeouts.append(match[1])
    return None


def exercise(adb, serial, rotate=False, speech=False, live=False, tempo=False, compare=False, drag=False, activity=False):
    live = live or tempo or compare or drag or activity
    PACKAGE = CONTROL + (".live" if live else ".speech" if speech else "")
    device = [adb, "-s", serial]

    def shell(command):
        return subprocess.check_output(device + ["shell", "-T", command], timeout=35).decode().strip()

    def private(command):
        return shell(f"run-as {PACKAGE} sh -c '{command}'")

    def takes():
        return set(private("if test -d no_backup/takes; then ls no_backup/takes; fi").splitlines())

    def free():
        return int(shell("df -k /data").splitlines()[-1].split()[3])

    @contextmanager
    def pressure():
        reserve = f"/data/local/tmp/{uuid.uuid4()}.reserve"
        amount = free() - 80 * 1024
        if not 512 * 1024 <= amount <= 6 * 1024 * 1024:
            raise RuntimeError("Unexpected available space")
        print("Reserving", reserve)
        try:
            shell(f"fallocate -l {amount * 1024} {reserve}")
            remaining = free()
            print("Available KiB", remaining)
            if not 64 * 1024 <= remaining < 96 * 1024:
                raise RuntimeError("Outside test window")
            yield
        finally:
            shell(f"rm -f {reserve}")
            print("Restored KiB", free())

    def wait(label, rotation=None, button=False):
        for _ in range(20 if label == "Mulai merekam" else 8):
            xml = shell("x=/data/local/tmp/r1capture.xml; : > $x && "
                        "uiautomator dump $x >/dev/null && cat $x")
            if "</hierarchy>" not in xml:
                continue
            root = ET.fromstring(xml)
            if rotation is not None and root.get("rotation") != str(rotation):
                continue
            nodes = [n for n in root.iter("node") if n.get("package") == PACKAGE]
            status = " ".join(n.get("text", "") for n in nodes if n.get("class") in ("android.widget.TextView", "android.widget.Button"))
            if label == "Selesai" and not any(n.get("text") == "Merekam" for n in nodes):
                continue
            for n in nodes:
                if button and n.get("class") != "android.widget.Button":
                    continue
                if n.get("text") == label and n.get("enabled") == "true":
                    print(label, status)
                    return n.get("bounds"), status
        raise AssertionError(f"Missing enabled {label}")

    def tap(bounds, timed=False):
        x, y, right, bottom = map(int, re.findall(r"\d+", bounds))
        command = f"input tap {(x + right)//2} {(y + bottom)//2}"
        if timed:
            stamps = shell(f"date +%s.%3N && {command} && date +%s.%3N")
            return tuple(round(float(t) * 1000) for t in stamps.split())
        shell(command)

    def verify(before, stopped=None):
        added = takes() - before
        if len(added) != 1:
            raise AssertionError(added)
        take = added.pop()
        if str(uuid.UUID(take)) != take:
            raise AssertionError(take)
        source = f"no_backup/takes/{take}/source.mp4"
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "take.mp4"
            with path.open("wb") as out:
                subprocess.run(device + ["exec-out", "run-as", PACKAGE, "cat", source],
                               stdout=out, check=True, timeout=60)
            print(take, path.stat().st_size, "bytes")
            if stopped is not None:
                logs = shell(f"logcat -d -v epoch --pid={pid} -s Recorder:D AudioEncoder:W VideoEncoder:W")
                print("Stop tap to Finalize (min/max ms, encoder timeouts)", stop_metrics(logs, stopped))
                report_timeline([path], details=True)
            decoded = subprocess.run(["ffmpeg", "-v", "error", "-xerror", "-i", str(path),
                            "-map", "0:v:0", "-map", "0:a:0", "-fps_mode", "passthrough",
                            "-enc_time_base:v", "demux", "-f", "null", "-"],
                            check=True, stderr=subprocess.PIPE, text=True)
            if decoded.stderr:
                raise AssertionError(decoded.stderr)

    if not re.fullmatch(r"emulator-\d+", serial) or shell("getprop ro.boot.qemu.avd_name") != "Control":
        raise RuntimeError("Use disposable Control")
    if shell("getprop ro.build.version.sdk") != "34" or shell("getprop sys.boot_completed") != "1":
        raise RuntimeError("Wait for API 34")
    if tempo or compare or drag or activity:
        shell(f"am force-stop {PACKAGE}")
    elif speech or live:
        from stage_model import BUILD, FILES

        if PACKAGE == CONTROL or not shell(f"pm path {PACKAGE} || true").startswith("package:"):
            raise RuntimeError(f"Install the isolated test package {PACKAGE} first")

        fixture = BUILD / "0.wav"
        if speech and hashlib.sha256(fixture.read_bytes()).hexdigest() != (
                "6bc58a4efdf20daac252b6b1502632601a71efe0308f6757dc1eda34891a7e4f"):
            raise ValueError("Expected English Zipformer test_wavs/0.wav")
        shell(f"am force-stop {PACKAGE}")
        private("mkdir -p files")

        def send(name, data):
            # Windows adb can truncate raw stdin at Ctrl-Z. Check the decoded file too.
            subprocess.run(device + ["shell", "-T", f"run-as {PACKAGE} sh -c 'base64 -d > files/{name}'"],
                           input=base64.b64encode(data), timeout=90, check=True)
            if private(f"sha256sum files/{name}").split()[0] != hashlib.sha256(data).hexdigest():
                raise ValueError(f"Transfer failed for {name}")

        for name in sorted(FILES):
            send(name, (BUILD / "zipformer-en" / name).read_bytes())
        if speech:
            with wave.open(str(fixture)) as source:
                send("fixture.pcm", source.readframes(source.getnframes()))
    shell(f"am start -W -n {PACKAGE}/id.surya.smartteleprompter.MainActivity")
    start, initial = wait("Mulai merekam")
    def switch_mode(current, selected, timed=False):
        tap(wait(current)[0])
        stamps = tap(wait(selected)[0], timed)
        # Wait until the picker has dismissed before injecting another touch.
        wait(selected, button=True)
        return stamps

    if activity:
        for current in ("Tempo otomatis", "Naskah Inggris"):
            if current in initial:
                switch_mode(current, "Ikuti suara")
                break
        # Cold launch in activity mode so a cached process from Script cannot mask preload.
        shell(f"am force-stop {PACKAGE}")
        shell(f"am start -W -n {PACKAGE}/id.surya.smartteleprompter.MainActivity")
        start, _ = wait("Mulai merekam")
        wait("Ikuti suara", button=True)
        pid = shell(f"pidof {PACKAGE}")
        before = takes()
        try:
            tap(start)
            wait("Selesai")
            time.sleep(3)
            _, status = wait("Jeda teks")
            if "Menunggu suara" not in status or "Baris 1 dari" not in status:
                raise AssertionError("Silent input moved the reader")
            switch_mode("Ikuti suara", "Tempo otomatis")
            wait("Akhir naskah")
            if shell(f"pidof {PACKAGE}:speech || true"):
                raise AssertionError("Paced modes started the recognition worker")
            selected = switch_mode("Tempo otomatis", "Naskah Inggris", timed=True)
            wait("Jeda teks")
            for _ in range(15):
                logs = shell(f"logcat -d -v epoch --pid={pid} -s SpeechProbe:I")
                delay = first_ack(logs, selected)
                if delay is not None:
                    print("Mode tap to first accepted packet (ms, min/max)", delay)
                    for line in logs.splitlines():
                        if "workerReadyMs=" in line:
                            print(line)
                    break
                if "SpeechProbe: unavailable" in logs:
                    break
                time.sleep(1)
            switch_mode("Naskah Inggris", "Ikuti suara")
            stopped = tap(wait("Selesai")[0], timed=True)
            wait("Mulai merekam")
            print(shell(f"logcat -d --pid={pid} -s PcmStats:I | tail -1"))
            verify(before, stopped)
            if delay is None:
                logs = shell(f"logcat -d -v epoch --pid={pid} -s SpeechProbe:I")
                late = first_ack(logs, selected)
                if late is not None:
                    raise AssertionError(f"First Script packet arrived after polling ended (min/max ms) {late}")
                raise AssertionError("No accepted Script packet observed through verification")
        finally:
            shell("input keyevent HOME")
        return
    if live:
        for current in ("Tempo otomatis", "Ikuti suara"):
            if current in initial:
                switch_mode(current, "Naskah Inggris")
                break
        wait("Naskah Inggris")
    pid = shell(f"pidof {PACKAGE}")
    before = takes()
    if drag:
        def check_line(expected=None):
            resume, status = wait("Lanjutkan teks")
            line = re.search(r"Baris (\d+) dari (\d+)", status)
            if not line or "Merekam" not in status:
                raise AssertionError("Expected a paused line during capture")
            current, total = map(int, line.groups())
            if not 1 <= current <= total or (expected is not None and current != expected):
                raise AssertionError((current, total, expected))
            return resume, current

        try:
            for timed in (False, True):
                if timed:
                    switch_mode("Naskah Inggris", "Tempo otomatis")
                tap(start)
                wait("Selesai")
                bounds, _ = wait("Today we study water. Today we study energy. In 2026, we'll present our results.")
                if timed:
                    wait("Akhir naskah")
                tap(bounds)
                wait("Jeda teks")
                left, top, right, bottom = map(int, re.findall(r"\d+", bounds))
                x = (left + right) // 2
                y1, y2 = top + 10, bottom - 10
                if not timed:
                    y1, y2 = y2, y1
                shell(f"input swipe {x} {y1} {x} {y2} 450")
                _, selected = check_line()
                if not timed and selected <= 1:
                    raise AssertionError("Upward drag did not advance")
                step = 1 if timed else -1
                tap(wait("↓" if timed else "↑")[0])
                check_line(selected + step)
                tap(wait("↑" if timed else "↓")[0])
                resume, _ = check_line(selected)
                tap(resume)
                wait("Jeda teks")
                if timed:
                    wait("Akhir naskah")
                tap(wait("Selesai")[0])
                start, _ = wait("Mulai merekam")
                verify(before)
                before = takes()
        finally:
            shell("input keyevent HOME")
        return
    if compare:
        def counters():
            return shell(f"logcat -d -v epoch --pid={pid} -s SpeechProbe:I PcmStats:I").splitlines()

        losses = []
        try:
            for switch in (False, True):
                if compare == "warm":
                    time.sleep(20)
                offset = len(counters())
                started = tap(start, timed=True)
                wait("Selesai")
                mode, _ = wait("Naskah Inggris")
                for _ in range(16):
                    startup = counters()[offset:]
                    delay = first_ack("\n".join(startup), started)
                    if delay is not None:
                        print("Record tap to first accepted packet (ms, min/max)", delay)
                        break
                    time.sleep(1)
                else:
                    raise AssertionError(f"No voice startup: {startup}")
                print("Before switch" if switch else "Voice only", *startup, sep="\n")
                if switch:
                    tap(mode)
                    tap(wait("Tempo otomatis")[0])
                    wait("Tempo otomatis", button=True)
                time.sleep(8)
                stop, status = wait("Selesai")
                if switch and "Akhir naskah" not in status:
                    raise AssertionError("Expected timed reader to finish")
                stopped = tap(stop, timed=True)
                start, _ = wait("Mulai merekam")
                logs = counters()[offset:]
                print(*logs[len(startup):], sep="\n")
                summaries = [line for line in logs if "PcmStats:" in line]
                if len(summaries) != 1 or any("SpeechProbe: unavailable" in line for line in logs):
                    raise AssertionError("Expected one take with a working speech service")
                losses.append(int(re.search(r"overflowBytes=(\d+)", summaries[0])[1]))
                verify(before, stopped)
                before = takes()
            print("Analysis overflow bytes (voice only, voice to tempo)", losses)
            if any(losses):
                raise AssertionError("Analysis queue overflow")
        finally:
            shell("input keyevent HOME")
        return
    if tempo:
        def motion():
            logs = shell(f"logcat -d --pid={pid} -s ReaderMotion:D")
            return [(int(line), int(y)) for line, y in re.findall(r"line=(\d+) y=(\d+)", logs)]

        try:
            switch_mode("Naskah Inggris", "Tempo otomatis")
            tap(start)
            tap(wait("Jeda teks")[0])
            paused = motion()
            time.sleep(2)
            resume, status = wait("Lanjutkan teks")
            if "Teks dijeda" not in status or motion() != paused:
                raise AssertionError("Reader moved while paused")
            tap(resume)
            wait("Akhir naskah")
            stop, _ = wait("Selesai")
            moved = motion()[len(paused):]
            if not any(line > 0 and y > 0 for line, y in moved):
                raise AssertionError(f"No scroll after resume: {moved}")
            print("Resumed motion", moved)
            tap(stop)
            start, _ = wait("Mulai merekam")
            if motion()[-1] != (0, 0):
                raise AssertionError("Reader did not reset")
            verify(before)
            before = takes()
            switch_mode("Tempo otomatis", "Naskah Inggris")
            tap(start)
            wait("Selesai")
            prior = len(motion())
            switch_mode("Naskah Inggris", "Tempo otomatis")
            wait("Akhir naskah")
            stop, _ = wait("Selesai")
            if not any(line > 0 and y > 0 for line, y in motion()[prior:]):
                raise AssertionError("Switching to tempo did not start scrolling")
            tap(stop)
            wait("Mulai merekam")
            verify(before)
        finally:
            shell("input keyevent HOME")
        return
    if speech:
        for _ in range(60):
            logs = shell(f"logcat -d --pid={pid} -s SpeechProbe:I")
            if all(marker in logs for marker in ("fixture passed", "overflow discarded",
                                                "end=false", "end=true", "drained")):
                break
            if "SpeechProbe: unavailable" in logs:
                raise AssertionError(logs)
            time.sleep(1)
        else:
            raise AssertionError("No verified English endpoint and drained replay")
        print(logs)
        shell(f"am force-stop {PACKAGE}")
        shell(f"am start -W -n {PACKAGE}/id.surya.smartteleprompter.MainActivity")
        pid = shell(f"pidof {PACKAGE}")
        start, _ = wait("Mulai merekam")
    if speech or live:
        try:
            tap(start)
            wait("Selesai")
            worker = shell(f"pidof {PACKAGE}:speech")
            if not worker.isdecimal() or worker == pid:
                raise AssertionError("Expected separate speech worker")
            for _ in range(25):
                logs = shell(f"logcat -d --pid={pid} -s SpeechProbe:I")
                if not live or "live accepted" in logs:
                    break
                time.sleep(1)
            else:
                raise AssertionError("No acknowledged camera samples")
            print(logs)
            if "SpeechProbe: unavailable" in logs or "fixture passed" in logs:
                raise AssertionError("Probe already finished before kill")
            shell(f"run-as {PACKAGE} kill -9 {worker}")
            time.sleep(3)
            stop, _ = wait("Selesai")
            tap(stop)
            wait("Mulai merekam")
            if shell(f"pidof {PACKAGE}") != pid or "SpeechProbe: unavailable" not in shell(
                    f"logcat -d --pid={pid} -s SpeechProbe:I"):
                raise AssertionError("Worker death was not isolated")
            verify(before)
            if live:
                before = takes()
                start, _ = wait("Mulai merekam")
                tap(start)
                wait("Selesai")
                for _ in range(25):
                    logs = shell(f"logcat -d --pid={pid} -s SpeechProbe:I")
                    if logs.count("startupMs=") >= 2:
                        break
                    time.sleep(1)
                else:
                    raise AssertionError("No recovery on second take")
                time.sleep(15)
                stop, _ = wait("Selesai")
                tap(stop)
                wait("Mulai merekam")
                verify(before)
                logs = shell(f"logcat -d --pid={pid} -s SpeechProbe:I PcmStats:I")
                print(logs)
                startup = re.findall(r"startupMs=(\d+) buffers=\d+ copiedBytes=\d+ overflowBytes=(\d+)", logs)
                if len(startup) != 2 or any(int(lost) for _, lost in startup):
                    raise AssertionError(f"Expected two starts without queue overflow, got {startup}")
                second = logs.rsplit("startupMs=", 1)[-1]
                if "SpeechProbe: unavailable" in second or "live accepted=100 " not in second:
                    raise AssertionError("Expected at least 100 current replies from the second worker")
                if "live end fresh=" not in second or "drained" not in second:
                    raise AssertionError("Missing live end-of-input acknowledgment")
                summaries = re.findall(r"PcmStats: buffers=.*?overflowBytes=([0-9]+)", logs)
                if len(summaries) != 2 or int(summaries[-1]):
                    raise AssertionError(f"Expected uninterrupted second take without overflow, got {summaries}")
        finally:
            shell("input keyevent HOME")
        return
    if rotate:
        auto = shell("settings get system accelerometer_rotation")
        angle = shell("settings get system user_rotation")
        if auto not in ("0", "1") or angle not in ("0", "1", "2", "3"):
            raise RuntimeError("Unexpected Control rotation settings")
        try:
            shell("settings put system accelerometer_rotation 0")
            shell("settings put system user_rotation 1")
            start, _ = wait("Mulai merekam", 1)
            tap(start)
            wait("Selesai", 1)
            time.sleep(3)
            shell("settings put system user_rotation 0")
            start, rotated = wait("Mulai merekam", 0)
            verify(before)
            before = takes()
            tap(start)
            stop, _ = wait("Selesai", 0)
            time.sleep(3)
            tap(stop)
            _, normal = wait("Mulai merekam", 0)
            verify(before)
            if not pid or shell(f"pidof {PACKAGE}") != pid:
                raise AssertionError("Recorder restarted")
            if any("File tetap di aplikasi." not in msg for msg in (rotated, normal)):
                raise AssertionError("Missing review result after capture")
        finally:
            shell("input keyevent HOME")
            shell(f"settings put system user_rotation {angle}")
            shell(f"settings put system accelerometer_rotation {auto}")
        return

    with pressure():
        tap(start)
        start, message = wait("Mulai merekam")
        if "Ruang penyimpanan kurang" not in message or takes() != before:
            raise AssertionError("Start was not cleanly rejected")
    try:
        tap(start)
        wait("Selesai")
        time.sleep(3)
        with pressure():
            start, stopped = wait("Mulai merekam")
        verify(before)
        before = takes()
        tap(start)
        stop, _ = wait("Selesai")
        time.sleep(3)
        tap(stop)
        _, normal = wait("Mulai merekam")
        verify(before)
        if not pid or shell(f"pidof {PACKAGE}") != pid:
            raise AssertionError("Recorder restarted")
        if "Ruang menipis" not in stopped or "Ruang menipis" in normal:
            raise AssertionError("Incorrect storage warning")
    except BaseException:
        shell("input keyevent HOME")
        raise


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--adb", default="adb")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--live", action="store_true")
    mode.add_argument("--activity", action="store_true")
    mode.add_argument("--tempo", action="store_true")
    mode.add_argument("--drag", action="store_true")
    mode.add_argument("--compare", choices=("warm", "immediate"))
    mode.add_argument("--speech", action="store_true")
    mode.add_argument("--rotate", action="store_true")
    args = parser.parse_args()
    exercise(args.adb, args.serial, args.rotate, args.speech, args.live, args.tempo, args.compare, args.drag, args.activity)
