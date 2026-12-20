import unittest

from recording_check import RATE, analyze, np


class RecordingCheckTest(unittest.TestCase):
    def setUp(self):
        self.rng = np.random.default_rng(753)
        self.track = self.rng.normal(0, .1, 12 * RATE)
        self.clip = self.track[2 * RATE:8 * RATE].copy()

    def test_stronger_repeat_loses_to_consistent_offset(self):
        self.track[9 * RATE:10 * RATE] = self.clip[:RATE]
        self.track[2 * RATE:3 * RATE] += self.rng.normal(0, .01, RATE)
        result = analyze(self.track, self.clip * .4 + .1)
        self.assertEqual(result['issues'], [])
        self.assertEqual(result['track_minus_mp4_s'], 2)
        first = result['windows'][0]
        self.assertLess(first['ncc'], first['peak_ncc'])
        self.assertEqual(first['offset_s'], 2)

    def test_partial_and_full_silence(self):
        self.clip[400:1000] = 0
        self.clip[3 * RATE:4 * RATE] = 0
        result = analyze(self.track, self.clip)
        self.assertEqual(result['quiet_spans_s'], [[.1, .25]])
        self.assertIn('silent@3s', result['issues'])
        self.assertIn('possible_dropout', result['issues'])

    def test_skip(self):
        self.clip[4 * RATE:] = self.track[6 * RATE + 192:8 * RATE + 192]
        result = analyze(self.track, self.clip)
        self.assertEqual(result['track_minus_mp4_s'], 2)
        self.assertEqual(result['windows'][4]['offset_s'], 2.048)
        self.assertEqual(result['issues'], ['shifted@4s', 'shifted@5s'])

    def test_short_fractional_tail_beats_integer_distractor(self):
        n = 659
        segment = self.track[8 * RATE:8 * RATE + n + 1]
        tail = (segment[:-1] + segment[1:]) / 2
        self.track[10 * RATE:10 * RATE + n] = tail + self.rng.normal(0, .044, n)
        result = analyze(self.track, np.r_[self.clip, tail])
        self.assertEqual(result['issues'], [])
        self.assertEqual(result['consensus_windows'], 7)
        last = result['windows'][-1]
        self.assertEqual(last['integer_offset_s'], 4)
        self.assertEqual(last['offset_s'], 2 + .5 / RATE)
        self.assertGreater(last['ncc'], last['integer_peak_ncc'])

    def test_short_real_skip_and_damaged_tail(self):
        n = 659
        tail = self.track[8 * RATE + 145:8 * RATE + 145 + n]
        result = analyze(self.track, np.r_[self.clip, tail])
        self.assertEqual(result['issues'], ['shifted@6s'])
        self.assertEqual(result['windows'][-1]['offset_s'], 2.03625)
        damaged = analyze(self.track, np.r_[self.clip, self.rng.normal(size=n)])
        self.assertEqual(damaged['issues'], ['unmatched@6s'])

    def test_no_consensus(self):
        for signal, issue in [(np.zeros_like(self.clip), 'no_match'),
                              (self.rng.normal(size=len(self.clip)), 'no_match'),
                              (self.clip[:RATE], 'insufficient_consensus')]:
            result = analyze(self.track, signal)
            self.assertIsNone(result['track_minus_mp4_s'])
            self.assertIn(issue, result['issues'])

    def test_identical_repetitions_are_ambiguous(self):
        result = analyze(np.tile(self.clip, 2), self.clip)
        self.assertIsNone(result['track_minus_mp4_s'])
        self.assertIn('ambiguous_offset', result['issues'])


if __name__ == '__main__':
    unittest.main()
