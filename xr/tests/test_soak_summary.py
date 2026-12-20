"""Exercise cabin-light and scene lifecycle telemetry with synthetic LXRoom logs."""

import unittest

from soak_summary import summarize_log


OLD = "sunlight travel=2.3 colour-us=1200"
NEW = OLD + " sample-us=650 upload-us=550 peak-upload-us=15500 over11ms=2 reused=1"
ZERO = "sunlight travel=8.1E-4 colour-us=0 sample-us=0 upload-us=0 peak-upload-us=0 over11ms=0 reused=0"


class SoakSummaryTest(unittest.TestCase):
    def summarize(self, *messages):
        log = "\n".join(f"12-20 02:51:{index:02d}.467  3744  3744 I LXRoom  : {message}"
                        for index, message in enumerate(messages))
        return summarize_log(log)

    def cabin_light(self, *messages):
        return self.summarize(*messages)["cabinLight"]

    def test_mixed_capture_uses_upload_peaks_and_totals(self):
        other = NEW.replace("15500 over11ms=2 reused=1", "13000 over11ms=3 reused=4")
        self.assertEqual(self.cabin_light(OLD, NEW, other, ZERO), dict(
            records=4, completeRecords=3, coveredUpdates=360, peakUploadUs=15500,
            over11ms=5, reused=5))

    def test_legacy_and_truncated_rows_have_no_upload_metrics(self):
        self.assertEqual(self.cabin_light(OLD, NEW.rsplit(" ", 1)[0]), dict(
            records=2, completeRecords=0, coveredUpdates=0, peakUploadUs=None,
            over11ms=None, reused=None))

    def test_complete_zero_is_distinct_from_missing(self):
        self.assertEqual(self.cabin_light(ZERO), dict(
            records=1, completeRecords=1, coveredUpdates=120, peakUploadUs=0,
            over11ms=0, reused=0))

    def test_ignores_unrelated_tags_and_deduplicates_capture_lines(self):
        room = f"12-20 02:51:28.467  3744  3744 I LXRoom  : {NEW}"
        other = room.replace("LXRoom", "LXStage")
        result = summarize_log("\n".join((room, room, other, NEW)))
        self.assertEqual(result["cabinLight"]["records"], 1)
        self.assertEqual(result["cabinLight"]["coveredUpdates"], 120)
        self.assertEqual(result["anomalies"]["partialTimingRows"], 0)

    def test_one_world_lifecycle_with_portal_prepare_and_surface_reset(self):
        result = self.summarize(
            "sceneMemory event=entered worlds=0",
            "portal prepared TRAIN ms=123 width=2",
            "sceneMemory event=ready-TRAIN worlds=1 javaKiB=11 nativeKiB=22",
            "sceneMemory event=steady-TRAIN worlds=1",
            "sceneMemory event=unloaded-TRAIN worlds=0",
            "portal prepared RAIN ms=99",
            "stage loaded RAIN ms=300",
            "sceneMemory event=ready-RAIN worlds=1",
            "sceneMemory event=surfaceReset worlds=0",
            "sceneMemory event=ready-HYPER worlds=1",
            "sceneMemory event=exit worlds=0",
        )
        self.assertEqual(result["cleanup"]["exitWorldCounts"], [0])
        for name in ("unexpectedWorldCounts", "unexpectedScenePreloads", "unexpectedSceneOrder"):
            self.assertEqual(result["anomalies"][name], 0)

    def test_reports_new_lifecycle_regressions(self):
        anomalies = self.summarize(
            "prepared TRAIN ms=123",
            "sceneMemory event=prepared-TRAIN worlds=1",
            "sceneMemory event=entered worlds=1",
            "sceneMemory event=ready-TRAIN worlds=1",
            "sceneMemory event=ready-RAIN worlds=2",
            "sceneMemory event=steady-RAIN worlds=0",
            "sceneMemory event=unloaded-RAIN worlds=1",
            "sceneMemory event=exit worlds=1",
        )["anomalies"]
        self.assertEqual(anomalies["unexpectedWorldCounts"], 5)
        self.assertEqual(anomalies["unexpectedScenePreloads"], 2)
        self.assertEqual(anomalies["unexpectedSceneOrder"], 1)

    def test_reports_load_before_unload_even_when_reveal_is_interrupted(self):
        anomalies = self.summarize(
            "sceneMemory event=entered worlds=0",
            "sceneMemory event=ready-TRAIN worlds=1",
            "stage loaded RAIN ms=300",
            "sceneMemory event=unloaded-TRAIN worlds=0",
            "sceneMemory event=exit worlds=0",
        )["anomalies"]
        self.assertEqual(anomalies["unexpectedSceneOrder"], 1)

    def test_legacy_cached_worlds_and_preloads_remain_accepted(self):
        result = self.summarize(
            "prepared TRAIN ms=123",
            "sceneMemory event=prepared-TRAIN worlds=1",
            "sceneMemory event=ready-TRAIN worlds=2",
            "sceneMemory event=ready-HYPER worlds=3",
            "sceneMemory event=steady-HYPER worlds=4",
            "sceneMemory event=exit worlds=0",
            "sceneMemory event=discard worlds=1",
        )
        self.assertEqual(result["anomalies"]["unexpectedWorldCounts"], 2)
        self.assertNotIn("unexpectedScenePreloads", result["anomalies"])
        self.assertEqual(result["cleanup"]["discardWorldCounts"], [1])


if __name__ == "__main__":
    unittest.main()
