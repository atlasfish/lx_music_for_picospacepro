"""Exercise the portal log verifier without an emulator."""
import unittest

from portal_check import verify


ROUTE = ('ROOM', 'TRAIN', 'RAIN', 'HYPER', 'TRAIN', 'HYPER', 'RAIN', 'TRAIN')
RELEASE = 'sceneMemory event=exit worlds=0 javaKiB=4096 nativeKiB=8192'


def reveal(source, destination):
    return [
        f'portal opening {destination} from={source}',
        *(
            f'portal step {step} size={width} from={source} to={destination}'
            for step, width in enumerate((0.9, 2.5, 4.8, 7.2), 1)
        ),
        f'stage ready {destination} ms=240',
    ]


def stage_log(route):
    rows = ['stage entered', 'player id=coast playing=true at=0.5']
    for index, (source, destination) in enumerate(zip(route, route[1:]), 1):
        rows.extend(reveal(source, destination))
        rows.append(f'player id=coast playing=true at={index * 2}.5')
    rows.extend((RELEASE, 'stage exited'))
    return rows


class PortalCheckTest(unittest.TestCase):
    def setUp(self):
        self.rows = stage_log(ROUTE)

    def replace_row(self, old, new):
        self.rows[self.rows.index(old)] = new

    def test_all_seven_reveals_with_continuous_playback_and_cleanup(self):
        result = verify(self.rows)
        self.assertEqual(result['issues'], [])
        self.assertEqual(
            [(entry['source'], entry['destination']) for entry in result['reveals']],
            list(zip(ROUTE, ROUTE[1:])),
        )
        self.assertEqual(result['playerSamples'], 8)
        self.assertTrue(result['released'])

    def test_rejects_missing_transition(self):
        for row in reveal('RAIN', 'TRAIN'):
            self.rows.remove(row)
        self.assertTrue(any('Missing transition' in issue for issue in verify(self.rows)['issues']))

    def test_accepts_another_order_of_the_six_world_transitions(self):
        rows = stage_log(('ROOM', 'TRAIN', 'HYPER', 'RAIN', 'TRAIN', 'RAIN', 'HYPER', 'TRAIN'))
        self.assertEqual(verify(rows)['issues'], [])

    def test_rejects_first_entry_into_a_different_world(self):
        rows = stage_log(('ROOM', 'RAIN', 'TRAIN', 'HYPER', 'RAIN', 'HYPER', 'TRAIN', 'RAIN'))
        self.assertIn("Missing transition(s) [('ROOM', 'TRAIN')]", verify(rows)['issues'])

    def test_rejects_repeated_transition(self):
        exit_index = self.rows.index(RELEASE)
        self.rows[exit_index:exit_index] = reveal('TRAIN', 'RAIN')
        self.assertIn('Unexpected or repeated transition', verify(self.rows)['issues'])

    def test_rejects_missing_preview_step(self):
        self.rows.remove('portal step 2 size=2.5 from=ROOM to=TRAIN')
        self.assertIn('Missing preview or expansion stage', verify(self.rows)['issues'])

    def test_rejects_incomplete_expansion(self):
        self.replace_row('portal step 4 size=7.2 from=ROOM to=TRAIN',
                         'portal step 4 size=6.9 from=ROOM to=TRAIN')
        self.assertTrue(any('Incomplete reveal' in issue for issue in verify(self.rows)['issues']))

    def test_rejects_pause(self):
        self.replace_row('player id=coast playing=true at=6.5',
                         'player id=coast playing=false at=6.5')
        self.assertIn('Expected one uninterrupted track, with no pauses', verify(self.rows)['issues'])

    def test_rejects_playback_restart(self):
        self.replace_row('player id=coast playing=true at=6.5',
                         'player id=coast playing=true at=0.5')
        self.assertIn('Playback restarted or stalled', verify(self.rows)['issues'])

    def test_rejects_retained_worlds_on_exit(self):
        self.replace_row(RELEASE, RELEASE.replace('worlds=0', 'worlds=1'))
        result = verify(self.rows)
        self.assertFalse(result['released'])
        self.assertIn('Interrupted transition or uncleared scene', result['issues'])

    def test_requires_stage_exit_after_releasing_worlds(self):
        self.rows.remove('stage exited')
        self.assertIn('Missing stage exit', verify(self.rows)['issues'])


if __name__ == '__main__':
    unittest.main()
