"""Emit a disposable, network-isolated connector test for the one.com staging guest."""
import contextlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import time

IMAGE = "5e26674e8ca06aa34cfcc0fe53ff4aef824d881658093bc42b724df0e71ed1d8"


def exercise(port=8082, upstream_port=17991):
    import concurrent.futures
    from contextlib import closing
    import http.client
    import http.server
    import math
    import threading

    key, folder, extended, *pulse = json.load(sys.stdin)

    class Catalogue(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *args):
            pass

        def do_GET(self):
            if self.path != "/catalogue":
                return self.send_error(404)
            data = b'{"product":"trial-desk","price":119,"stock":23}'
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

    class Fixture(http.server.ThreadingHTTPServer):
        request_queue_size = 16

    server = Fixture(("127.0.0.1", upstream_port), Catalogue)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    health = "/actuator/health/readiness"
    action = "/actions/execute"

    def request(client, path, signed=True):
        headers = {"Content-Type": "application/json"}
        if signed:
            headers["X-AIFABRIC-API-KEY"] = key
        if path == health:
            client.request("GET", path)
        else:
            client.request("POST", path, '{"actionId":"read_catalogue","params":{}}', headers)
        response = client.getresponse()
        raw = response.read()
        if not signed and response.status in (401, 403):
            return
        if not signed or response.status != 200:
            raise RuntimeError(("Unexpected status", path, response.status))
        value = json.loads(raw)
        if path == health:
            if value.get("status") != "UP":
                raise RuntimeError("Not ready")
        elif not value.get("success") or value.get("data", {}).get("price") != 119:
            raise RuntimeError(("Read failed", value.get("errorCode")))

    def connection():
        return closing(http.client.HTTPConnection("127.0.0.1", port, timeout=5))

    def stats():
        if folder is None:
            return None  # Local process CPU is sampled by the parent, outside the client.
        return {k: int(v) for k, v in (line.split() for line in (Path(folder)/"cpu.stat").read_text().splitlines())}

    with connection() as client:
        request(client, action, False)
        for _ in range(12):
            request(client, action)

    batches = [(1, 48, action), (8, 20, health), (8, 20, action)] * 2
    if pulse:
        width, = pulse
        if width not in (1, 4, 8):
            raise ValueError("Unexpected concurrency")
        batches = [(width, 200 // width, action)]
    elif extended:
        # Rotate the order to separate warm-up from the level of concurrency.
        batches = [(width, 200 // width, action)
                   for order in ((1, 4, 8), (4, 8, 1), (8, 1, 4)) for width in order]
    totals = {}
    for width, count, path in batches:
        barrier = threading.Barrier(width, timeout=10)
        def batch(_):
            latencies = []
            with connection() as client:
                request(client, path)
                barrier.wait()
                for _ in range(count):
                    start = time.monotonic()
                    request(client, path)
                    latencies.append((time.monotonic() - start) * 1000)
            return latencies
        time.sleep(0.4)
        before = stats()
        with concurrent.futures.ThreadPoolExecutor(width) as executor:
            times = sorted(t for group in executor.map(batch, range(width)) for t in group)
        after = stats()
        if pulse:
            print(json.dumps(times))
            return
        totals.setdefault(width, []).extend(times)
        if folder is None:
            continue
        print(path, width, len(times), "p50/p95/p99 ms",
              [round(times[math.ceil(p*len(times))-1], 2) for p in (0.5, 0.95, 0.99)],
              "CPU ms incl warmup", (after["usage_usec"]-before["usage_usec"])/1000,
              "throttled/periods", after["nr_throttled"]-before["nr_throttled"],
              after["nr_periods"]-before["nr_periods"], flush=True)
    if extended:
        for width, times in totals.items():
            times.sort()
            print("All reads", width, len(times), "p50/p95/p99 ms",
                  [round(times[math.ceil(p*len(times))-1], 2) for p in (0.5, 0.95, 0.99)], flush=True)


def catalogue_route(key, port=17991):
    return {
        "connector": {"inbound-auth": {"api-key": {"enabled": True, "value": key}},
                      "upstream": {"base-url": f"http://127.0.0.1:{port}"}},
        "actions": {"read_catalogue": {"method": "GET", "path": "/catalogue"}},
    }


@contextlib.contextmanager
def connector(profile, options, half_cpu, extended, small, companion=None, package=None):
    def docker(*args, **kwargs):
        return subprocess.check_output(["docker", *args], text=True, timeout=25, **kwargs).strip()

    if os.uname().nodename != "loomai-stage-worker" or os.getenv("DOCKER_HOST") or os.getenv("DOCKER_CONTEXT"):
        raise RuntimeError("Not the staging worker")
    if small and (profile != "compact-v1" or half_cpu or not extended):
        raise ValueError("Lower limits require a matched compact load trial")
    # The paired run starts its own runtime first. Reject other recovery containers.
    expected = set()
    if companion is not None:
        name, cid = companion
        if not small or not name.startswith("cold-") or docker("inspect", "-f", "{{.Id}}", name) != cid:
            raise RuntimeError("Unexpected companion")
        expected = {name, name+"-db"}
    if int(next(line.split()[1] for line in Path("/proc/meminfo").read_text().splitlines()
                if line.startswith("MemAvailable:"))) < (850 if expected else 1250)*1024:
        raise RuntimeError("Insufficient staging guest memory")
    if (set(docker("ps", "--format", "{{.Names}}", "--filter", "name=cold-").split()) != expected
            or docker("ps", "-q", "--filter", "name=compact-read-")):
        raise RuntimeError("Recovery in progress")
    cores = 0.5 if half_cpu else 0.25
    limit = 512 if small else 768
    overlay = []
    if package is not None:
        if companion or not small or not package.is_file() or package.is_symlink():
            raise ValueError("Package trials require an isolated compact run")
        overlay = ["--user=10002:0", "--read-only", "--tmpfs=/tmp:rw,nosuid,nodev,size=32m,mode=1777",
                   "--cap-drop=ALL", "--security-opt=no-new-privileges", "--pids-limit=128",
                   "--label=loomai.lab=connector-compare",
                   "--mount", f"type=bind,src={package},dst=/app/connector.jar,readonly"]
    key = secrets.token_hex(32)
    with tempfile.TemporaryDirectory(dir="/dev/shm") as temp:
        route = Path(temp) / "trial.yml"
        route.write_text(json.dumps(catalogue_route(key)))
        route.chmod(0o444)
        start = time.monotonic()
        cid = docker("run", "-d", "--pull=never", "--network=none", "--restart=no",
                     "--name", "compact-read-" + secrets.token_hex(5), "--cpus=" + str(cores),
                     f"--memory={limit}m", *([f"--memory-swap={limit}m"] if extended else []),
                     "--env", "PLATFORM_COOLIFY_SERVICE_ROLE=connector", "--env", "JAVA_OPTS=" + options,
                     "--env", "REST_CONNECTOR_ROUTING_CONFIG_LOCATION=file:/trial.yml",
                     "--mount", f"type=bind,src={route},dst=/trial.yml,readonly", *overlay, "sha256:" + IMAGE)
        try:
            while time.monotonic() - start < 180:
                pid = docker("inspect", "--format", "{{.State.Pid}}", cid)
                if int(pid) <= 1:
                    raise RuntimeError("Connector failed to start")
                if subprocess.run(["sudo", "-n", "nsenter", "-t", pid, "-n", "curl", "-qfs",
                                   "--max-time", "2", "http://127.0.0.1:8082/actuator/health/readiness"],
                                  stdout=subprocess.DEVNULL).returncode == 0:
                    break
                time.sleep(1)
            else:
                raise TimeoutError("Connector not ready")
            group = Path(f"/proc/{pid}/cgroup").read_text().strip().removeprefix("0::/")
            folder = Path("/sys/fs/cgroup") / group
            if cid not in folder.name:
                raise RuntimeError("Wrong cgroup")
            quota, period = map(int, (folder/"cpu.max").read_text().split())
            if quota / period != cores or int((folder/"memory.max").read_text()) != limit * 1024 * 1024:
                raise RuntimeError("Unexpected connector limits")
            stats = dict(row.split() for row in (folder/"cpu.stat").read_text().splitlines())
            print(profile, "cores", cores, "limit MiB", limit, "ready seconds", round(time.monotonic()-start, 2),
                  "CPU seconds", int(stats["usage_usec"])/1e6, flush=True)
            def read(client, *pulse):
                return subprocess.run(["sudo", "-n", "nsenter", "-t", pid, "-n", "--setuid", str(os.getuid()),
                                       "--setgid", str(os.getgid()), "python3", "-IBu", "-c", client],
                                      input=json.dumps([key, str(folder), extended, *pulse]), text=True,
                                      stdout=subprocess.PIPE if pulse else None, check=True,
                                      timeout=65 if pulse else 480 if extended else 100).stdout
            yield cid, read
            events = dict(row.split() for row in (folder/"memory.events").read_text().splitlines())
            peak = int((folder/"memory.peak").read_text()) / 1048576
            print("Peak MiB", round(peak, 1), "events", events)
            if small and peak > limit * 0.8:
                raise RuntimeError("Insufficient connector headroom")
            if any(int(events[k]) for k in ("max", "oom", "oom_kill")) or int((folder/"memory.swap.current").read_text()):
                raise RuntimeError("Memory limit exceeded")
        finally:
            docker("rm", "-fv", cid)


def trial(profile, options, client, half_cpu=False, extended=False, small=False):
    with connector(profile, options, half_cpu, extended, small) as (_, read):
        read(client)


if __name__ == "__main__":
    import inspect
    if (len(sys.argv) < 3 or sys.argv[1] != "--emit" or sys.argv[2] not in ("standard", "idle-v1", "compact-v1")
            or sys.argv[3:] not in ([], ["--half-cpu"], ["--extended"], ["--small"])
            or ("--small" in sys.argv and sys.argv[2] != "compact-v1")):
        sys.exit("Usage: staging_connector_trial.py --emit standard|idle-v1|compact-v1 [--half-cpu|--extended|--small]")
    here = Path(__file__).resolve()
    fixture = here.parents[3] / "Platfrom/backend/src/test/resources/brain-jvm-profiles.json"
    profile = sys.argv[2]
    options = json.loads(fixture.read_text())[profile]["connector"]
    client = "import json, sys, time\nfrom pathlib import Path\n" + inspect.getsource(exercise) + "\nexercise()"
    print(here.read_text().split("def exercise(")[0])
    print(inspect.getsource(catalogue_route))
    print(inspect.getsource(connector))
    print(inspect.getsource(trial))
    small = "--small" in sys.argv
    print("trial(%r, %r, %r, %r, %r, %r)" % (profile, options, client, "--half-cpu" in sys.argv,
                                              small or "--extended" in sys.argv, small))
