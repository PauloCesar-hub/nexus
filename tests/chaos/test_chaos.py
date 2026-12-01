"""What the chaos runner does when an experiment goes wrong. No Docker: python3 -B tests/chaos/test_chaos.py"""
import os
import subprocess
import tempfile
import types
import unittest
from unittest import mock

import chaos

OK = {"experiment": "ok"}


class Cleanup(unittest.TestCase):
    """One experiment, with a fake Docker and a fake fault."""

    def setUp(self):
        self.out = tempfile.TemporaryDirectory()
        self.addCleanup(self.out.cleanup)
        self.calls = []
        self.left = ""
        self.args = types.SimpleNamespace(out=self.out.name, vus=1, steady_seconds=0, fault_seconds=0, observe_seconds=0)
        self.lab = types.SimpleNamespace(
            args=self.args, started=[], name=lambda role: "lab-" + role, settle=lambda: None, prefix="lab",
            backlog=lambda: {"outbox_pending": 0, "queued": 0})

    def docker(self, *args, **_):
        self.calls.append(args[0])
        if args[0] == "inspect":
            return "0"
        return self.left if args[0] == "ps" else ""

    def run_one(self, apply=lambda lab: None, remove=lambda lab: None, docker=None):
        with mock.patch.object(chaos, "docker", docker or self.docker), \
                mock.patch.dict(chaos.EXPERIMENTS, {"x": ("fake", apply, remove)}), \
                mock.patch.object(chaos, "analyse", lambda *_: {"experiment": "x"}), \
                mock.patch.object(subprocess, "run", lambda *_, **__: types.SimpleNamespace(stdout="", stderr="")):
            return chaos.experiment(self.lab, "x")

    def test_a_good_experiment_removes_the_fault_once_and_the_traffic(self):
        remove = mock.Mock()
        self.assertEqual(self.run_one(remove=remove)["experiment"], "x")
        remove.assert_called_once()
        self.assertIn("rm", self.calls)

    def test_a_fault_that_fails_midway_is_removed_and_so_is_the_traffic(self):
        for error in (RuntimeError("apply"), KeyboardInterrupt()):
            self.calls.clear()
            remove = mock.Mock()
            with self.assertRaises(type(error)):
                self.run_one(apply=mock.Mock(side_effect=error), remove=remove)
            remove.assert_called_once()
            self.assertIn("rm", self.calls)

    def test_removing_is_tried_twice(self):
        remove = mock.Mock(side_effect=[RuntimeError("once"), None])
        self.assertEqual(self.run_one(remove=remove)["experiment"], "x")
        self.assertEqual(remove.call_count, 2)

    def test_a_fault_that_stays_is_reported_and_the_traffic_is_still_removed(self):
        with self.assertRaises(chaos.LabNotClean):
            self.run_one(remove=mock.Mock(side_effect=RuntimeError("stuck")))
        self.assertIn("rm", self.calls)

    def test_traffic_that_stays_is_reported(self):
        self.left = "abc123"
        with self.assertRaises(chaos.LabNotClean):
            self.run_one()

    def test_a_hung_docker_never_hides_a_fault_that_stays(self):
        def hung(*args, **options):
            if args[0] == "rm":
                raise subprocess.TimeoutExpired("docker", 1)
            return self.docker(*args, **options)
        with self.assertRaises(chaos.LabNotClean):
            self.run_one(remove=mock.Mock(side_effect=RuntimeError("stuck")), docker=hung)


class Run(unittest.TestCase):
    """The whole run, with fake experiments and a report that only lists names."""

    def setUp(self):
        self.out = tempfile.TemporaryDirectory()
        self.addCleanup(self.out.cleanup)
        self.lab = types.SimpleNamespace(args=types.SimpleNamespace(out=self.out.name))

    def run_all(self, *outcomes):
        results = []
        with mock.patch.object(chaos, "experiment", side_effect=outcomes) as experiment, \
                mock.patch.object(chaos, "render", lambda rows, env: f"{len(rows)} ok\n"):
            try:
                chaos.run(self.lab, ["a", "b", "c"], results, {})
            except KeyboardInterrupt:
                pass
        with open(os.path.join(self.out.name, "report.md")) as f:
            return experiment.call_count, results, f.read()

    def test_a_failed_experiment_does_not_stop_the_others(self):
        calls, results, report = self.run_all(OK, RuntimeError("broken"), OK)
        self.assertEqual((calls, len(results)), (3, 3))
        self.assertIn("2 ok", report)
        self.assertIn("- b: broken", report)

    def test_a_lab_that_is_not_clean_stops_and_lists_what_did_not_run(self):
        calls, results, report = self.run_all(OK, chaos.LabNotClean("stuck"), OK)
        self.assertEqual((calls, len(results)), (2, 3))
        self.assertIn("- b: stuck", report)
        self.assertIn("- c: not run", report)

    def test_stopping_early_keeps_the_report_so_far(self):
        calls, _, report = self.run_all(OK, KeyboardInterrupt())
        self.assertEqual(calls, 2)
        self.assertIn("1 ok", report)


if __name__ == "__main__":
    unittest.main()
