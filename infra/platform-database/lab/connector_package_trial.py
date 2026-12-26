"""Compare two packaged standalone connectors locally using the offline staging workload."""
import http.client
import inspect
import json
import os
from pathlib import Path
import runpy
import secrets
import socket
import statistics
import subprocess
import sys
import tempfile
import time


HERE = Path(__file__).resolve()
LAB = runpy.run_path(str(HERE.with_name("staging_connector_trial.py")))
FLAGS = json.loads((HERE.parents[3] / "Platfrom/backend/src/test/resources/brain-jvm-profiles.json")
                   .read_text())["compact-v1"]["connector"].split()


def port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def sample(pid):
    rss, cpu = subprocess.check_output(["ps", "-p", str(pid), "-o", "rss=", "-o", "time="],
                                       text=True).split()
    seconds = 0
    for field in cpu.split(":"):
        seconds = seconds * 60 + float(field)
    return seconds, int(rss) / 1024


def run(jar):
    api, upstream = port(), port()
    if api == upstream:
        raise ValueError("Need separate loopback ports")
    with tempfile.TemporaryDirectory() as directory:
        key = secrets.token_hex(32)
        route = Path(directory) / "trial.yml"
        route.write_text(json.dumps(LAB["catalogue_route"](key, upstream)))
        env = dict(PATH=os.environ["PATH"], HOME=directory, SERVER_ADDRESS="127.0.0.1", PORT=str(api),
                   REST_CONNECTOR_ROUTING_CONFIG_LOCATION=route.as_uri())
        started = time.monotonic()
        with tempfile.TemporaryFile(mode="w+") as log, subprocess.Popen(
            ["java", *FLAGS, "-jar", str(jar.resolve())], cwd=directory, env=env,
            stdout=log, stderr=subprocess.STDOUT
        ) as proc:
            try:
                while True:
                    if proc.poll() is not None or time.monotonic() - started > 90:
                        log.seek(0)
                        raise RuntimeError("Startup failed: " + log.read()[-1200:].replace(key, "[redacted]"))
                    client = http.client.HTTPConnection("127.0.0.1", api, timeout=2)
                    try:
                        client.request("GET", "/actuator/health/readiness")
                        response = client.getresponse()
                        if response.status == 200 and json.loads(response.read())["status"] == "UP":
                            break
                    except OSError:
                        pass
                    finally:
                        client.close()
                    time.sleep(0.1)
                ready = time.monotonic() - started
                boot, cold = sample(proc.pid)
                code = "import json,sys,time\n" + inspect.getsource(LAB["exercise"]) + f"\nexercise({api},{upstream})"
                result = subprocess.run([sys.executable, "-IB", "-c", code], text=True, check=True, env=env,
                                        input=json.dumps([key, None, True]), stdout=subprocess.PIPE, timeout=240)
                hot, _ = sample(proc.pid)
                idle = []
                for _ in range(10):
                    time.sleep(1)
                    end, rss = sample(proc.pid)
                    idle.append(rss)
                print(json.dumps(dict(package=jar.name, ready_s=ready, boot_cpu_s=boot, cold_mib=cold,
                                      reads_cpu_s=hot-boot, idle_cpu_s=end-hot, warm_mib=statistics.median(idle),
                                      batches=result.stdout.splitlines())), flush=True)
            finally:
                proc.terminate()
                try:
                    proc.wait(10)
                except subprocess.TimeoutExpired:
                    proc.kill()


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: connector_package_trial.py baseline.jar candidate.jar")
    for index in (1, 2, 2, 1, 1, 2):
        run(Path(sys.argv[index]))
