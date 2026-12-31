"""Run paced Indonesian public speech through the isolated Control speech build."""
import argparse
import hashlib
import re
import subprocess
import tempfile
import time
import uuid
from pathlib import Path

from stage_fleurs import COUNT, FOLDER, distance, samples
from stage_indonesian import FILES, stage

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("serial")
parser.add_argument("indices", type=int, nargs="*", help="omit for silence and all 20 clips")
args = parser.parse_args()
if any(i not in range(COUNT) for i in args.indices):
    parser.error(f"indices must be in 0..{COUNT - 1}")
adb = [".sdk/platform-tools/adb.exe", "-s", args.serial, "shell"]
package = "id.surya.smartteleprompter.debug.speech"
private = f"run-as {package}"


def shell(command):
    return subprocess.check_output(adb + [command], timeout=30, text=True).strip()


def put(name, content, digest):
    check = f"{private} sha256sum files/{name}"
    if shell(f"{check} 2>/dev/null || true").startswith(digest):
        return
    remote = "/data/local/tmp/" + uuid.uuid4().hex
    with tempfile.TemporaryDirectory() as scratch:
        local = Path(scratch) / "data"
        local.write_bytes(content)
        subprocess.run(adb[:-1] + ["push", str(local), remote], timeout=120, check=True, capture_output=True)
        try:
            shell(f"cat {remote} | {private} sh -c 'cat > files/{name}'")
        finally:
            shell(f"rm {remote}")
    if not shell(check).startswith(digest):
        raise ValueError(f"Staging failed for {name}")


def replay(index):
    if index is None:
        pcm = bytes(3 * 16000 * 2)
        text = "\n\n".join(clip["text"] for clip in clips)
    else:
        sample = clips[index]
        wav = FOLDER / f"{index}.wav"
        if hashlib.sha256(wav.read_bytes()).hexdigest() != sample["sha"]:
            raise ValueError("Incorrect public sample")
        pcm = subprocess.check_output(["ffmpeg", "-v", "error", "-i", wav, "-ar", "16000",
                                       "-ac", "1", "-f", "s16le", "-"], timeout=10)
        text = sample["text"]
    reference = text.encode("utf8")
    put("id-fixture.pcm", pcm, hashlib.sha256(pcm).hexdigest())
    put("id-reference.txt", reference, hashlib.sha256(reference).hexdigest())
    shell(f"am start -W -n {package}/id.surya.smartteleprompter.MainActivity")
    pid = int(shell(f"pidof {package}"))
    for _ in range(110):
        logs = shell(f"logcat -d --pid={pid} -s SpeechProbe:I")
        if "drained" in logs or "unavailable" in logs:
            break
        time.sleep(0.5)
    print("silence" if index is None else index, logs)
    # PacedSource flushes once after the handshake. A second generation means loss.
    matches = re.search(r"advances=(\d+) live=(\d+) last=(\d+) length=(\d+) fresh=true resets=1\b", logs)
    if not matches or "drained" not in logs or int(matches[4]) * 2 != len(text.encode("utf-16-le")):
        raise AssertionError("Expected fresh drain with correct reference and no overflow")
    advances, live, last = map(int, matches.groups()[:3])
    if index is None:
        if advances or live or last:
            raise AssertionError("Movement during silence")
        return
    live_words, live_rows = distance(text, live)
    words, rows = distance(text, last)
    print(f"remaining liveWords={live_words} liveRows={live_rows} words={words} rows={rows}")
    return advances > 0, live_rows <= 1, rows <= 1


if not args.serial.startswith("emulator-") or shell("getprop ro.boot.qemu.avd_name") != "Control":
    raise ValueError("Use disposable Control")
if shell("settings get global airplane_mode_on") != "1":
    raise ValueError("Expected offline Control")
if any(name.endswith("-probe") for name in shell(f"{private} ls files").splitlines()):
    raise RuntimeError("A probe is already active")
clips = samples()
model = stage()
shell(f"am force-stop {package}")
shell(f"{private} mkdir -p files/id")
for filename, (_, sha) in FILES.items():
    if filename != "LICENSE.txt":
        put("id/" + filename, (model / filename).read_bytes(), sha)
shell(f"{private} mkdir files/id-probe")
try:
    results = []
    failures = []
    indices = args.indices or [None, *range(COUNT)]
    for index in indices:
        try:
            result = replay(index)
            if result is not None:
                results.append(result)
        except AssertionError as error:
            print(index, error)
            failures.append(index)
        finally:
            shell(f"am force-stop {package}")
    total = len(args.indices) or COUNT
    moving, live, final = (sum(row[i] for row in results) for i in range(3))
    print(f"clips={total} moving={moving} liveWithinOneRow={live} finalWithinOneRow={final} "
          f"wordsPerRow=4 failedProbes={failures}")
    if failures or moving < total or (not args.indices and final < 18):
        raise AssertionError("Check freshness, silence, movement and four-word row results")
finally:
    shell(f"am force-stop {package}")
    shell(f"{private} rmdir files/id-probe")
