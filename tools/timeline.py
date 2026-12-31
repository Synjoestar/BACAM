"""Inspect MP4 packet endpoints in milliseconds. This cannot measure audible sync."""
import argparse
import json
import subprocess
from decimal import Decimal


def track(packets):
    if not packets:
        raise ValueError("Empty track")
    try:
        rows = sorted((Decimal(p["pts_time"]) * 1000, Decimal(p["duration_time"]) * 1000)
                      for p in packets)
    except KeyError as exc:
        raise ValueError("Incomplete packet timing") from exc
    if any(duration <= 0 for _, duration in rows):
        raise ValueError("Invalid packet duration")
    # ffprobe rounds timestamps to microseconds.
    gaps = sum(abs(next_pts - pts - duration) > Decimal("0.002")
               for (pts, duration), (next_pts, _) in zip(rows, rows[1:]))
    return (rows[0][0], max(t + d for t, d in rows), max(d for _, d in rows),
            rows[-1][1], gaps)


def spacing(packets):
    """Count MediaProbe-sized PTS steps, returning max and its start in us."""
    times = sorted(Decimal(p["pts_time"]) * 1_000_000 for p in packets)
    steps = [(b - a, a) for a, b in zip(times, times[1:]) if a >= 0]
    if not steps:
        return 0, None, None
    longest, start = max(steps, key=lambda pair: pair[0])
    return sum(step > 100_000 for step, _ in steps), longest, start


def inspect(path, details=False):
    data = json.loads(subprocess.check_output([
        "ffprobe", "-v", "error", "-show_entries",
        "stream=index,codec_type:packet=stream_index,pts_time,duration_time",
        "-of", "json", path]))
    def read(kind):
        index, = [s["index"] for s in data["streams"] if s["codec_type"] == kind]
        return [p for p in data["packets"] if p["stream_index"] == index]

    audio, video = read("audio"), read("video")
    a, v = track(audio), track(video)
    values = [f"{x:.3f}" for x in (a[0]-v[0], a[1]-v[1], v[2], v[3])]
    values.append(a[4])
    if details:
        for packets in (audio, video):
            count, longest, start = spacing(packets)
            values.append(count)
            values.extend("NA" if t is None else f"{t / 1000:.3f}" for t in (longest, start))
    print(path, *values)


def report(files, details=False):
    header = "file start_delta_ms end_delta_ms longest_video_ms last_video_ms audio_discontinuities"
    if details:
        for kind in ("audio", "video"):
            header += f" {kind}_over_100ms {kind}_max_step_ms {kind}_step_start_ms"
    print(header)
    for filename in files:
        inspect(filename, details)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gaps", action="store_true", help="include per-track PTS steps over 100 ms")
    parser.add_argument("files", nargs="+")
    args = parser.parse_args()
    report(args.files, args.gaps)
