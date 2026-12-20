"""Verify allowlisted SDK capture with synthetic logcat output."""

from contextlib import redirect_stdout
from io import StringIO
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import observe_probe as probe
from read_stage_exit import read_stage_exit


SCOPE = "abcdef1234"
PACKAGE = f"cn.toside.music.mobile.xr.probea.r{SCOPE}"
PID = "3740"
RESOURCE = "SPC-r14344-ClientResourceManager"


def row(ms, tag, message, level="I", pid=PID):
    return f"12-20 04:02:42.{ms:03d}  {pid}  3826 {level} {tag}: {message}"


def destroy(ms, stage_id=7, package=PACKAGE, name="ListeningStage"):
    return row(ms, "LifeCycle", f"dispatch container destroy, info: Info{{id={stage_id}, "
               f"pkg={package}, name={name}, visible=false, focus=false, type=stage, "
               "cat=none, life=destroyed, callerPkg=private.example, intent=device-secret}")


class ObserveProbeTest(unittest.TestCase):
    def test_accepts_numeric_lab_and_scoped_resource_tags(self):
        for prefix in ("SPC-lab29", "SPC-r14344"):
            with self.subTest(prefix=prefix):
                line = row(100, f"{prefix}-ClientResourceManager", "Failed to get resource for id 42", "E")
                self.assertEqual(probe.sdk_event(probe.LOG_HEADER.fullmatch(line), PACKAGE),
                                 ("12-20 04:02:42.100", probe.LOOKUP_FAILED, "42"))
        line = row(100, "SPC-lab-private-ClientResourceManager", "Failed to get resource for id 42", "E")
        self.assertIsNone(probe.sdk_event(probe.LOG_HEADER.fullmatch(line), PACKAGE))

    def test_keeps_only_allowlisted_fields_in_separate_log(self):
        enter = row(100, "LXRoom", "stage entered")
        exit_marker = row(101, "LXRoom", "stage exited")
        app_error = row(104, "LXDeck", "Could not release private-app-detail", "W")
        lookup = row(103, RESOURCE, "Failed to get resource for id 16452834300004314", "E")
        raw = "\n".join((enter, exit_marker, destroy(102), lookup, app_error, lookup,
                         destroy(102), row(105, "Server", "LXRoom: private.server/token", "E"),
                         row(106, "Device", "FATAL EXCEPTION device-secret", "E"),
                         row(107, RESOURCE, "Failed to get resource for id 123 private.server", "E"),
                         row(108, RESOURCE, "Failed to get resource for id 123", "E", pid="9001"),
                         destroy(109, package="private.example"), destroy(110, name="OtherStage")))

        with TemporaryDirectory() as temp, patch.object(probe, "instance", return_value="333"), \
                patch.object(probe.time, "monotonic", side_effect=[0, 5]), \
                patch.object(probe, "run", side_effect=[PID, PID, "12-20_04:02:43.000", raw, ""]) as run, \
                redirect_stdout(StringIO()):
            folder = Path(temp)
            probe.observe(folder, SCOPE, 5)
            scene = (folder / "probe-scene.log").read_text(encoding="utf-8").splitlines()
            sdk = (folder / "stage-exit-sdk.log").read_text(encoding="utf-8").splitlines()
            summary = json.loads((folder / "probe-summary.json").read_text(encoding="utf-8"))

        self.assertEqual(scene, [enter, exit_marker, "12-20 04 Could not release"])
        self.assertEqual(sdk, ["12-20 04:02:42.102 ListeningStage destroyed id=7",
                               "12-20 04:02:42.103 ClientResourceManager lookup failed id=16452834300004314"])
        self.assertEqual(summary["sdk"], dict(destroyedStages=1, missingAppExitMarkers=0, lookupFailures=1))
        run.assert_any_call(*probe.ADB, "logcat", "-d", "--pid=3740", "-v", "threadtime",
                            "LXRoom:I", "LXStage:W", "LXDeck:W", "AndroidRuntime:E", "LifeCycle:I", "*:E")

    def test_counts_missing_markers_within_the_same_stage_cycle(self):
        seen, sdk_seen, stage_events = {}, set(), []
        first = [row(100, "LXRoom", "stage entered"), destroy(101),
                 row(102, "LXRoom", "stage entered"), destroy(103, stage_id=8)]
        second = [*first[2:], row(104, "LXRoom", "stage exited")]
        probe.collect_log_batch(first, PID, PACKAGE, seen, sdk_seen, stage_events)
        _, sdk_fresh = probe.collect_log_batch(second, PID, PACKAGE, seen, sdk_seen, stage_events)
        self.assertEqual(sdk_fresh, [])
        self.assertEqual(probe.summarize_sdk(sdk_seen, stage_events),
                         dict(destroyedStages=2, missingAppExitMarkers=1, lookupFailures=0))


