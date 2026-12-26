"""Emit the one-day compact trial. No provider relay, paid mode or serving mutations."""
import contextlib
import inspect
import json
import math
import os
from pathlib import Path
import runpy
import select
import shlex
import signal
import subprocess
import sys
import tempfile
import time
import traceback

DAY = 24 * 3600
LIMITS = {"runtime": (768, 1), "connector": (512, 0.25), "fixture_db": (224, 0.25)}


def check_memory(minimum):
    available = int(next(line.split()[1] for line in Path("/proc/meminfo").read_text().splitlines()
                         if line.startswith("MemAvailable:"))) // 1024
    full = next(row for row in Path("/proc/pressure/memory").read_text().splitlines() if row.startswith("full "))
    pressure = float(full.split()[1].split("=")[1])
    if available < minimum or pressure > 1:
        print(f"Memory guard: available={available} MiB minimum={minimum} MiB full_avg10={pressure}",
              file=sys.stderr, flush=True)
        raise RuntimeError("Memory pressure: stop the trial")
    return available


def check_sample(role, row):
    if ((row["ceiling"], row["cpus"]) != (LIMITS[role][0] * 1048576, LIMITS[role][1])
            or row["swap"] or row["kills"] or row["limit_hits"] != 0):
        raise RuntimeError("Trial limits or counters changed: " + role)


def guest(companion, options, client):
    # Hold the networkless connector only while the controller's pipe is alive.
    def healthy():
        return set(subprocess.check_output(["docker", "ps", "--no-trunc", "-q", "--filter", "health=healthy"],
                                           timeout=10, text=True).split())

    def send(result):
        print(json.dumps(result, separators=(",", ":")), file=sys.__stdout__, flush=True)

    name, runtime = companion
    db = subprocess.check_output(["docker", "inspect", "--format", "{{.Id}}", name+"-db"],
                                 timeout=10, text=True).strip()
    neighbors = healthy()
    if len(neighbors) < 4:
        raise RuntimeError("Missing healthy staging neighbors")
    with contextlib.redirect_stdout(sys.stderr), connector("compact-v1", options, False, True, True, companion) as pair:
        cid, query = pair
        ids = dict(runtime=runtime, connector=cid, fixture_db=db)
        groups = {role: locate(value) for role, value in ids.items()}
        rows = {role: [] for role in ids}
        deadline = time.monotonic() + 89000
        next_check, low = 0, check_memory(480)
        while time.monotonic() < deadline:
            low = min(low, check_memory(480))
            for role, (folder, _, _) in groups.items():
                row = read(folder)
                check_sample(role, row)
                rows[role].append(row)
            if time.monotonic() >= next_check:
                if not neighbors <= healthy() or any(locate(value) != groups[k] for k, value in ids.items()):
                    raise RuntimeError("A service changed during the trial")
                next_check = time.monotonic() + 30
            if len(rows["runtime"]) == 1:
                send({"ready": True, "neighbors": len(neighbors)})
            if not select.select([sys.stdin], [], [], 3)[0]:
                continue
            line = sys.stdin.readline()
            if not line:
                return
            command = json.loads(line)
            if command in (1, 4, 8):
                send(json.loads(query(client, command)))
            elif command == "sample":
                result = summarize(rows)
                send(dict(result, available_mib=low))
                rows = {role: values[-1:] for role, values in rows.items()}
                low = check_memory(480)
            else:
                raise ValueError("Invalid endurance command")
        raise TimeoutError("Guest session exceeded its bounds")


def receive(proc, timeout):
    if not select.select([proc.stdout], [], [], timeout)[0]:
        raise TimeoutError("Worker did not respond")
    line = proc.stdout.readline()
    if not line:
        raise RuntimeError("Worker monitor stopped")
    return json.loads(line)


def send(proc, command):
    proc.stdin.write(json.dumps(command).encode()+b"\n")
    proc.stdin.flush()


@contextlib.contextmanager
def pair_session(w, name, cid, options):
    code = GUEST + "\nguest(%r, %r, %r)" % ((name, cid), options, CONNECTOR_CLIENT)
    cmd = w["guest"]["ssh"]("python3 -IBu -c " + shlex.quote(code))
    with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        try:
            ready = receive(proc, 215)
            if not ready.get("ready"):
                raise RuntimeError("Connector failed")
            print("Paired with connector; healthy neighbors", ready["neighbors"])
            yield proc
        finally:
            with contextlib.suppress(BrokenPipeError):
                proc.stdin.close()
            try:
                proc.wait(timeout=85)
            except subprocess.TimeoutExpired:
                proc.terminate()
                raise
        if proc.returncode:
            raise RuntimeError("Connector exit failed")


def schedule():
    # Initial bursts, an uninterrupted 30-minute quiet sample, then one pair every ten minutes.
    yield 0, 1
    yield 0, 4
    yield 0, 8
    for step in range(4, 145):
        yield step * 600, (8, 1, 4)[step % 3]


