import unittest

from capture_space_smoke import first_ack, stop_metrics


class StopMetricsTest(unittest.TestCase):
    def test_encoder_timeouts_belong_to_current_stop_only(self):
        logs = """--------- beginning of main
90.000 1 2 W AudioEncoder: The data didn't reach the expected timestamp before timeout, stop the codec.
91.000 1 2 D Recorder: Sending VideoRecordEvent Finalize
100.200 1 2 D Recorder: The source didn't become non-streaming before timeout.
100.300 1 2 W VideoEncoder: The data didn't reach the expected timestamp before timeout, stop the codec.
101.100 1 2 D Recorder: Sending VideoRecordEvent Finalize
101.200 1 2 W AudioEncoder: The data didn't reach the expected timestamp before timeout, stop the codec."""
        self.assertEqual(stop_metrics(logs, (100000, 100090)), (1010, 1100, ["VideoEncoder"]))
        self.assertIsNone(stop_metrics(logs, (102000, 102100)))


class FirstAckTest(unittest.TestCase):
    def test_measures_from_tap_and_ignores_earlier_take(self):
        logs = """--------- beginning of main
100.010  1  2 I SpeechProbe: startupMs=10 buffers=1
101.210  1  2 I SpeechProbe: startupMs=49777 buffers=90
102.000  1  2 I SpeechProbe: startupMs=999 buffers=1"""
        self.assertEqual(first_ack(logs, (101000, 101080)), (130, 210))

    def test_ack_during_injection_and_missing_current_ack(self):
        logs = "101.010  1  2 I SpeechProbe: startupMs=55 buffers=1"
        self.assertEqual(first_ack(logs, (101000, 101080)), (0, 10))
        self.assertIsNone(first_ack(logs, (102000, 102080)))
