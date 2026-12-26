"""Private staging-only Support trial. Run from a reviewed checkout via --emit. No traffic switch."""
import contextlib
import hmac
import http.server
import inspect
import json
import math
import os
from pathlib import Path
import re
import shlex
import socketserver
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import zlib

ROOT = Path("/etc/loomai/staging-candidate")
TOOLS = ROOT / "control-1083/tools"


def fixture_vector(text):
    # Deterministic token buckets exercise serialization and the full vector write/read path.
    # This is not a replacement for an embedding model or a relevance benchmark.
    values = [0.0] * 1024
    for term in re.findall(r"[a-z0-9]{3,}", text.lower()):
        values[zlib.crc32(term.encode()) % len(values)] += 1
    scale = math.sqrt(sum(v*v for v in values)) or 1
    return [v / scale for v in values]


@contextlib.contextmanager
def offline_embeddings(socket, token):
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size <= 150000:
                return self.send_error(400)
            raw = self.rfile.read(size)
            if self.path != "/v1/embeddings" or not hmac.compare_digest(
                    self.headers.get("Authorization", ""), "Bearer " + token):
                return self.send_error(403)
            body = json.loads(raw)
            texts = body["input"] if isinstance(body["input"], list) else [body["input"]]
            data = [dict(index=i, object="embedding", embedding=fixture_vector(text))
                    for i, text in enumerate(texts)]
            response = json.dumps(dict(object="list", model=body["model"], data=data,
                                       usage=dict(prompt_tokens=0, total_tokens=0))).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(response)))
            self.end_headers()
            self.wfile.write(response)

    class Server(socketserver.ThreadingUnixStreamServer):
        request_queue_size = 16

        def get_request(self):
            connection, _ = super().get_request()
            connection.settimeout(15)
            return connection, ("local", 0)

    with Server(str(socket), Handler) as server:
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield
        finally:
            server.shutdown()
            thread.join()


