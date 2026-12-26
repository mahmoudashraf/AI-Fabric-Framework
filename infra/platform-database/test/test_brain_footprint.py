import contextlib
import io
from pathlib import Path
import runpy
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

tool = runpy.run_path(str(Path(__file__).resolve().parents[1] / "tools" / "brain-footprint.py"))


class BrainFootprintTest(unittest.TestCase):
    def setUp(self):
        self.start = dict(time=1, working=0, peak=67108864, swap=0, ceiling=None, cpus=1.5,
                          kills=2, usage=1000000, throttled=50, periods=100)
        self.end = dict(self.start, time=3, usage=1500000, throttled=53, periods=120)

    def test_interval_deltas_are_separate_from_lifetime_high(self):
        middle = dict(self.start, time=2, working=1048576, swap=2097152)
        result = tool["report"]([self.start, middle, self.end])
        self.assertEqual(result["mean_cores"], 0.25)
        self.assertEqual(result["throttled_periods"], 3)
        self.assertEqual(result["periods"], 20)
        self.assertEqual(result["oom_kills"], 0)
        self.assertIsNone(result["memory_limit_mib"])
        self.assertEqual(result["working_high_mib"], 1)
        self.assertEqual(result["swap_high_mib"], 2)
        self.assertEqual(result["lifetime_peak_mib"], 64)

    def test_reject_reset_or_changed_limits_inside_window(self):
        for key in ("usage", "periods", "throttled", "kills", "cpus", "ceiling"):
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                tool["report"]([self.start, dict(self.start, time=2, **{key: 0}), self.end])
        for rows in ([], [self.start], [self.start, self.start, self.end]):
            with self.assertRaises(ValueError):
                tool["report"](rows)

    def test_read_v2_discount_inactive_file_cache(self):
        with TemporaryDirectory() as d:
            fields = {"memory.current": "700", "memory.stat": "inactive_file 230",
                      "memory.peak": "999", "memory.events": "oom_kill 0",
                      "memory.swap.current": "0", "memory.max": "max", "cpu.max": "25000 100000",
                      "cpu.stat": "usage_usec 11\nnr_periods 7\nnr_throttled 2"}
            for name, data in fields.items():
                (Path(d) / name).write_text(data)
            sample = tool["read"](Path(d))
            self.assertEqual(sample["working"], 470)
            self.assertEqual(sample["cpus"], 0.25)
            self.assertIsNone(sample["ceiling"])

    def test_combined_percentiles_sum_concurrent_samples_not_independent_peaks(self):
        mib = 1048576
        runtime = [dict(self.start, working=4*mib, limit_hits=1, throttled_usec=1000),
                   dict(self.start, time=2, usage=1500000, working=2*mib, limit_hits=2, throttled_usec=1200),
                   dict(self.end, working=mib, limit_hits=3, throttled_usec=1500)]
        connector = [dict(self.start, working=mib),
                     dict(self.start, time=2, working=mib),
                     dict(self.end, working=3*mib)]
        summary = tool["summarize"]({"runtime": runtime, "connector": connector})
        self.assertEqual(summary["combined"]["working_mib"], {"p50": 4, "p95": 5, "p99": 5, "p100": 5})
        self.assertEqual(summary["combined"]["cpu_millicores"]["p100"], 500)
        self.assertEqual(summary["roles"]["runtime"]["limit_hits"], 2)
        self.assertEqual(summary["roles"]["runtime"]["throttled_usec"], 500)
        self.assertIsNone(summary["roles"]["connector"]["throttled_usec"])
        self.assertNotIn("working_mib", tool["report"](runtime))

    def test_summary_distinguishes_tail_from_peak_and_rejects_partial_rounds(self):
        rows = [dict(self.start, time=i, working=i*1048576) for i in range(1, 101)]
        result = tool["summarize"]({"db": rows})
        self.assertEqual(result["combined"]["working_mib"], {"p50": 50, "p95": 95, "p99": 99, "p100": 100})
        with self.assertRaises(ValueError):
            tool["summarize"]({"db": rows, "runtime": rows[:-1]})
        for key in ("limit_hits", "throttled_usec"):
            for later in (None, 0):
                with self.subTest(key=key, later=later), self.assertRaises(RuntimeError):
                    tool["summarize"]({"db": [dict(self.start, **{key: 1}), dict(self.end, **{key: later})]})

    def test_reject_restart_even_if_new_counters_are_higher(self):
        main = tool["main"]
        for pid, inode in (("22", 123), ("21", 456)):
            locations = iter([(Path("/same"), "21", 123), (Path("/same"), pid, inode)])
            rows = iter([self.start, self.end])
            with patch.dict(main.__globals__, locate=lambda _: next(locations), read=lambda _: next(rows)), \
                    patch("time.sleep"), patch.object(sys, "argv", ["probe", "--seconds", "1", "db=id"]), \
                    self.assertRaisesRegex(RuntimeError, "restarted"):
                main()

    def test_reject_aliases_and_non_container_inputs(self):
        with patch("subprocess.check_output") as command:
            for cid in ("--help", "abc", "database", "0" * 65):
                with self.assertRaises(ValueError):
                    tool["locate"](cid)
            command.assert_not_called()
        main = tool["main"]
        for pair in ("db=second", "replica=first"):
            with patch.dict(main.__globals__, locate=lambda _: (Path("/same"), "21", 123)), \
                    patch.object(sys, "argv", ["probe", "db=first", pair]), \
                    contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                main()
