"""The offline comparison must not compete with the long staging run."""
from pathlib import Path
import runpy
import unittest
from unittest.mock import Mock, patch


LAB = runpy.run_path(str(Path(__file__).resolve().parents[1] / "lab/staging_module_trial.py"))


class ModuleTrialTest(unittest.TestCase):
    def test_preflight_rejects_endurance_or_existing_lab_container(self):
        check = LAB["check_exclusive"]
        for replies in (["loomai-compact-endurance-123.service"], ["", "container"]):
            with patch.dict(check.__globals__, shell=Mock(side_effect=replies)), self.assertRaises(RuntimeError):
                check()
        with patch.dict(check.__globals__, shell=Mock(side_effect=["", ""])):
            check()

    def test_stops_on_host_pressure_or_low_memory(self):
        for free, pressure in ((559, 0), (900, 1)):
            with patch.object(Path, "read_text", side_effect=[f"MemAvailable: {free*1024} kB",
                                                              f"full avg10={pressure}"]):
                with self.assertRaisesRegex(RuntimeError, "Host guard"):
                    LAB["margin"](560)

    def test_archive_excludes_generated_and_user_classes(self):
        selected = LAB["selected_classes"]([
            "java/lang/Object id: 0", "org/hibernate/Session id: 123", "tools/jackson/databind/ObjectMapper",
            "org/springframework/Proxy id: 10 source: custom.jar", "com/ai/example/Task id: 31",
            "@lambda-proxy org/springframework/A", "jdk/proxy2/$Proxy9", "# comment"
        ])
        self.assertEqual(list(selected), ["java/lang/Object", "org/hibernate/Session",
                                          "tools/jackson/databind/ObjectMapper"])

    def test_any_cgroup_limit_hit_rejects_a_measurement(self):
        sample = LAB["sample"]
        for key in ("max", "oom", "oom_kill"):
            events = dict.fromkeys(("max", "oom", "oom_kill"), 0)
            events[key] = 1
            with patch.dict(sample.__globals__, fields=Mock(side_effect=[{}, events])):
                with self.assertRaisesRegex(RuntimeError, "Container pressure"):
                    sample(1, Path("/unused"))