def read_batch():
    # Runs inside only the disposable runtime network. No credentials on the command line.
    import http.client
    import concurrent.futures
    import threading
    import time
    import json
    import sys
    request = json.load(sys.stdin)
    width = len(request["headers"])
    active = set(request["active"])
    start = threading.Barrier(width, timeout=10)

    def read(headers):
        client = http.client.HTTPConnection("127.0.0.1", 8097, timeout=15)
        samples = []
        try:
            start.wait()
            for i in range(200 // width):
                t = time.monotonic()
                if i % 5 == 0:
                    client.request("POST", "/api/documents/retrieval-proof", request["query"], headers)
                else:
                    client.request("GET", "/api/documents/sources", headers=headers)
                response = client.getresponse()
                body = response.read()
                samples.append(round((time.monotonic() - t) * 1000, 2))
                if response.status != 200:
                    raise RuntimeError("Read HTTP " + str(response.status))
                payload = json.loads(body)
                if i % 5 == 0:
                    sources = {item["sourceId"] for item in payload["evidence"]}
                    if not sources or not sources <= active:
                        raise RuntimeError("Unexpected retrieval scope")
                elif {row["sourceId"] for row in payload if row["status"] == "ACTIVE"} != active:
                    raise RuntimeError("Active document set changed")
        finally:
            client.close()
        return samples

    with concurrent.futures.ThreadPoolExecutor(width) as pool:
        print(json.dumps([v for batch in pool.map(read, request["headers"]) for v in batch]))


def runtime_batch(d, w, cid, env, ids, width):
    d["need"](width in (1, 4, 8), "Unexpected concurrency")
    pid = w["vm"]("docker inspect --format '{{.State.Pid}}' " + cid)
    d["need"](pid.isdigit() and int(pid) > 1, "Runtime offline")
    cmd = w["guest"]["ssh"]("sudo -n nsenter -t " + pid + " -n --setuid $(id -u) --setgid $(id -g) "
                            "python3 -IBu -c " + shlex.quote(READ_CLIENT))
    query = json.dumps(dict(query="How do TXT and CNAME work for standalone Engage domains?", limit=5))
    headers = []
    for i in range(width):
        raw = d["private"](env, "documents:read", "trial-" + str(i))
        item = dict(line.split(": ", 1) for line in raw.decode().splitlines())
        item["Content-Type"] = "application/json"
        headers.append(item)
    payload = d["pack"](dict(query=query, active=list(ids.values()), headers=headers))
    times = json.loads(d["run"](*cmd, data=payload, timeout=65))
    d["need"](len(times) == 200, "Incomplete batch")
    return times


def concurrent_reads(d, w, cid, env, ids):
    totals = {1: [], 4: [], 8: []}
    for order in ((1, 4, 8), (4, 8, 1), (8, 1, 4)):
        for width in order:
            times = runtime_batch(d, w, cid, env, ids, width)
            totals[width].extend(times)
            print("Clients", width, "requests", len(times), "p95 ms", sorted(times)[189])
        time.sleep(10)
    for width, samples in totals.items():
        samples.sort()
        print("Clients", width, "requests", len(samples), "p50/p95/p99 ms",
              [samples[math.ceil(len(samples)*p)-1] for p in (0.5, 0.95, 0.99)])


def followup(call, ids):
    guide = "07-document-knowledge-and-indexing.txt"
    question = "Does uploading a knowledge document alone make it searchable? How do I verify indexing?"
    result = call("chat/me/conversations/index-help-01/messages", "chat:messages chat:query",
                  dict(query=question), subject="index-help")
    citations = json.dumps([result.get("sources"), result.get("ragResponse")])
    cited = guide in citations or ids[guide] in citations
    print("Indexing help: expected citation", cited, "actions", len(result.get("actions", [])))
    if not (result.get("success") and not result.get("actions") and cited
            and "index" in (result.get("answer") or "").lower()):
        raise RuntimeError("Review indexing help")


@contextlib.contextmanager
def measurements(w, cid, sampler, limit=1024):
    # Take samples on the worker rather than paying a new SSH handshake for each one.
    code = "__name__ = 'sampler'\n" + sampler + """
import select
import sys

folder, pid, inode = locate(sys.argv[1])
rows = [read(folder)]
phases = {}
phase, offset = "index", 0
print(json.dumps({"ready_cpu_s": rows[0]["usage"]/1e6, "ready_mib": mib(rows[0]["working"])}), flush=True)
while True:
    boundary = select.select([sys.stdin], [], [], 1)[0]
    rows.append(read(folder))
    if boundary:
        phases[phase] = summarize({"runtime": rows[offset:]})["roles"]["runtime"]
        phase, offset = sys.stdin.readline().strip(), len(rows)-1
        if not phase:
            break
    if len(rows) > 1200:
        raise TimeoutError()
if locate(sys.argv[1]) != (folder, pid, inode):
    raise RuntimeError("Worker changed")
print(json.dumps([summarize({"runtime": rows})["roles"]["runtime"], phases]))
"""
    cmd = "python3 -IBu -c " + shlex.quote(code) + " " + cid
    with subprocess.Popen(w["guest"]["ssh"](cmd), stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          text=True) as proc:
        try:
            print("Ready", json.loads(proc.stdout.readline()))
            def phase(label):
                proc.stdin.write(label + "\n")
                proc.stdin.flush()
            yield phase
        finally:
            out, _ = proc.communicate(timeout=20)
        result, phases = json.loads(out)
        print("Runtime", result)
        for label, sample in phases.items():
            print(label, sample["seconds"], "seconds", sample["cpu_seconds"], "CPU-s",
                  "working MiB", sample["working_mib"], "throttled", sample["throttled_periods"], sample["periods"])
        if (proc.returncode or result["oom_kills"] or result["limit_hits"] != 0 or result["swap_high_mib"]
                or result["memory_limit_mib"] != limit or result["cpu_limit"] != 1):
            raise RuntimeError("Runtime envelope failed")
        if limit == 768 and result["working_mib"]["p99"] > limit * 0.8:
            raise RuntimeError("Insufficient runtime headroom")


def trial(d, sampler, profile, options, mode):
    if mode not in ("answer", "resources", "small") or (mode == "small" and profile != "compact-v1"):
        raise ValueError("Unexpected runtime trial")
    resources = mode != "answer"
    limit = 768 if mode == "small" else 1024
    w, store, storage, data = d["prepare"]()
    d["capacity"](w)
    meter = d["M"]
    d["need"](meter["CONSOLE_LIMIT"] == 111380200 and meter["LEDGER"].is_file(), "Unexpected meter")
    vector_key = d["token"]()
    env, files = d["environment"](w, data, storage, d["reader"](storage), vector_key)
    env["JAVA_OPTS"] = options
    name = "cold-" + d["token"]()[:12]
    print("Staging trial", name, profile, mode, "limit MiB", limit)
    start = time.monotonic()

    def report(phase, count):
        print("Elapsed", round(time.monotonic() - start, 2), phase, count)

    with tempfile.TemporaryDirectory(dir="/run") as home:
        socket = Path(home) / "provider"
        provider = (offline_embeddings(socket, env["OPENAI_API_KEY"]) if resources else
                    meter["serve"](socket, d["R"]["seal"]["read_services"]()["OPENAI_API_KEY"], env["OPENAI_API_KEY"]))
        with d["search"](store, data, name, vector_key) as (ip, api), \
                provider, \
                d["worker"](w, name, env, files, ip, socket, trial_limit_mib=limit) as cid, \
                measurements(w, cid, sampler, limit) as phase:
            report("ready", 0)
            if resources:
                def load(_call, ids):
                    phase("reads")
                    concurrent_reads(d, w, cid, env, ids)
                d["exercise"]("index", w, cid, env, data, api, report, after_proof=load)
                phase("idle")
                report("cooldown", 120)
                time.sleep(120)
            else:
                d["exercise"]("answer", w, cid, env, data, api, report, after_proof=followup)
                report("answered", 2)
                time.sleep(15)
            health = w["vm"]("docker exec " + cid + " curl -qfsS --max-time 3 "
                             "http://127.0.0.1:8097/actuator/health/readiness")
            d["need"](json.loads(health)["status"] == "UP", "Not ready after workload")
    print("Staging trial complete")


def execute(profile, options, drill, sampler, mode):
    os.chdir(ROOT)
    d = {"__file__": str(TOOLS / "staging-rebuild.py"), "__name__": "drill"}
    try:
        exec(compile(drill, d["__file__"], "exec"), d)
        trial(d, sampler, profile, options, mode)
    except Exception as error:
        print(type(error).__name__, [(Path(f.filename).name, f.lineno)
                                    for f in traceback.extract_tb(error.__traceback__)[-7:]])
        sys.exit(1)


if __name__ == "__main__":
    if (len(sys.argv) < 3 or sys.argv[1] != "--emit" or sys.argv[2] not in ("standard", "idle-v1", "compact-v1")
            or sys.argv[3:] not in ([], ["--resources"], ["--small"])
            or ("--small" in sys.argv and sys.argv[2] != "compact-v1")):
        sys.exit("Usage: staging_runtime_trial.py --emit standard|idle-v1|compact-v1 [--resources|--small]")
    here = Path(__file__).resolve()
    tools = here.parents[1] / "tools"
    fixture = here.parents[3] / "Platfrom/backend/src/test/resources/brain-jvm-profiles.json"
    profile = sys.argv[2]
    options = json.loads(fixture.read_text())[profile]["runtime"]
    print(here.read_text().split('if __name__ == "__main__":')[0])
    print("READ_CLIENT = %r" % (inspect.getsource(read_batch) + "\nread_batch()"))
    mode = sys.argv[3][2:] if sys.argv[3:] else "answer"
    print("execute(%r, %r, %r, %r, %r)" % (profile, options, (tools / "staging-rebuild.py").read_text(),
                                         (tools / "brain-footprint.py").read_text(), mode))
