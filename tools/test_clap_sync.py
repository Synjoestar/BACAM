import io
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

try:
    import av
    import numpy as np
except ImportError:
    np = None

import clap_sync


@unittest.skipIf(np is None, "Requires the optional PyAV and NumPy host tools")
class ClapSyncTest(unittest.TestCase):
    def setUp(self):
        # Unequal track starts, irregular picture timing, and a 2 ms late audio block.
        self.video = list(range(0, 4100, 40))
        self.video[50] = 2012
        self.audio = [(t + (2 if t >= 2500 else 0), np.zeros(20)) for t in range(160, 4000, 20)]
        for index, sample in [(40, 5), (94, 0), (149, 1)]:
            self.audio[index][1][sample] = 0.8
        self.frames = [25, 50, 75]

    def measure(self):
        return clap_sync.measure(self.video, self.audio, 1000, self.frames)

    def test_uses_each_frame_pts_and_preserves_audio_start_and_signed_drift(self):
        result = self.measure()
        self.assertEqual(result.offsets, [-35, 28, 143])
        self.assertEqual(result.drift, 178)
        self.assertEqual(result.max_abs, 143)
        self.assertEqual(result.max_steps, (52, 22))
        self.assertEqual(result.contacts, [1000, 2012, 3000])
        self.assertEqual(result.frame_intervals, [40, 52, 40])

    def test_first_rise_precedes_peak_across_audio_blocks(self):
        self.audio[39][1][19] = 0.45
        self.assertEqual(self.measure().offsets[0], -41)

    def test_isolated_sample_before_burst_is_not_the_onset(self):
        samples = np.zeros(48000)
        samples[24000 - 96] = 0.3
        samples[24000:24100] = 0.8
        delta = clap_sync.onset([(0, samples)], 48000, 500)
        self.assertGreaterEqual(delta, 0)
        self.assertLess(delta, 1)

    def test_missing_block_near_contact_even_when_step_is_below_100_ms(self):
        del self.audio[39]
        with self.assertRaisesRegex(ValueError, "audio discontinuity"):
            self.measure()

    def test_missing_ambiguous_or_noisy_marker_is_inconclusive(self):
        self.audio[40][1][:] = 0
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.measure()
        self.audio[40][1][5] = 0.8
        self.audio[50][1][0] = 0.5
        with self.assertRaisesRegex(ValueError, "Competing"):
            self.measure()
        for _, block in self.audio:
            block[:] = 0.8
        with self.assertRaisesRegex(ValueError, "noisy"):
            self.measure()

    def test_invalid_contact_selection_or_broken_timeline_is_inconclusive(self):
        for self.frames in ([25, 50], [25, 50, 200], [-1, 50, 75], [25, 25, 75],
                            [25, 26, 75], [50, 25, 75], [1, 50, 75]):
            with self.subTest(frames=self.frames), self.assertRaises(ValueError):
                self.measure()
        self.frames = [25, 50, 75]
        self.video[1] = self.video[0]
        with self.assertRaises(ValueError):
            self.measure()
        self.video[1] = 40
        del self.audio[3:10]
        with self.assertRaises(ValueError):
            self.measure()

    def synthetic_take(self, pcm, video, delay, frames):
        if not shutil.which("ffmpeg"):
            self.skipTest("Requires FFmpeg for synthetic MP4")
        flashes = "+".join(f"eq(n,{i})" for i in frames)
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "test.mp4"
            subprocess.run([
                "ffmpeg", "-v", "error", "-f", "s16le", "-ar", "48000", "-ac", "2",
                "-i", "pipe:0", "-itsoffset", str(delay), "-f", "lavfi", "-i",
                f"color=black:{video},drawbox=color=white:t=fill:enable='{flashes}'",
                "-c:v", "libx264", "-c:a", "aac", str(path)
            ], input=pcm.tobytes(), check=True)
            data = path.read_bytes()
        with av.open(io.BytesIO(data)) as movie:
            contacts = [i for i, frame in enumerate(movie.decode(video=0))
                        if frame.to_ndarray(format="gray").mean() > 200]
        self.assertEqual(contacts, frames)
        return clap_sync.inspect(io.BytesIO(data), contacts)

    def test_h264_aac_with_delayed_video_and_opposite_channel_polarities(self):
        pcm = np.zeros((48000 * 5, 2), dtype="<i2")
        for ms in (1140, 2200, 3330):
            pcm[ms * 48:ms * 48 + 48] = [20000, -20000]
        result = self.synthetic_take(pcm, "s=64x64:r=25:d=4", 0.2, self.frames)
        np.testing.assert_allclose(result.offsets, [-60, 0, 130], atol=1)
        self.assertAlmostEqual(result.drift, 190, delta=1)

    def test_thirty_seconds_with_background_noise_and_decaying_bursts(self):
        rng = np.random.default_rng(23)
        pcm = rng.normal(0, 35, (30 * 48000, 2))
        for ms in (2040, 14920, 28020):
            burst = rng.normal(0, 5400, (4800, 2)) * np.exp(-np.arange(4800)[:, None] / 480)
            pcm[ms * 48:ms * 48 + len(burst)] += burst
        result = self.synthetic_take(pcm.astype("<i2"), "s=160x90:r=30:d=30", 0, [60, 450, 840])
        np.testing.assert_allclose(result.offsets, [40, -80, 20], atol=1)
        self.assertAlmostEqual(result.drift, -20, delta=1)
