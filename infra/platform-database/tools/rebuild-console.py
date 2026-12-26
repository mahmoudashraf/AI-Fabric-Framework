"""Private staging operator API. Pinned SSH only. No commands or secrets from the browser."""
from contextlib import contextmanager, redirect_stdout
import fcntl
import json
import os
from pathlib import Path
import re
import runpy
import secrets
import subprocess
import sys
import time

SCRIPT = Path(__file__).resolve()
B = runpy.run_path(str(SCRIPT.with_name("staging-rebuild.py")))
need = B["need"]
ROOT = B["ROOT"]
STATE = ROOT / ".rebuild-console"
UNIT = "loomai-support-rebuild"


def put(name, value):
    tmp = STATE / (name + ".tmp")
    with tmp.open("w") as f:
        json.dump(value, f)
        f.flush()
        os.fsync(f.fileno())
    tmp.replace(STATE / name)


def read(name):
    path = STATE / name
    return json.loads(path.read_bytes()) if path.exists() else {}


@contextmanager
def lock():
    with (STATE / "lock").open("a") as f:
        fcntl.flock(f, fcntl.LOCK_EX)
        yield


def plan(prepared):
    w, _, _, data = prepared
    B["capacity"](w)
    meter = B["M"]
    used = meter["record"](0)
    need(meter["CONSOLE_BASE"] <= used < meter["CONSOLE_LIMIT"], "Meter not available")
    version = data["version"]
    digest = B["sha"](json.dumps(data, sort_keys=True).encode())
    return dict(deploymentId=B["DEP"], targetProfileId=B["TARGET"], releaseId=B["REL"],
                version=version["version_label"], environment="staging", destination="one.com private worker",
                documents=sorted(data["labels"]), fingerprint=digest, mode="isolated",
                remainingNanoUsd=meter["CONSOLE_LIMIT"] - used)


def start(key):
    subprocess.run(["systemd-run", "--quiet", "--collect", "--unit="+UNIT, "--working-directory="+str(ROOT),
                    "--property=UMask=0077", "--property=StandardOutput=null", "--property=StandardError=null",
                    "/usr/bin/python3", "-IB", str(SCRIPT), "worker", key], check=True, timeout=12)


def request(body):
    need(body.get("deploymentId") == B["DEP"] and body.get("targetProfileId") == B["TARGET"],
         "Unapproved release")
    action = body["action"]
    need(set(body) == {"action", "deploymentId", "targetProfileId"} |
         ({"operationId"} if action == "start" else set()), "Unexpected fields")
    if action == "status":
        return read("latest")
    if action == "preview":
        result = plan(B["prepare"]())
        with lock():
            result.update(operationId=secrets.token_hex(16), expires=int(time.time())+300)
            put("preview", result)
        return result
    need(action == "start" and re.fullmatch("[a-f0-9]{32}", body["operationId"]), "Invalid request")
    key = body["operationId"]
    with lock():
        previous = read("latest")
        if previous.get("operationId") == key:
            return previous
        need(previous.get("phase") in (None, "verified", "failed"), "Already running")
        reviewed = read("preview")
        need(reviewed.get("operationId") == key and reviewed["expires"] > time.time(), "Expired review")
        job = dict(reviewed, phase="queued", indexed=0, started=int(time.time()))
        put("latest", job)
        put("preview", {})
        try:
            start(key)
        except Exception:
            # An uncertain launch must not permit a second worker.
            job.update(phase="unknown")
            put("latest", job)
            raise
        return job


def execute(key):
    with lock():
        job = read("latest")
        need(job.get("operationId") == key and job["phase"] == "queued", "Wrong operation")
        job.update(phase="validating")
        put("latest", job)

    def progress(phase, indexed):
        job.update(phase=phase, indexed=indexed)
        put("latest", job)

    try:
        prepared = B["prepare"]()
        now = plan(prepared)
        need(job["expires"] > time.time() and all(job[k] == v for k,v in now.items()), "Changed plan")
        B["main"]("answer", prepared, progress)
        need(plan(B["prepare"]())["fingerprint"] == job["fingerprint"], "Changed release")
        job.update(phase="verified", citation="06-engage-custom-domains.txt")
    except Exception as exc:
        job.update(failedAt=job["phase"], phase="failed", reason=type(exc).__name__)
    finally:
        job.update(finished=int(time.time()))
        with lock():
            put(key, job)
            put("latest", job)


def main():
    os.umask(0o077)
    os.chdir(ROOT)
    B["R"]["m"]["host"]()
    STATE.mkdir(mode=0o700, exist_ok=True)
    if len(sys.argv) == 3 and sys.argv[1] == "worker":
        execute(sys.argv[2])
        return
    need(len(sys.argv) == 1, "Invalid invocation")
    with open(os.devnull, "w") as sink, redirect_stdout(sink):
        answer = request(json.loads(sys.stdin.buffer.read(2048)))
    print(json.dumps(answer))


if __name__ == "__main__":
    try:
        main()
    except Exception:
        sys.exit(1)
