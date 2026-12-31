import unittest

from timeline import spacing, track


class TimelineTest(unittest.TestCase):
    def test_spacing_counts_only_steps_over_100_ms_even_if_packets_touch(self):
        packets = [
            {"pts_time": "0.300001", "duration_time": "0.5"},
            {"pts_time": "0.1", "duration_time": "0.1"},
            {"pts_time": "0.2", "duration_time": "0.100001"},
        ]
        self.assertEqual(track(packets)[4], 0)
        self.assertEqual(spacing(packets), (1, 100001, 200000))

    def test_last_duration_is_not_a_step_and_negative_lead_in_is_skipped(self):
        packets = [{"pts_time": "-0.15"}, {"pts_time": "0"}, {"pts_time": "0.02"}]
        self.assertEqual(spacing(packets), (0, 20000, 0))
        self.assertEqual(spacing(packets[:1]), (0, None, None))

    def test_presentation_order_and_gap(self):
        packets = [
            {"pts_time": "0.07", "duration_time": "0.01"},
            {"pts_time": "0.03", "duration_time": "0.02"},
        ]
        self.assertEqual(track(packets), (30, 80, 20, 10, 1))

    def test_missing_timing_is_inconclusive(self):
        for packets in ([], [{"pts_time": "0"}], [{"pts_time": "0", "duration_time": "0"}]):
            with self.assertRaises(ValueError):
                track(packets)
