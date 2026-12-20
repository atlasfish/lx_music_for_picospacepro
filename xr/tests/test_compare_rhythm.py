import unittest

from compare_rhythm import FPS, plan, usable_ranges


class ComparisonTest(unittest.TestCase):
    def test_shared_song_position(self):
        items = [dict(track_minus_mp4_s=34 + i / 10, usable_track_s=[[34 + i / 10, 46 + i / 10]])
                 for i in range(12)]
        result = plan(items)
        self.assertEqual(result['frames_per_scene'], 8 * FPS)
        self.assertEqual(result['selected_track_s'], [36.55, 44.55])
        for item in items:
            start, end = item['selected_mp4_s']
            self.assertAlmostEqual(start + item['track_minus_mp4_s'], 36.55)
            self.assertAlmostEqual(end - start, 8)

    def test_do_not_bridge_gaps(self):
        audio = dict(track_minus_mp4_s=35, quiet_spans_s=[[4.2, 4.4]],
                     windows=[dict(start_s=i, end_s=i + 1, status=status) for i, status in
                              enumerate(['matched', 'unmatched', 'matched', 'shifted', 'matched', 'matched'])])
        self.assertEqual(usable_ranges(audio, [.1, 5.9], [[5.1, 5.8]]),
                         [[35.1, 36], [37, 38], [39, 39.2], [39.4, 40.1], [40.8, 40.9]])

    def test_short_or_missing_intersection(self):
        first = dict(track_minus_mp4_s=34, usable_track_s=[[34, 36], [37, 44.02]])
        second = dict(track_minus_mp4_s=35, usable_track_s=[[35, 45]])
        self.assertEqual(plan([first, second])['frames_per_scene'], 7 * FPS)
        for runs in ([], [[35, 39]], [[45, 52]]):
            self.assertIsNone(plan([first, dict(usable_track_s=runs)])['selected_track_s'])


if __name__ == '__main__':
    unittest.main()
