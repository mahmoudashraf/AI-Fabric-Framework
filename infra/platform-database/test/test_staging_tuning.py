"""Offline guard checks for the two staging probes."""
import contextlib
import http.client
import io
import json
import os
from pathlib import Path
import runpy
import socket
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

LAB = Path(__file__).resolve().parents[1] / "lab"
RUNTIME = LAB / "staging_runtime_trial.py"
CONNECTOR = LAB / "staging_connector_trial.py"


class StagingTuningTest(unittest.TestCase):
    def test_only_known_profiles_can_be_emitted(self):
        for script in (RUNTIME, CONNECTOR):
            with patch.object(sys, "argv", [str(script), "--emit", "-Xmx6g"]), self.assertRaises(SystemExit):
                runpy.run_path(str(script), run_name="__main__")
            extra = "--extended" if script == CONNECTOR else "--resources"
            with patch.object(sys, "argv", [str(script), "--emit", "standard", "--small"]), self.assertRaises(SystemExit):
                runpy.run_path(str(script), run_name="__main__")
            for args in (["standard"], ["idle-v1"], ["compact-v1"], ["compact-v1", extra], ["compact-v1", "--small"]):
                buffer = io.StringIO()
                with patch.object(sys, "argv", [str(script), "--emit", *args]), contextlib.redirect_stdout(buffer):
                    runpy.run_path(str(script), run_name="__main__")
                compile(buffer.getvalue(), script.name, "exec")
                self.assertIn(args[0], buffer.getvalue())

    def test_resource_trials_select_expected_limits_without_provider_credentials(self):
        harness = runpy.run_path(str(RUNTIME))
        with self.assertRaises(ValueError):
            harness["trial"]({}, "", "standard", "", "small")
        for mode, limit in (("resources", 1024), ("small", 768)):
            with tempfile.TemporaryDirectory() as folder, contextlib.ExitStack() as stack:
                calls = []
                def worker(*args, trial_limit_mib):
                    calls.append(trial_limit_mib)
                    return contextlib.nullcontext("cid")
                def noop(*args, **kwargs):
                    pass
                d = dict(prepare=lambda: ({"vm": lambda _: '{"status":"UP"}'}, None, None, None),
                         capacity=noop, need=self.assertTrue, M=dict(CONSOLE_LIMIT=111380200, LEDGER=RUNTIME),
                         token=lambda: "test", environment=lambda *_: (dict(OPENAI_API_KEY="local"), {}),
                         reader=noop, search=lambda *_: contextlib.nullcontext(("ip", "api")),
                         worker=worker, exercise=lambda kind, *a, **k: self.assertEqual(kind, "index"))
                stack.enter_context(patch.dict(harness["trial"].__globals__, {
                    "measurements": lambda *a: contextlib.nullcontext(noop),
                    "offline_embeddings": lambda *_: contextlib.nullcontext()}))
                stack.enter_context(patch("time.sleep"))
                stack.enter_context(patch("tempfile.TemporaryDirectory", return_value=contextlib.nullcontext(folder)))
                stack.enter_context(contextlib.redirect_stdout(io.StringIO()))
                harness["trial"](d, "", "compact-v1", "", mode)
                self.assertEqual(calls, [limit])

    def test_offline_provider_accepts_only_scoped_embedding_requests(self):
        serve = runpy.run_path(str(RUNTIME))["offline_embeddings"]
        with tempfile.TemporaryDirectory() as td, serve(Path(td)/"local", "trial"):
            def send(path, token):
                with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as conn:
                    conn.settimeout(3)
                    conn.connect(td + "/local")
                    client = http.client.HTTPConnection("localhost")
                    client.sock = conn
                    body = json.dumps(dict(model="test", input=["one", "two", "one"]))
                    client.request("POST", path, body, {"Authorization": "Bearer " + token})
                    response = client.getresponse()
                    return response.status, response.read()
            self.assertEqual(send("/v1/chat/completions", "trial")[0], 403)
            self.assertEqual(send("/v1/embeddings", "wrong")[0], 403)
            status, raw = send("/v1/embeddings", "trial")
            self.assertEqual(status, 200)
            first, second, third = (item["embedding"] for item in json.loads(raw)["data"])
            self.assertEqual(len(first), 1024)
            self.assertEqual(first, third)
            self.assertNotEqual(first, second)

    def test_indexing_answer_needs_a_successful_read_and_the_expected_guide(self):
        followup = runpy.run_path(str(RUNTIME))["followup"]
        ids = {"07-document-knowledge-and-indexing.txt": "the-reviewed-source"}
        answer = dict(success=True, answer="Verify indexing", sources=["the-reviewed-source"])
        with contextlib.redirect_stdout(io.StringIO()):
            followup(lambda *a, **kw: answer, ids)
            for wrong in (dict(success=False), dict(actions=["write"]), dict(sources=["unrelated"]), dict(answer="")):
                with self.assertRaises(RuntimeError):
                    followup(lambda *a, **kw: {**answer, **wrong}, ids)

    def test_embedded_worker_monitor_runs_in_a_separate_process_and_rejects_limit_hits(self):
        observe = runpy.run_path(str(RUNTIME))["measurements"]
        worker = {"guest": {"ssh": lambda command: ["sh", "-c", command]}}
        sample = """
import json
def locate(_): return "folder", 12, 34
def mib(n): return n
def read(_): return dict(usage=5, working=12)
def summarize(_): return {"roles": {"runtime": dict(cpu_limit=1, memory_limit_mib=1024,
    seconds=1, cpu_seconds=0.25, working_mib={}, throttled_periods=0, periods=10,
    limit_hits=HITS, oom_kills=0, swap_high_mib=0)}}
"""
        with contextlib.redirect_stdout(io.StringIO()) as output:
            with observe(worker, "fake", sample.replace("HITS", "0")) as phase:
                phase("concurrency")
            self.assertIn("concurrency", output.getvalue())
            with self.assertRaisesRegex(RuntimeError, "envelope"), observe(worker, "fake", sample.replace("HITS", "1")):
                pass

    def test_no_connector_launch_during_runtime_rehearsal(self):
        connector = runpy.run_path(str(CONNECTOR))
        with patch.object(os, "uname") as host, patch.dict(os.environ, {}, clear=True), \
                patch.object(Path, "read_text", return_value="MemAvailable: 2048000 kB"), \
                patch.object(subprocess, "check_output", return_value="running-drill") as command, \
                self.assertRaisesRegex(RuntimeError, "Recovery in progress"):
            host.return_value.nodename = "loomai-stage-worker"
            connector["trial"]("standard", "", "")
        self.assertEqual(command.call_count, 1)
        self.assertEqual(command.call_args.args[0][1], "ps")

    def test_no_connector_launch_outside_staging_or_via_remote_docker(self):
        connector = runpy.run_path(str(CONNECTOR))
        for hostname, env in (("other", {}), ("loomai-stage-worker", {"DOCKER_HOST": "tcp://other"}),
                              ("loomai-stage-worker", {"DOCKER_CONTEXT": "other"})):
            with patch.object(os, "uname") as host, patch.dict(os.environ, env, clear=True), \
                    patch.object(subprocess, "check_output") as command, \
                    self.assertRaisesRegex(RuntimeError, "Not the staging worker"):
                host.return_value.nodename = hostname
                connector["trial"]("compact-v1", "", "", True)
            command.assert_not_called()
