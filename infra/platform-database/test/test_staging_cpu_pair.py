"""Verify the trial's stop conditions without Docker or changes to the host."""
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch


LAB = runpy.run_path(str(Path(__file__).resolve().parents[1] / "lab" / "staging_cpu_pair.py"))


class CpuPairTest(unittest.TestCase):
    def test_rejects_unbounded_or_misweighted_parent(self):
        with tempfile.TemporaryDirectory() as tmp:
            group = Path(tmp)
            for field, value in (("cpu.max", "125000 100000"), ("cpu.weight", "200"), ("cpu.max.burst", "0")):
                (group / field).write_text(value)
            LAB["verify_parent"](group)
            for field, invalid in (("cpu.max", "max 100000"), ("cpu.max", "150000 100000"),
                                   ("cpu.max.burst", "50000"), ("cpu.weight", "100")):
                previous = (group / field).read_text()
                (group / field).write_text(invalid)
                with self.assertRaises(RuntimeError):
                    LAB["verify_parent"](group)
                (group / field).write_text(previous)

    def test_rejects_even_recovered_memory_pressure(self):
        with tempfile.TemporaryDirectory() as tmp:
            group = Path(tmp)
            (group / "memory.stat").write_text("anon 1048576\nfile 2097152\n")
            (group / "memory.peak").write_text("4194304")
            for event in (None, "max", "oom", "oom_kill"):
                (group / "memory.events").write_text(
                    "".join(f"{k} {int(event == k)}\n" for k in ("max", "oom", "oom_kill")))
                if event:
                    with self.assertRaisesRegex(RuntimeError, "Memory event"):
                        LAB["memory"](group)
                else:
                    self.assertEqual(LAB["memory"](group), {"anon": 1, "file": 2, "peak": 4})

    def test_wrong_driver_or_unpinned_image_never_launches(self):
        run = LAB["run"]
        for driver, actual in (("cgroupfs 2", "image"), ("systemd 1", "image"), ("systemd 2", "other")):
            with patch("os.geteuid", return_value=0), patch.dict(run.__globals__, {
                "cmd": lambda *args: driver if args[1] == "info" else actual,
                "measure": lambda *args: self.fail("Unexpected container launch"),
            }), self.assertRaises(RuntimeError):
                run("image", "fixture", "B")
