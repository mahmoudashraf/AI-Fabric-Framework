"""No SSH, Docker or service access: verify the full generated staging program offline."""
import ast
import contextlib
import io
from pathlib import Path
import runpy
import sys
import unittest
from unittest.mock import patch


LAB = Path(__file__).resolve().parents[1]/"lab"
PROGRAM = LAB/"staging_connector_compare.py"


def emit(path, *args):
    with patch.object(sys, "argv", [str(path), "--emit", *args]), contextlib.redirect_stdout(io.StringIO()) as output:
        runpy.run_path(str(path), run_name="__main__")
    return ast.parse(output.getvalue())


class ConnectorComparisonTest(unittest.TestCase):
    def test_only_a_whole_successful_endurance_is_eligible(self):
        complete = runpy.run_path(str(PROGRAM))["completed"]
        lines = [f"Pulse {i} elapsed_s 42" for i in range(1, 145)]
        lines.extend(f"Final {role} {width} 9600 p95/p99 ms" for role in ("runtime", "connector")
                     for width in (1, 4, 8))
        lines.extend(["Removed temporary worker resources",
                      "Endurance completed; trial removed. Review required before promotion."])
        self.assertTrue(complete(lines))
        for missing in (0, 9, 143, 144, -2, -1):
            self.assertFalse(complete([line for line in lines if line != lines[missing]]))
        for unexpected in ("Pulse 144", "Final connector 4 9600", "Memory guard: available=0", "Endurance stopped"):
            self.assertFalse(complete(lines + [unexpected]))

    def test_emitted_controller_worker_and_loopback_client_compile_together(self):
        code = emit(PROGRAM, "a"*32, "/var/tmp/loom-connector-ab.trial", str(PROGRAM), str(__file__))
        launch = code.body.pop().value
        self.assertEqual(launch.func.id, "launch")
        exec(compile(code, "controller", "exec"), {})
        guest = ast.parse(ast.literal_eval(launch.args[-1]))
        compare = guest.body.pop().value
        self.assertEqual(compare.func.id, "compare")
        self.assertIn("-Xmx288m", ast.literal_eval(compare.args[0]))
        compile(ast.literal_eval(compare.args[1]), "loopback", "exec")
        scope = {}
        exec(compile(guest, "guest", "exec"), scope)
        route = scope["catalogue_route"]("test")
        self.assertEqual(route["connector"]["upstream"]["base-url"], "http://127.0.0.1:17991")
        self.assertTrue(route["connector"]["inbound-auth"]["api-key"]["enabled"])
        self.assertEqual(route["actions"], {"read_catalogue": {"method": "GET", "path": "/catalogue"}})
        self.assertTrue(callable(scope["connector"]))
        self.assertTrue(callable(scope["compare"]))

    def test_old_emitter_also_includes_the_shared_fixture(self):
        code = emit(LAB/"staging_connector_trial.py", "compact-v1", "--small")
        start = code.body.pop().value
        self.assertEqual(start.func.id, "trial")
        compile(ast.literal_eval(start.args[2]), "loopback", "exec")
        scope = {}
        exec(compile(code, "original", "exec"), scope)
        self.assertTrue(callable(scope["catalogue_route"]))
