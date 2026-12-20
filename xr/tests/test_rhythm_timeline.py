import unittest

from rhythm_timeline import coast_kicks, take, timeline


def playback(stamp, pos):
    return f'{stamp} I LXRoom: player id=local__lx_xr_coast playing=true at={pos} length=100'


class TimelineTest(unittest.TestCase):
    def setUp(self):
        self.lines = [
            playback('12-31 23:59:59.000', 38),
            '12-31 23:59:59.200 I LXRoom: stage TRAIN music=true energy=0 mode=NORMAL',
            playback('12-31 23:59:59.800', 38),
            playback('01-01 00:00:00.000', 39),
            '01-01 00:00:00.000 I LXRoom: rhythm kick TRAIN mode=NORMAL peak=0.5',
            '01-01 00:00:00.500 I LXRoom: rhythm kick TRAIN mode=NORMAL peak=0.5',
            playback('01-01 00:00:01.000', 40),
            '01-01 00:00:01.000 I LXRoom: rhythm kick TRAIN mode=NORMAL peak=0.5',
        ]

    def test_dry_kick_schedule(self):
        self.assertEqual(coast_kicks(38.457697, 46.457697), [.617292, 2.492303])
        self.assertEqual(coast_kicks(42, 48), [])
        self.assertEqual(len(coast_kicks(9, 12)), 3)
        self.assertEqual(coast_kicks(0, 6) + coast_kicks(90, 100), [])

    def test_midnight_repeated_position_and_half_open_cut(self):
        row = take(self.lines, 'train', 'normal', 39, 40)
        self.assertEqual(row['anchor_count'], 3)
        self.assertEqual(row['max_anchor_residual_ms'], 0)
        self.assertEqual(row['kicks_s'], [0, .5])
        self.assertEqual(row['log_lines'], [5, 6])

    def test_reject_wrong_take_or_jump(self):
        with self.assertRaisesRegex(ValueError, 'mode'):
            take(self.lines, 'train', 'off', 39, 40)
        with self.assertRaisesRegex(ValueError, 'coverage'):
            take(self.lines, 'train', 'normal', 39, 41)
        self.lines[3] = playback('01-01 00:00:00.000', 39.3)
        with self.assertRaisesRegex(ValueError, 'Unstable'):
            take(self.lines, 'train', 'normal', 39, 40)

    def test_no_fabricated_events(self):
        lines = [line.replace('NORMAL', 'OFF') for line in self.lines if 'kick' not in line]
        self.assertEqual(take(lines, 'train', 'off', 39, 40)['kicks_s'], [])
        with self.assertRaisesRegex(ValueError, 'coverage'):
            take([line for line in lines if 'stage' not in line], 'train', 'off', 39, 40)

    def test_reject_inconsistent_report(self):
        with self.assertRaisesRegex(ValueError, 'interval'):
            timeline(None, dict(track='coast', selected_track_s=[39, 40], seconds_per_scene=8))


if __name__ == '__main__':
    unittest.main()
