import unittest

import stage_fleurs


class IndonesianFixtureTest(unittest.TestCase):
    def test_all_twenty_pinned_samples_have_distinct_ids(self):
        if not stage_fleurs.MANIFEST.exists():
            self.skipTest("Stage FLEURS first")
        self.assertEqual(20, len({row["name"] for row in stage_fleurs.samples()}))

    def test_four_word_lines_use_the_actual_last_match_in_utf16(self):
        text = "satu dua tiga empat lima enam tujuh delapan sembilan"
        self.assertEqual((5, 2), stage_fleurs.distance(text, text.index(" lima")))
        self.assertEqual((4, 1), stage_fleurs.distance(text, text.index(" enam")))
        self.assertEqual((0, 0), stage_fleurs.distance("🌊 laut biru", 12))
        self.assertEqual((9, 3), stage_fleurs.distance(text, 0))
        with self.assertRaises(ValueError):
            stage_fleurs.distance(text, len(text) + 1)
