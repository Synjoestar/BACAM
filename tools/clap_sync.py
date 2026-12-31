"""Estimate audio onset minus first visible contact for three isolated claps."""
import argparse
from dataclasses import dataclass
from pathlib import Path


WINDOW_MS = 400


@dataclass
class Measurement:
    offsets: list[float]
    max_steps: tuple[float, float]
    contacts: list[float]
    frame_intervals: list[float]

    @property
    def drift(self):
        return self.offsets[-1] - self.offsets[0]

    @property
    def max_abs(self):
        return max(map(abs, self.offsets))


def max_step(times, kind):
    if len(times) < 2:
        raise ValueError(f"Insufficient {kind} frames")
    steps = [round(b - a, 6) for a, b in zip(times, times[1:])]
    if min(steps) <= 0 or max(steps) > 100:
        raise ValueError(f"Invalid {kind} PTS steps ({min(steps):g} to {max(steps):g} ms)")
    return max(steps)


def onset(audio, rate, contact):
    import numpy as np

    # Keep each decoded block on its original timeline, including AAC priming edits.
    blocks = [(pts, samples) for pts, samples in audio
              if pts <= contact + WINDOW_MS and pts + len(samples) * 1000 / rate > contact - WINDOW_MS]
    for (start, samples), (following, _) in zip(blocks, blocks[1:]):
        if abs(following - start - len(samples) * 1000 / rate) > 1:
            raise ValueError("Decoded audio discontinuity in clap window")
    times = np.concatenate([pts - contact + np.arange(len(samples)) * 1000 / rate
                            for pts, samples in blocks])
    inside = np.abs(times) <= WINDOW_MS
    times = times[inside]
    levels = np.concatenate([samples for _, samples in blocks])[inside]
    # A trailing millisecond of RMS suppresses isolated samples before an AAC burst.
    width = max(1, round(rate / 1000))
    rms = np.sqrt(np.convolve(levels ** 2, np.ones(width) / width)[:len(levels)])
    peak = rms.argmax()
    height = rms[peak]
    if not np.isfinite(height) or height < 0.01 or height <= 10 * np.percentile(rms, 90):
        raise ValueError("Missing or noisy clap")
    distance = times - times[peak]
    if np.any(rms[np.abs(distance) > 60] >= height * 0.5):
        raise ValueError("Competing transients")
    # Estimate the leading edge, not the time of the loudest sample.
    return float(times[(distance >= -30) & (rms >= height * 0.5)][0])


def measure(video, audio, rate, frames):
    """Use zero-based display indices and decoded PTS in milliseconds."""
    steps = max_step(video, "video"), max_step([pts for pts, _ in audio], "audio")
    if len(frames) != 3 or any(i <= 0 or i >= len(video) for i in frames):
        raise ValueError("Expected three valid contact frames")
    contacts = [video[i] for i in frames]
    if any(b - a <= 2 * WINDOW_MS for a, b in zip(contacts, contacts[1:])):
        raise ValueError("Clap windows must be separate and in order")
    end = audio[-1][0] + len(audio[-1][1]) * 1000 / rate
    if contacts[0] - WINDOW_MS < audio[0][0] or contacts[-1] + WINDOW_MS > end:
        raise ValueError("Incomplete audio window")
    offsets = [onset(audio, rate, contact) for contact in contacts]
    return Measurement(offsets, steps, contacts, [video[i] - video[i - 1] for i in frames])


def inspect(source, frames):
    import av
    import numpy as np

    video, audio = [], []
    with av.open(source, format="mp4") as movie:
        if len(movie.streams.video) != 1 or len(movie.streams.audio) != 1:
            raise ValueError("Expected one video and one audio track")
        rate = movie.streams.audio[0].rate
        for frame in movie.decode(video=0, audio=0):
            if frame.is_corrupt or frame.pts is None:
                raise ValueError("Corrupt or untimed frame")
            pts = float(frame.pts * frame.time_base * 1000)
            if isinstance(frame, av.VideoFrame):
                video.append(pts)
            else:
                if frame.format.name != "fltp" or frame.sample_rate != rate:
                    raise ValueError("Expected constant-rate planar float AAC output")
                # Opposite channel polarities can cancel in a mono mix.
                audio.append((pts, np.abs(frame.to_ndarray()).max(axis=0)))
    return measure(video, audio, rate, frames)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", type=Path, help="one authorized local BACAM MP4")
    parser.add_argument("--frames", type=int, nargs=3, required=True,
                        help="zero-based first contact frames in display order")
    args = parser.parse_args()
    try:
        with args.file.open("rb") as source:
            result = inspect(source, args.frames)
    except ImportError:
        parser.error("Install PyAV and NumPy on the test host")
    except OSError:
        parser.error("Could not read or decode the local file")
    except ValueError as exc:
        parser.error(f"Inconclusive measurement: {exc}")
    print("Max decoded PTS step (video, audio) ms:", *(f"{s:.3f}" for s in result.max_steps))
    print("frame  contact_ms  previous_step_ms  onset_ms  estimated_offset_ms")
    for i, t, step, delta in zip(args.frames, result.contacts, result.frame_intervals, result.offsets):
        print(f"{i:5d}  {t:10.2f}  {step:16.2f}  {t + delta:8.2f}  {delta:+19.2f}")
    print(f"Max absolute ms: {result.max_abs:.2f}  End minus start ms: {result.drift:+.2f}")
    print("Confirm the contact frames, waveform onsets and speech manually.")
