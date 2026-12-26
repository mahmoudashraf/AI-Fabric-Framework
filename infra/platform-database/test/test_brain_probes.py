"""Run the image's actual commands against a disposable, loopback-only health endpoint."""
import http.server
import json
import os
from pathlib import Path
import re
import subprocess
import threading
import unittest


ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "ai-infrastructure-module/ai-fabric-runtime"
CONNECTOR = ROOT / "ai-infrastructure-module/ai-infrastructure-generic-rest-connector"
RUNNER = ROOT / "ai-fabric-product/ai-fabric-vectorization-runner"
PAIRED = RUNTIME / "Dockerfile"


def probe(file, listener):
    text = file.read_text().replace(chr(92) + "\n", " ")
    command, = re.findall(r"^HEALTHCHECK .*?\sCMD (.+)$", text, flags=re.MULTILINE)
    # Route all ports to the test server, recording the intended port in the path.
    command = command.replace("http://127.0.0.1:", f"http://127.0.0.1:{listener}/")
    return json.loads(command) if command.startswith("[") else ["/bin/sh", "-c", command]


class Endpoint(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.server.paths.append(self.path)
        self.send_response(self.server.code)
        self.end_headers()
        self.wfile.write(b'{"status":"UP"}')


class HealthProbeTest(unittest.TestCase):
    def test_role_port_liveness_and_failure_detection(self):
        images = [(PAIRED, "", 8097), (PAIRED, "runtime", 8097), (PAIRED, "connector", 8082),
                  (PAIRED, "vectorization-runner", 8099), (RUNTIME/"deploy/railway/Dockerfile", "", 8097),
                  (CONNECTOR/"Dockerfile", "", 8082), (CONNECTOR/"deploy/railway/Dockerfile", "", 8082),
                  (RUNNER/"deploy/container/Dockerfile", "", 8099), (RUNNER/"deploy/railway/Dockerfile", "", 8099)]
        with http.server.HTTPServer(("127.0.0.1", 0), Endpoint) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                for file, role, port in images:
                    with self.subTest(file=file, role=role):
                        env = dict(PATH=os.environ["PATH"], http_proxy="http://127.0.0.1:1",
                                   PLATFORM_COOLIFY_SERVICE_ROLE=role)
                        command = probe(file, server.server_port)
                        for status in (200, 401, 503, 200):
                            server.code, server.paths = status, []
                            result = subprocess.run(command, env=env, capture_output=True, timeout=5)
                            self.assertEqual(result.returncode == 0, status == 200)
                            self.assertEqual(server.paths, [f"/{port}/actuator/health/liveness"])
                            self.assertEqual(result.stdout, b"")
            finally:
                server.shutdown()
                thread.join()

    def test_managed_trial_changes_only_frequency_and_retry_count(self):
        delta = json.loads((ROOT / "infra/platform-database/lab/coolify-probe-trial.json").read_text())
        for role in ("runtime", "connector"):
            seconds = delta.pop(role+"HealthCheckIntervalSeconds")
            retries = delta.pop(role+"HealthCheckRetries")
            self.assertEqual(seconds, 15)
            self.assertEqual(seconds * retries, 10 * 18)
            self.assertLessEqual((seconds+5) * retries, (10+5) * 18)
        self.assertEqual(delta, {})
