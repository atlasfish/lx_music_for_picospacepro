import unittest

import numpy as np

from check_train_sign import H, W, X, Y, PAD, measure, summarize


YELLOW = [229, 174, 69]


def seat(x):
    frame = np.zeros((H, W, 3), np.uint8)
    for start in (704, 1676):
        for y in (99, 115, 131):
            frame[y-Y:y-Y+4, start-X:start-X+20] = [158, 70, 45]
    frame[20:80, x-X:x-X+30] = YELLOW
    return frame


def padded(frames, dy=0):
    return [np.pad(f, ((PAD+dy, PAD-dy), (0, 0), (0, 0))) for f in frames]


def scan(frames):
    rows, samples, dy = measure(padded(frames))
    return summarize(rows, [i * .041 for i in range(len(rows))], samples, dy)


class TrainSignTest(unittest.TestCase):
    def setUp(self):
        self.frames = [seat(x) for x in (1644, 1600, 1500, 1400)]

    def test_orange_bars_and_inside_edge_are_clear(self):
        self.frames[0][26:29, 1674-X:1677-X] = YELLOW  # compression speck
        result = scan(self.frames)
        self.assertEqual(result['status'], 'clear')
        self.assertEqual(result['right_edge_frames'], 2)
        self.assertEqual(result['change_frames'], 3)
        self.assertEqual(result['left_control_frames'], 0)

    def test_one_frame_at_boundary_with_irregular_pts(self):
        self.frames[1][20:30, 1674-X:1676-X] = YELLOW
        rows, samples, dy = measure(padded(self.frames))
        result = summarize(rows, [0, .054, .082, .129], samples, dy)
        self.assertEqual(result['status'], 'overlap')
        self.assertEqual(result['overflow_s'], [.054])
        self.assertEqual(result['overflow_frames'], 1)
        np.testing.assert_array_equal(samples[1], self.frames[1])

    def test_shift_recovers_full_crop_and_stays_fixed(self):
        for offset in (-26, 0, 21):
            rows, samples, dy = measure(padded(self.frames, offset))
            result = summarize(rows, [0, .04, .08, .12], samples, dy)
            self.assertEqual(result['status'], 'clear')
            self.assertEqual(result['y_offset_px'], offset)
            self.assertEqual(result['crop_xywh'], [X, Y+offset, W, H])
            np.testing.assert_array_equal(samples[0], self.frames[0])
        self.frames[2] = np.roll(self.frames[2], 9, axis=0)
        self.assertEqual(scan(self.frames)['status'], 'inconclusive')

    def test_reject_misaligned_or_missing_first_frame_bars(self):
        frames = self.frames * 4
        first = frames[0].copy()
        first[:, 900:] = np.roll(first[:, 900:], 16, axis=0)
        for image in (first, np.zeros_like(first)):
            result = scan([image] + frames[1:])
            self.assertIsNone(result['y_offset_px'])
            self.assertEqual(result['status'], 'inconclusive')

    def test_dim_edges_still_require_orange_on_both_center_rows(self):
        for frame in self.frames:
            for y in (99, 115, 131):
                frame[[y-Y, y-Y+3], 704-X:724-X] = [80, 42, 33]
                frame[y-Y+1:y-Y+3, 704-X:709-X] = 0  # 15/20 remain
        self.assertEqual(scan(self.frames)['status'], 'clear')
        self.frames[0][100-Y, 709-X] = 0
        self.assertIsNone(scan(self.frames)['y_offset_px'])

    def test_reject_uniform_stripes_wrong_pitch_and_weak_contrast(self):
        for fault in ('absent', 'wide', 'tall', 'spacing', 'gray', 'low contrast'):
            with self.subTest(fault=fault):
                first = seat(1644)
                x, y = 704-X, 99-Y
                if fault == 'absent':
                    first[y:y+4, x:x+20] = 0
                elif fault == 'wide':
                    first[y:y+4, x-10:x+30] = [158, 70, 45]
                elif fault == 'tall':
                    first[y-4:y+8, x:x+20] = [158, 70, 45]
                elif fault == 'spacing':
                    first[y:y+4, x:x+20] = 0
                    first[y+5:y+9, x:x+20] = [158, 70, 45]
                elif fault == 'gray':
                    first[y:y+4, x:x+20] = [150, 150, 150]
                else:
                    first[y-5:y+10, x-8:x+28] = [58, 35, 28]
                    first[y:y+4, x:x+20] = [100, 55, 35]
                result = scan([first] + self.frames[1:])
                self.assertEqual(result['status'], 'inconclusive')
                self.assertIsNone(result['y_offset_px'])

    def test_unusable_footage_cannot_pass(self):
        for frames in ([self.frames[0]] * 4, [np.zeros_like(self.frames[0])] * 4,
                       [np.roll(frame, -12, axis=1) for frame in self.frames],
                       [seat(x) for x in (1100, 1200, 1300, 1400)]):
            self.assertEqual(scan(frames)['status'], 'inconclusive')
        self.frames[0][20:30, 690-X:700-X] = YELLOW
        self.assertEqual(scan(self.frames)['left_control_frames'], 1)
        self.assertEqual(scan(self.frames)['status'], 'inconclusive')
        with self.assertRaises(ValueError):
            scan([])


if __name__ == '__main__':
    unittest.main()
