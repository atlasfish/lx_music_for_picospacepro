import unittest

import numpy as np

from measure_train_light import centers, measure, steps
from rhythm_timeline import coast_kicks


class TrainLightTest(unittest.TestCase):
    def test_score_only_and_first_scene(self):
        span = [28.757147, 36.757147]
        timeline = dict(track='coast', selected_track_s=span, seconds_per_scene=8,
                        expected_kicks_s=coast_kicks(*span),
                        scenes=[dict(scene='train', output_start_s=0)])
        self.assertEqual(centers(timeline), dict(kicks=[5, 32, 77, 104, 135, 149, 176],
                                                midpoints=[18, 54, 90, 119, 142, 162]))
        timeline['scenes'][0]['scene'] = 'rain'
        with self.assertRaises(ValueError):
            centers(timeline)

    def test_paired_changes_before_median(self):
        traces = np.zeros((4, 27))
        for i, frame in enumerate([4, 13, 22]):
            traces[:, frame] = 255  # excluded
            traces[:, frame+1:frame+5] = [1, 20, 21][i]
            traces[2, frame+1:frame+5] += [10, 10, -10][i]
        result = steps(traces, [4, 13, 22])
        self.assertEqual(result['soft']['minus_off'], [0, 0, 0])
        self.assertEqual(result['normal']['median_minus_off'], 10)
        self.assertEqual(result['normal']['median_delta'], 11)
        for index in [3, 23]:
            with self.assertRaises(ValueError):
                steps(traces, [index])

    def test_bottom_right_water_is_strong(self):
        video = np.zeros((9, 600, 960), np.uint8)
        video[5:, 476:511, 735:815] = 40
        result = measure(video, {'kicks': [4]})
        self.assertEqual(result['reflection']['kicks']['strong']['delta'], [40])
        self.assertEqual(result['reflection']['kicks']['normal']['delta'], [0])
        self.assertEqual(result['sun']['kicks']['strong']['delta'], [0])


if __name__ == '__main__':
    unittest.main()