class ReadStageExitTest(unittest.TestCase):
    def test_exports_new_scene_markers_without_portal_preparation_or_heap_totals(self):
        lines = (
            row(98, "LXRoom", "sceneMemory event=entered worlds=0 javaKiB=12 nativeKiB=34"),
            row(99, "LXRoom", "sceneMemory event=ready-TRAIN worlds=1"),
            row(100, "LXRoom", "sceneMemory event=unloaded-TRAIN worlds=0"),
            row(101, "LXRoom", "portal prepared RAIN ms=10"),
            row(102, "LXRoom", "stage loaded RAIN ms=20"),
            row(103, "LXRoom", "sceneMemory event=exit worlds=0"),
        )
        report = read_stage_exit(lines, PID, PACKAGE)
        self.assertEqual(report["sceneLifecycleAnomalies"], dict(
            unexpectedWorldCounts=0, unexpectedScenePreloads=0, unexpectedSceneOrder=0))
        self.assertEqual([{key: value for key, value in event.items() if key != "time"}
                          for event in report["events"]], [
            dict(event="sceneMemory entered", worlds=0),
            dict(event="sceneMemory ready-TRAIN", worlds=1),
            dict(event="sceneMemory unloaded-TRAIN", worlds=0),
            dict(event="stage loaded", scene="RAIN"),
            dict(event="sceneMemory exit", worlds=0),
        ])

    def test_accepts_scoped_exit_request_and_mesh_detach_fields(self):
        lines = (
            row(98, "LXRoom", "stage exit intent from=ROOM target=TRAIN"),
            row(99, "LXRoom", "stage exit intent from=TRAIN target=RAIN"),
            row(100, "LXRoom", "stage exit requested frames=0"),
            row(101, "LXRoom", "stage exit requested frames=3"),
            row(102, "LXRoom", "mesh detach LakeSurface valid=1/1 graceMs=294"),
            row(103, "LXRoom", "mesh detach CabinSun valid=3/3 graceMs=0"),
            row(104, "LXRoom", "mesh detach LakeSurface valid=0/0 graceMs=300"),
            row(105, "LXRoom", "mesh detach CabinSun valid=2/3 graceMs=1"),
            row(106, "LXRoom", "mesh detach LakeFlock valid=1/1 graceMs=294"),
            row(107, "LXRoom", "mesh detach LakeSky valid=1/1 graceMs=46"),
        )
        self.assertEqual(read_stage_exit(lines, PID, PACKAGE), dict(
            destroyedStages=0, missingAppExitMarkers=0, lookupFailures=0, meshRetirements=0, events=[
                dict(time="12-20 04:02:42.098", event="stage exit intent", source="ROOM", target="TRAIN"),
                dict(time="12-20 04:02:42.099", event="stage exit intent", source="TRAIN", target="RAIN"),
                dict(time="12-20 04:02:42.100", event="stage exit requested", frames=0),
                dict(time="12-20 04:02:42.101", event="stage exit requested", frames=3),
                dict(time="12-20 04:02:42.102", event="mesh detach", mesh="LakeSurface",
                     valid=1, total=1, graceMs=294),
                dict(time="12-20 04:02:42.103", event="mesh detach", mesh="CabinSun",
                     valid=3, total=3, graceMs=0),
                dict(time="12-20 04:02:42.104", event="mesh detach", mesh="LakeSurface",
                     valid=0, total=0, graceMs=300),
                dict(time="12-20 04:02:42.105", event="mesh detach", mesh="CabinSun",
                     valid=2, total=3, graceMs=1),
                dict(time="12-20 04:02:42.106", event="mesh detach", mesh="LakeFlock",
                     valid=1, total=1, graceMs=294),
                dict(time="12-20 04:02:42.107", event="mesh detach", mesh="LakeSky",
                     valid=1, total=1, graceMs=46),
            ]))

    def test_rejects_unscoped_or_non_allowlisted_exit_details(self):
        lines = (
            row(100, "LXRoom", "stage exit requested frames=3", pid="9001"),
            row(101, "LXRoom", "mesh detach CabinSun valid=3/3 graceMs=0", pid="9001"),
            row(102, "LXRoom", "stage exit requested frames=4"),
            row(103, "LXRoom", "stage exit requested frames=3 private-token"),
            row(104, "LXRoom", "mesh detach LakeSurface valid=2/1 graceMs=294"),
            row(105, "LXRoom", "mesh detach LakeSurface valid=1/3 graceMs=294"),
            row(106, "LXRoom", "mesh detach CabinSun valid=1/1 graceMs=0"),
            row(107, "LXRoom", "mesh detach CabinSun valid=1/0 graceMs=0"),
            row(108, "LXRoom", "mesh detach CabinSun valid=3/3 graceMs=301"),
            row(109, "LXRoom", "mesh detach CabinSun valid=3/3 graceMs=-1"),
            row(110, "LXRoom", "mesh detach CabinSun valid=3/3 graceMs=0 private-device"),
            row(111, "LXRoom", "mesh detach PrivateMesh valid=1/1 graceMs=1"),
            row(112, "Server", "stage exit requested frames=1"),
            row(113, "LXRoom", "mesh detach CabinSun valid=3/3 graceMs=0", level="D"),
            row(114, "LXRoom", "mesh detach LakeFlock valid=2/3 graceMs=0"),
            row(114, "LXRoom", "stage exit intent from=PRIVATE target=TRAIN"),
            row(115, "LXRoom", "stage exit intent from=TRAIN target=RAIN private-device"),
            row(116, "LXRoom", "stage exit intent from=RAIN target=ROOM"),
        )
        self.assertEqual(read_stage_exit(lines, PID, PACKAGE)["events"], [])

    def test_filters_bom_crlf_pipe_input_to_sanitized_json(self):
        package = "cn.toside.music.mobile.xr.lab"
        lookup = row(104, "SPC-lab29-ClientResourceManager", "Failed to get resource for id 42", "E")
        raw = "\r\n".join((
            row(100, "LXRoom", "stage entered"),
            row(101, "LXRoom", "stage ready TRAIN ms=83"),
            row(101, "LXRoom", "stage stopped"),
            row(101, "LXRoom", "stage restarted"),
            row(101, "LXRoom", "stage stopped"),
            row(101, "LXRoom", "closing hidden stage"),
            row(102, "LXRoom", "mesh retired"),
            row(102, "LXRoom", "mesh retired"),
            row(103, "LXRoom", "sceneMemory event=exit worlds=0 javaKiB=88 nativeKiB=99"),
            lookup, lookup, destroy(105, package=package),
            row(106, "LXRoom", "stage entered"), row(107, "LXRoom", "stage exited"),
            row(108, "LXRoom", "stage ready PRIVATE ms=8"),
            row(109, "LXRoom", "mesh retired private-device"),
            row(110, "Server", "LXRoom: stage exited private-token", "E"),
            row(111, "LXRoom", "stage exited", pid="9001"),
            destroy(112, package="private.example"),
            row(113, "SPC-lab29-ClientResourceManager", "Failed to get resource for id 1 private-token", "E"),
            row(114, "LXRoom", "closing hidden stage private-device"),
            row(115, "LXRoom", "stage stopped", level="D"),
            row(116, "LXRoom", "stage restarted", pid="9001"),
            row(117, "Server", "closing hidden stage"),
        )).encode("utf-8-sig")
        with TemporaryDirectory() as temp:
            output = Path(temp) / "exit.json"
            script = Path(__file__).with_name("read_stage_exit.py")
            subprocess.run([sys.executable, "-B", str(script), "--pid", PID, "--package", package,
                            "--output", str(output)], input=raw, check=True, capture_output=True)
            report = json.loads(output.read_text(encoding="utf-8"))

        self.assertEqual(report, dict(destroyedStages=1, missingAppExitMarkers=1, lookupFailures=1,
                                     meshRetirements=2, events=[
            dict(time="12-20 04:02:42.100", event="stage entered"),
            dict(time="12-20 04:02:42.101", event="stage ready", scene="TRAIN"),
            dict(time="12-20 04:02:42.101", event="stage stopped"),
            dict(time="12-20 04:02:42.101", event="stage restarted"),
            dict(time="12-20 04:02:42.101", event="stage stopped"),
            dict(time="12-20 04:02:42.101", event="closing hidden stage"),
            dict(time="12-20 04:02:42.102", event="mesh retired"),
            dict(time="12-20 04:02:42.102", event="mesh retired"),
            dict(time="12-20 04:02:42.103", event="sceneMemory exit", worlds=0),
            dict(time="12-20 04:02:42.104", event=probe.LOOKUP_FAILED, id=42),
            dict(time="12-20 04:02:42.105", event=probe.DESTROYED, id=7),
            dict(time="12-20 04:02:42.106", event="stage entered"),
            dict(time="12-20 04:02:42.107", event="stage exited"),
        ]))


if __name__ == "__main__":
    unittest.main()
