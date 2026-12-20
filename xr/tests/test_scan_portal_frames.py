from fractions import Fraction
from io import BytesIO
import unittest

import numpy as np

from scan_portal_frames import flash_candidates, frame_metrics, read_timestamps


class ScanPortalFramesTest(unittest.TestCase):
    def setUp(self):
        self.scene = np.zeros((20, 20, 3), dtype=np.uint8)
        self.scene[:, 10:] = 200

    def analyze(self, pixels, times=None):
        frames = [frame_metrics(frame, pixels[i - 1] if i else None)
                  for i, frame in enumerate(pixels)]
        if times is None:
            times = [Fraction(i, 30) for i in range(len(pixels))]
        return flash_candidates(frames, times)

    def solid(self, rgb):
        return np.full_like(self.scene, rgb)

    def test_single_bright_frame_uses_pts_and_accepts_a_scene_change(self):
        cream = self.solid([255, 245, 220])
        other_scene = np.flip(self.scene, axis=1)
        times = [Fraction(2), Fraction(7, 2), Fraction(353, 100)]
        [candidate] = self.analyze([self.scene, cream, other_scene], times)
        self.assertEqual(candidate['kind'], 'bright_solid_flash')
        self.assertEqual(candidate['first_frame'], 1)
        self.assertEqual(candidate['last_frame'], 1)
        self.assertEqual(candidate['start_seconds'], 3.5)
        self.assertEqual(candidate['duration_seconds'], 0.03)

    def test_same_mean_as_neighbors_still_flags_solid_color(self):
        solid = self.solid(100)
        [candidate] = self.analyze([self.scene, solid, self.solid(102), self.scene])
        self.assertEqual(candidate['kind'], 'solid_color_flash')
        self.assertEqual(candidate['first_frame'], 1)
        self.assertEqual(candidate['last_frame'], 2)

    def test_small_overlay_still_allows_uniformity(self):
        solid = self.solid(245)
        solid[0, :4] = 0
        self.assertAlmostEqual(frame_metrics(solid)['uniform_fraction'], 0.99)
        self.assertEqual(len(self.analyze([self.scene, solid, self.scene])), 1)

    def test_no_candidates_for_textured_bright_frame(self):
        bright_texture = self.solid(255)
        bright_texture[:, 10:] = 218
        self.assertEqual(self.analyze([self.scene, bright_texture, self.scene]), [])

    def test_no_candidates_for_weak_boundary_long_run_or_clip_edges(self):
        solid = self.solid(100)
        self.assertEqual(self.analyze([self.scene, solid, self.solid(105)]), [])
        self.assertEqual(self.analyze([self.scene] + [solid] * 10 + [self.scene]), [])
        self.assertEqual(self.analyze([solid, self.scene, solid]), [])

    def test_read_timestamps_checks_indices_and_count(self):
        header = b'[Parsed_showinfo_2 @ 0] config in time_base: 1/90000, frame_rate: 30/1\n'
        first = b'[Parsed_showinfo_2 @ 0] n: 0 pts: -3000 pts_time:-0.033\n'
        second = b'[Parsed_showinfo_2 @ 0] n: 1 pts: 0 pts_time:0\n'
        self.assertEqual(read_timestamps(BytesIO(header + first + second), 2),
                         (Fraction(1, 90000), [-3000, 0]))
        with self.assertRaises(ValueError):
            read_timestamps(BytesIO(header + second), 1)
        with self.assertRaises(ValueError):
            read_timestamps(BytesIO(header + first), 2)


if __name__ == '__main__':
    unittest.main()