def run_load(d, w, cid, env, data, api, call, ids, proc):
    started = time.monotonic()
    totals = {role: {width: [] for width in (1, 4, 8)} for role in ("runtime", "connector")}
    low = check_memory(512)

    def sample(phase):
        nonlocal low
        send(proc, "sample")
        rows = receive(proc, 20)
        print("Window", phase, "host_min_mib", low, json.dumps(rows, separators=(",", ":")))
        low = check_memory(512)
        for role, result in rows["roles"].items():
            if result["working_mib"]["p99"] > LIMITS[role][0] * 0.8:
                raise RuntimeError("Less than 20% headroom: " + role)

    def wait(until):
        nonlocal low
        while time.monotonic() < until:
            if proc.poll() is not None:
                raise RuntimeError("Companion stopped")
            low = min(low, check_memory(512))
            time.sleep(min(10, max(0, until-time.monotonic())))

    sample("initial_index")
    for index, (offset, width) in enumerate(schedule()):
        if index == 3:
            wait(time.monotonic()+1800)
            sample("quiet")
        wait(started + offset)
        send(proc, width)
        reads = runtime_batch(d, w, cid, env, ids, width)
        actions = receive(proc, 70)
        for role, values in (("runtime", reads), ("connector", actions)):
            if len(values) != 200:
                raise RuntimeError("Incomplete batch")
            totals[role][width].extend(values)
        print("Pulse", index+1, "elapsed_s", round(time.monotonic()-started), "width", width,
              "runtime/connector p95 ms", sorted(reads)[189], sorted(actions)[189])
        if index % 6 == 2 or offset == DAY:
            call("documents/sources", "documents:read", wrong=True, deny=True)
            d["proof"](call, data, api, ids, "index")
            sample("load")
    if time.monotonic() - started < DAY:
        raise RuntimeError("Endurance window incomplete")
    for role, by_width in totals.items():
        for width, times in by_width.items():
            times.sort()
            print("Final", role, width, len(times), "p95/p99 ms",
                  times[math.ceil(.95*len(times))-1], times[math.ceil(.99*len(times))-1])


def endurance(d, options):
    w, store, storage, data = d["prepare"]()
    d["capacity"](w)
    check_memory(960)
    key = d["token"]()
    env, files = d["environment"](w, data, storage, d["reader"](storage), key)
    env["JAVA_OPTS"] = options["runtime"]
    name = "cold-" + d["token"]()[:12]
    print("Isolated compact endurance", name, "offline embeddings only", LIMITS)
    with tempfile.TemporaryDirectory(dir="/run") as home:
        socket = Path(home)/"provider"
        with d["search"](store, data, name, key) as (ip, api), \
                offline_embeddings(socket, env["OPENAI_API_KEY"]), \
                d["worker"](w, name, env, files, ip, socket, trial_limit_mib=768, endurance=True) as cid, \
                pair_session(w, name, cid, options["connector"]) as proc:
            def report(phase, count):
                if phase == "indexing" and count == 1:
                    send(proc, 4)
                elif phase == "indexing" and count == 13:
                    d["need"](len(receive(proc, 70)) == 200, "Index overlap failed")
                    print("Verified connector reads during indexing")

            def load(call, ids):
                run_load(d, w, cid, env, data, api, call, ids, proc)

            d["exercise"]("index", w, cid, env, data, api, report, after_proof=load)
            health = w["vm"]("docker exec " + cid + " curl -qfsS --max-time 3 "
                             "http://127.0.0.1:8097/actuator/health/readiness")
            d["need"](json.loads(health)["status"] == "UP", "Runtime no longer ready")
    print("Endurance completed; trial removed. Review required before promotion.")


def start(script, options):
    def stop(*_):
        raise InterruptedError("Stop requested")
    signal.signal(signal.SIGTERM, stop)
    os.chdir(ROOT)
    drill = {"__file__": str(TOOLS/"staging-rebuild.py"), "__name__": "drill"}
    try:
        exec(compile(script, drill["__file__"], "exec"), drill)
        endurance(drill, options)
    except Exception as exc:
        print("Endurance stopped", type(exc).__name__,
              [(Path(f.filename).name, f.lineno) for f in traceback.extract_tb(exc.__traceback__)[-8:]])
        sys.exit(1)


def emit():
    here = Path(__file__).resolve()
    tools = here.parents[1]/"tools"
    fixture = here.parents[3]/"Platfrom/backend/src/test/resources/brain-jvm-profiles.json"
    options = json.loads(fixture.read_text())["compact-v1"]
    connector_lab = runpy.run_path(str(here.with_name("staging_connector_trial.py")))
    runtime_lab = runpy.run_path(str(here.with_name("staging_runtime_trial.py")))
    guest_src = "\n".join([
        "__name__='paired_guest'", (tools/"brain-footprint.py").read_text(),
        "import contextlib, os, secrets, select, sys, tempfile",
        "IMAGE = %r\nLIMITS = %r" % (connector_lab["IMAGE"], LIMITS),
        inspect.getsource(connector_lab["catalogue_route"]),
        inspect.getsource(connector_lab["connector"]), inspect.getsource(check_memory),
        inspect.getsource(check_sample), inspect.getsource(guest)])
    client = ("import json, sys, time\nfrom pathlib import Path\n"
              + inspect.getsource(connector_lab["exercise"]) + "\nexercise()")
    print(here.read_text().split("def emit():")[0])
    print("import hmac, http.server, re, socketserver, threading, zlib")
    print("ROOT = Path(%r)\nTOOLS = Path(%r)" % (str(runtime_lab["ROOT"]), str(runtime_lab["TOOLS"])))
    for function in ("fixture_vector", "offline_embeddings", "runtime_batch"):
        print(inspect.getsource(runtime_lab[function]))
    print("READ_CLIENT = %r" % (inspect.getsource(runtime_lab["read_batch"]) + "\nread_batch()"))
    print("GUEST = %r\nCONNECTOR_CLIENT = %r" % (guest_src, client))
    print("start(%r, %r)" % ((tools/"staging-rebuild.py").read_text(), options))


if __name__ == "__main__":
    if sys.argv[1:] != ["--emit"]:
        sys.exit("Usage: staging_endurance.py --emit")
    emit()
