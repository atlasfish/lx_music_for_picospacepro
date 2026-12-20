"""Synthetic Lab traces for entry height, manual adjustment and interruption."""

import unittest

from check_height_entry import verify


TRAIN = [
    "view height entry scene=TRAIN locked=true eyeY=1.65 trim=0 rootY=1.55",
    "portal opening TRAIN from=ROOM",
    "view height shown scene=TRAIN rootY=1.55",
    "stage ready TRAIN ms=2200",
    "view height stable scene=TRAIN rootY=1.5500001",
]


class HeightEntryTest(unittest.TestCase):
    def test_all_three_offsets_and_trim_direction_with_logcat_prefixes(self):
        lines = TRAIN + [
            "view height entry scene=RAIN locked=false eyeY=1.6 trim=+10 rootY=1.45",
            "portal opening RAIN from=TRAIN",
            "view height shown scene=RAIN rootY=1.45",
            "stage ready RAIN ms=2201",
            "view height stable scene=RAIN rootY=1.45",
            "view height entry scene=HYPER locked=true eyeY=1.7 trim=-5 rootY=1.75",
            "portal opening HYPER from=RAIN",
            "view height shown scene=HYPER rootY=1.75",
            "stage ready HYPER ms=2202",
            "view height stable scene=HYPER rootY=1.75",
        ]
        logcat = [f"12-20 12:00:00.000  100  100 I LXRoom  : {line}" for line in lines]
        self.assertEqual(verify(logcat, require_all=True), dict(
            completedScenes=["TRAIN", "RAIN", "HYPER"], interruptedScenes=[], issues=[]))

    def test_requires_all_three_only_when_requested(self):
        self.assertEqual(verify(TRAIN)["issues"], [])
        self.assertEqual(verify(TRAIN, require_all=True)["issues"], [
            "Missing completed scenes: RAIN, HYPER"])

    def test_rejects_opening_before_height_is_locked_and_shown_after_ready(self):
        issues = verify([TRAIN[1], TRAIN[0], TRAIN[3], TRAIN[2], TRAIN[4]])["issues"]
        self.assertTrue(any("opening has no matching entry" in issue for issue in issues))
        self.assertTrue(any("ready must follow shown" in issue for issue in issues))

    def test_rejects_wrong_trim_direction_and_post_entry_motion(self):
        issues = verify([
            TRAIN[0].replace("trim=0 rootY=1.55", "trim=10 rootY=1.65"),
            TRAIN[1],
            TRAIN[2],
            TRAIN[3],
            TRAIN[4],
        ])["issues"]
        self.assertTrue(any("entry height" in issue for issue in issues))
        self.assertTrue(any("shown height changed" in issue for issue in issues))
        self.assertTrue(any("stable height changed" in issue for issue in issues))

    def test_manual_trim_can_replace_stable_sample(self):
        report = verify(TRAIN[:-1] + [
            "view height trim scene=TRAIN cm=5",
            "view height applied scene=TRAIN trim=5 rootY=1.5",
        ])
        self.assertEqual(report["issues"], [])
        self.assertEqual(report["completedScenes"], ["TRAIN"])

    def test_successful_manual_calibration_authorizes_one_application(self):
        applied = "view height applied scene=TRAIN trim=0 rootY=1.40"
        lines = TRAIN + [
            "view height calibration scene=TRAIN manual=true locked=true",
            applied,
        ]
        self.assertEqual(verify(lines)["issues"], [])
        self.assertIn("without a matching manual adjustment", verify(lines + [applied])["issues"][0])

    def test_rejects_automatic_or_failed_calibration_followed_by_application(self):
        issues = verify(TRAIN + [
            "view height calibration scene=TRAIN manual=false locked=true",
            "view height calibration scene=TRAIN manual=true locked=false",
            "view height applied scene=TRAIN trim=0 rootY=1.4",
        ])["issues"]
        self.assertEqual(len(issues), 2)
        self.assertIn("automatic calibration", issues[0])
        self.assertIn("without a matching manual adjustment", issues[1])

    def test_prior_manual_request_cannot_authorize_a_later_scene(self):
        issues = verify(TRAIN + [
            "view height trim scene=TRAIN cm=5",
            "sceneMemory event=unloaded-TRAIN worlds=0 javaKiB=1 nativeKiB=2",
            "view height entry scene=RAIN locked=true eyeY=1.65 trim=0 rootY=1.6",
            "portal opening RAIN from=TRAIN",
            "view height shown scene=RAIN rootY=1.6",
            "stage ready RAIN ms=2200",
            "view height stable scene=RAIN rootY=1.6",
            "view height applied scene=RAIN trim=5 rootY=1.55",
        ])["issues"]
        self.assertEqual(len(issues), 1)
        self.assertIn("RAIN applied height without a matching manual adjustment", issues[0])

    def test_interrupted_reveal_needs_no_stable_marker_but_truncated_capture_does(self):
        report = verify(TRAIN[:2] + ["stage exit intent from=ROOM target=TRAIN", "stage exited"])
        self.assertEqual(report, dict(completedScenes=[], interruptedScenes=["TRAIN"], issues=[]))
        self.assertIn("no stable height", verify(TRAIN[:-1])["issues"][0])
        self.assertIn("no stable height", verify(TRAIN[:-1] + ["stage exited"])["issues"][0])

    def test_cancelled_manual_adjustment_does_not_require_application(self):
        self.assertEqual(verify(TRAIN + [
            "view height trim scene=TRAIN cm=5",
            "stage stopped",
            "stage exited",
        ])["issues"], [])


if __name__ == "__main__":
    unittest.main()
