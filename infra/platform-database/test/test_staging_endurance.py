"""Offline checks for the one-day staging-only sizing run."""
import ast
from collections import Counter
import contextlib
import io
from pathlib import Path
import runpy
from types import SimpleNamespace
import unittest
from unittest.mock import patch


LAB = Path(__file__).resolve().parents[1] / "lab" / "staging_endurance.py"


class EnduranceTest(unittest.TestCase):
    def setUp(self):
        self.lab = runpy.run_path(str(LAB))

    def test_schedule_is_finite_balanced_and_includes_a_full_day(self):
        pulses = list(self.lab["schedule"]())
        self.assertEqual([at for at, _ in pulses[:3]], [0, 0, 0])
        self.assertGreaterEqual(pulses[3][0], 1800)
        self.assertEqual(pulses[-1][0], 86400)
        self.assertEqual(Counter(width for _, width in pulses), {1: 48, 4: 48, 8: 48})

    def test_memory_limit_pressure_swap_or_cpu_drift_stops_trial(self):
        check = self.lab["check_sample"]
        for role, (memory, quota) in self.lab["LIMITS"].items():
            row = dict(ceiling=memory*1048576, cpus=quota, swap=0, kills=0, limit_hits=0)
            check(role, row)
            for field in row:
                with self.assertRaises(RuntimeError):
                    check(role, dict(row, **{field: row[field]+1}))
        for free, pressure in ((470, 0), (900, 2)):
            with patch.object(Path, "read_text", side_effect=[f"MemAvailable: {free*1024} kB", f"full avg10={pressure}"]):
                with contextlib.redirect_stderr(io.StringIO()) as log, self.assertRaises(RuntimeError):
                    self.lab["check_memory"](480)
                self.assertIn(f"available={free} MiB minimum=480 MiB full_avg10={pressure}", log.getvalue())

    def test_emitted_controller_starts_only_offline_compact_and_clients_compile(self):
        with contextlib.redirect_stdout(io.StringIO()) as output:
            self.lab["emit"]()
        program = ast.parse(output.getvalue())
        launch = program.body.pop().value
        self.assertEqual(launch.func.id, "start")
        options = ast.literal_eval(launch.args[1])
        self.assertIn("-Xmx384m", options["runtime"])
        self.assertIn("-Xmx288m", options["connector"])
        controller = {}
        exec(compile(program, "controller", "exec"), controller)
        self.assertNotIn("followup", controller)
        for client in ("CONNECTOR_CLIENT", "READ_CLIENT"):
            compile(controller[client], client, "exec")
        worker = {}
        exec(controller["GUEST"], worker)
        self.assertEqual(worker["LIMITS"], {"runtime": (768, 1), "connector": (512, .25), "fixture_db": (224, .25)})
        for function in ("connector", "guest", "summarize", "locate", "read"):
            self.assertTrue(callable(worker[function]))
        for function in ("runtime_batch", "offline_embeddings", "fixture_vector", "run_load"):
            self.assertTrue(callable(controller[function]))

    def test_lower_caps_and_local_embeddings_cannot_be_swapped_for_a_paid_mode(self):
        entered = []
        def stop_at_worker(*args, **kwargs):
            self.assertEqual(kwargs, dict(trial_limit_mib=768, endurance=True))
            raise InterruptedError()
        drill = dict(prepare=lambda: ({}, {}, {}, {}), capacity=lambda w: None, token=lambda: "inert",
                     reader=lambda _: (), environment=lambda *_: (dict(OPENAI_API_KEY="fake"), {}),
                     search=lambda *_: contextlib.nullcontext(("local", None)), worker=stop_at_worker)
        def offline(_, token):
            entered.append(token)
            return contextlib.nullcontext()
        with patch.dict(self.lab["endurance"].__globals__, dict(check_memory=lambda _: 1024, offline_embeddings=offline)), \
                patch("tempfile.TemporaryDirectory", return_value=contextlib.nullcontext("/tmp")), \
                contextlib.redirect_stdout(io.StringIO()), self.assertRaises(InterruptedError):
            self.lab["endurance"](drill, {"runtime": "test"})
        self.assertEqual(entered, ["fake"])

    def test_controller_requires_complete_pulses_and_headroom(self):
        # Only the controller schedule uses the fake clock. This does not qualify a live run.
        clock = SimpleNamespace(now=0)
        def sleep(seconds):
            clock.now += seconds
        clock.monotonic = lambda: clock.now
        clock.sleep = sleep
        commands = []
        sample = {"roles": {k: {"working_mib": {"p99": 100}} for k in self.lab["LIMITS"]}}
        batch = [1] * 200
        run = self.lab["run_load"]
        args = ({"proof": lambda *_: None}, {}, "", {}, {}, None, lambda *a, **kw: None, {}, SimpleNamespace(poll=lambda: None))
        with patch.dict(run.__globals__, dict(time=clock, check_memory=lambda _: 900,
                        send=lambda _, cmd: commands.append(cmd), runtime_batch=lambda *_: [1]*200,
                        receive=lambda *_: sample if commands[-1] == "sample" else batch)), \
                contextlib.redirect_stdout(io.StringIO()):
            run(*args)
            self.assertEqual(clock.now, 86400)
            self.assertEqual(Counter(commands), {"sample": 27, 1: 48, 4: 48, 8: 48})
            for role, (limit, _) in self.lab["LIMITS"].items():
                sample["roles"][role]["working_mib"]["p99"] = limit * 0.8 + 1
                with self.assertRaisesRegex(RuntimeError, "headroom: " + role):
                    run(*args)
                sample["roles"][role]["working_mib"]["p99"] = 100
            batch.pop()
            with self.assertRaisesRegex(RuntimeError, "Incomplete batch"):
                run(*args)
