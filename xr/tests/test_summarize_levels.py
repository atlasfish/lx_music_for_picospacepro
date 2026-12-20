import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import summarize_levels


SDK = dict(destroyedStages=1, missingAppExitMarkers=0, lookupFailures=0, meshRetirements=4)
RECORDING = b"fixture recording"


class SummarizeLevelsTest(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.directory = Path(scratch.name)
        self.output = self.directory / "levels.json"

    def write_take(self, scene="train", mode="normal", edit=None, sdk=SDK):
        name = f"{scene}-{mode}"
        scene, mode = scene.upper(), mode.upper()
        messages = [
            "player id=local__lx_xr_coast playing=false at=24.5 length=100.0",
            "sceneUpdate ROOM mode=SOFT music=false mix=true n=50",
            "player id=local__lx_xr_coast playing=true at=24.5 length=100.0",
            f"stage {scene} music=true energy=0.0 low=0.0 mid=0.0 high=0.0 swell=0.0 mode={mode} mix=0.0",
            f"sceneUpdate {scene} mode={mode} music=true mix=false n=900",
            "player id=local__lx_xr_coast playing=false at=40.5 length=100.0",
            f"sceneUpdate {scene} mode={mode} music=true mix=false n=60",
            f"sceneUpdate {scene} mode={mode} music=false mix=false n=80",
            "sceneMemory event=exit worlds=0 javaKiB=100 nativeKiB=200",
        ]
        if mode != "OFF":
            messages.insert(5, f"rhythm kick {scene} mode={mode} peak=0.5 sceneTime=10.0")
        log = "\n".join(f"12-20 06:00:00.001 3639 3639 I LXRoom  : {message}" for message in messages) + "\n"
        (self.directory / f"{name}.log").write_text(edit(log) if edit else log, encoding="utf-8")
        (self.directory / f"{name}.mp4").write_bytes(RECORDING)
        (self.directory / f"{name}-exit.json").write_text(json.dumps(sdk), encoding="utf-8")

    def summarize(self):
        return summarize_levels.summarize_take(self.directory, "train", "normal")

    def run_cli(self):
        return subprocess.run(
            [sys.executable, "-B", summarize_levels.__file__, self.directory, self.output],
            capture_output=True,
            text=True,
        )

    def test_complete_twelve_takes(self):
        scenes = ("train", "rain", "hyper")
        modes = ("off", "soft", "normal", "strong")
        expected = []
        for scene in scenes:
            for mode in modes:
                self.write_take(scene, mode)
                expected.append(dict(
                    scene=scene, mode=mode, first=24.5, last=40.5, intervals=3,
                    visibleKicks=int(mode != "off"), peak=0 if mode == "off" else 0.5,
                    updates=960, exitWorlds=0, ambience=False,
                    recordingSha256=hashlib.sha256(RECORDING).hexdigest(), sdk=SDK,
                ))
        result = self.run_cli()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(self.output.read_text(encoding="utf-8")), expected)

    def test_reports_log_error(self):
        self.write_take(edit=lambda log: log + "12-20 06:00:00.002 3639 3639 E AndroidRuntime: FATAL EXCEPTION\n")
        with self.assertRaisesRegex(ValueError, "capture logged an error"):
            self.summarize()

    def test_rejects_malformed_log_record(self):
        self.write_take(edit=lambda log: log.replace("n=60", "n=unknown"))
        with self.assertRaisesRegex(ValueError, "malformed capture telemetry"):
            self.summarize()

    def test_requires_final_pause(self):
        self.write_take(edit=lambda log: log.replace("playing=false at=40.5", "playing=true at=40.5"))
        with self.assertRaisesRegex(ValueError, "playback followed by a pause"):
            self.summarize()

    def test_requires_playback(self):
        self.write_take(edit=lambda log: log.replace("playing=true", "playing=false"))
        with self.assertRaisesRegex(ValueError, "playback followed by a pause"):
            self.summarize()

    def test_requires_active_scene_updates(self):
        self.write_take(edit=lambda log: log.replace("music=true mix=false", "music=false mix=false"))
        with self.assertRaisesRegex(ValueError, "expected playing sceneUpdate"):
            self.summarize()

    def test_rejects_other_active_scene(self):
        for fragment in ("sceneUpdate TRAIN mode=NORMAL music=true", "stage TRAIN music=true", "rhythm kick TRAIN"):
            with self.subTest(fragment=fragment):
                self.write_take(edit=lambda log: log.replace(fragment, fragment.replace("TRAIN", "RAIN"), 1))
                with self.assertRaisesRegex(ValueError, "unexpected .*scene or mode"):
                    self.summarize()

    def test_rejects_other_active_mode(self):
        for fragment in ("sceneUpdate TRAIN mode=NORMAL music=true", "mode=NORMAL mix=0.0", "rhythm kick TRAIN mode=NORMAL"):
            with self.subTest(fragment=fragment):
                self.write_take(edit=lambda log: log.replace(fragment, fragment.replace("NORMAL", "STRONG"), 1))
                with self.assertRaisesRegex(ValueError, "unexpected .*scene or mode"):
                    self.summarize()

    def test_rejects_other_playing_track(self):
        self.write_take(edit=lambda log: log.replace("local__lx_xr_coast playing=true", "another_track playing=true"))
        with self.assertRaisesRegex(ValueError, "unexpected playing track"):
            self.summarize()

    def test_lists_missing_and_empty_inputs(self):
        self.write_take()
        (self.directory / "train-normal.mp4").write_bytes(b"")
        result = self.run_cli()
        self.assertEqual(result.returncode, 1)
        self.assertIn("train-normal.mp4", result.stderr)
        self.assertIn("hyper-strong-exit.json", result.stderr)
        self.assertFalse(self.output.exists())

    def test_requires_nonnegative_integer_sdk_counts(self):
        for invalid in (True, 1.0, "1", -1, None):
            with self.subTest(invalid=invalid):
                self.write_take(sdk=dict(SDK, destroyedStages=invalid))
                with self.assertRaisesRegex(ValueError, "expected nonnegative integer SDK counters"):
                    self.summarize()


if __name__ == "__main__":
    unittest.main()
