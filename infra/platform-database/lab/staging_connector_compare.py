"""Emit one offline package comparison for the staging controller, after a specific endurance run."""
import contextlib
import hashlib
import inspect
import json
import os
from pathlib import Path
import re
import runpy
import secrets
import shlex
import shutil
import statistics
import subprocess
import sys
import tempfile
import time


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def file_sha(stream):
    hash_value = hashlib.sha256()
    for block in iter(lambda: stream.read(262144), b""):
        hash_value.update(block)
    return hash_value.hexdigest()


def completed(lines):
    pulses = [int(line.split()[1]) for line in lines if line.startswith("Pulse ")]
    summaries = [tuple(line.split()[1:4]) for line in lines if line.startswith("Final ")]
    expected = {(role, width, "9600") for role in ("runtime", "connector") for width in ("1", "4", "8")}
    return (pulses == list(range(1, 145)) and len(summaries) == 6 and set(summaries) == expected
            and "Removed temporary worker resources" in lines
            and "Endurance completed; trial removed. Review required before promotion." in lines
            and not any(line.startswith(("Memory guard:", "Endurance stopped")) for line in lines))


def stats(group):
    def values(name):
        return {k: int(v) for k, v in (line.split() for line in (group / name).read_text().splitlines())}
    cpu, mem = values("cpu.stat"), values("memory.stat")
    working = int((group / "memory.current").read_text()) - mem["inactive_file"]
    return cpu["usage_usec"] / 1e6, working / 1048576, mem["anon"] / 1048576


def compare(options, client, packages):
    check = subprocess.check_output
    require(os.uname().nodename == "loomai-stage-worker" and not os.getenv("DOCKER_HOST")
            and not os.getenv("DOCKER_CONTEXT"), "Wrong worker")
    require(shutil.disk_usage("/var/tmp").free > 1024**3, "Low disk space")
    def healthy():
        return set(check(["docker", "ps", "-q", "--no-trunc", "--filter", "health=healthy"], text=True).split())
    neighbors = healthy()
    require(len(neighbors) >= 4, "Missing healthy neighbors")
    with tempfile.TemporaryDirectory(dir="/var/tmp", prefix="connector-ab-") as tmp:
        for name, (size, digest) in packages.items():
            path = Path(tmp) / name
            remaining = size
            with path.open("xb") as output:
                while remaining:
                    chunk = sys.stdin.buffer.read(min(remaining, 262144))
                    require(chunk, "Incomplete package")
                    output.write(chunk)
                    remaining -= len(chunk)
            with path.open("rb") as stream:
                require(file_sha(stream) == digest, "Package mismatch")
            path.chmod(0o444)
        measurements = []
        for name in ("baseline", "candidate", "candidate", "baseline", "baseline", "candidate"):
            require(neighbors <= healthy(), "Neighbor health changed")
            print("Starting", name, flush=True)
            with connector("compact-v1", options, False, True, True, package=Path(tmp)/name) as (cid, read):
                pid = check(["docker", "inspect", "-f", "{{.State.Pid}}", cid], text=True).strip()
                group = Path("/sys/fs/cgroup") / Path("/proc", pid, "cgroup").read_text().strip().removeprefix("0::/")
                require(cid in group.name and int((group/"memory.swap.max").read_text()) == 0, "Wrong cgroup")
                boot, cold, _ = stats(group)
                read(client)
                hot = stats(group)[0]
                idle = []
                for _ in range(30):
                    time.sleep(1)
                    idle.append(stats(group))
                require(check(["docker", "inspect", "-f", "{{.State.Pid}}", cid], text=True).strip() == pid,
                        "Restarted connector")
                row = dict(package=name, boot_cpu_s=boot, ready_mib=cold, reads_cpu_s=hot-boot,
                           idle_cpu_s=idle[-1][0]-hot, warm_mib=statistics.median(r[1] for r in idle),
                           anon_mib=statistics.median(r[2] for r in idle),
                           peak_mib=int((group/"memory.peak").read_text())/1048576)
            require(neighbors <= healthy(), "Neighbor health changed")
            print("Accepted", json.dumps(row), flush=True)
            measurements.append(row)
        for name in packages:
            print("Median", name, json.dumps({k: statistics.median(r[k] for r in measurements if r["package"] == name)
                                              for k in row if k != "package"}), flush=True)
    print("Comparison complete; packages removed", flush=True)


def launch(invocation, directory, packages, guest):
    require(os.uname().nodename == "cloud-server-00000001" and os.getuid() == 0, "Wrong controller")
    root = Path(directory)
    require(re.fullmatch(r"/var/tmp/loom-connector-ab\.[A-Za-z0-9]+", directory)
            and root.resolve() == root and root.stat().st_uid == 0 and not root.stat().st_mode & 0o077,
            "Expected private controller spool")
    require(set(packages) == {"baseline", "candidate"} and re.fullmatch("[0-9a-f]{32}", invocation),
            "Expected two packages and a pinned invocation")
    active = subprocess.check_output(["systemctl", "list-units", "--no-legend", "--no-pager",
                                      "--state=active,activating,deactivating", "loomai-compact-endurance-*.service"])
    require(not active.strip(), "Endurance still running")
    journal = subprocess.check_output(["journalctl", "--no-pager", "-o", "cat",
                                       "_SYSTEMD_INVOCATION_ID=" + invocation], text=True)
    require(completed(journal.splitlines()), "No successful endurance receipt")
    os.chdir("/etc/loomai/staging-candidate")
    worker = runpy.run_path("worker-smoke.py")
    command = worker["guest"]["ssh"]("python3 -IBu -c " + shlex.quote(guest))
    with subprocess.Popen(command, stdin=subprocess.PIPE) as proc:
        for name, (size, digest) in packages.items():
            path = root/name
            require(not path.is_symlink() and path.is_file() and path.stat().st_size == size, "Bad spool entry")
            with path.open("rb") as stream:
                require(file_sha(stream) == digest, "Unexpected spool digest")
                stream.seek(0)
                shutil.copyfileobj(stream, proc.stdin, length=262144)
        proc.stdin.close()
        require(proc.wait() == 0, "Staging comparison failed")
    for name in packages:
        (root/name).unlink()
    root.rmdir()


if __name__ == "__main__":
    if len(sys.argv) != 6 or sys.argv[1] != "--emit":
        sys.exit("Usage: --emit INVOCATION_ID PRIVATE_SPOOL baseline.jar candidate.jar")
    here = Path(__file__).resolve()
    lab = runpy.run_path(str(here.with_name("staging_connector_trial.py")))
    flags = json.loads((here.parents[3]/"Platfrom/backend/src/test/resources/brain-jvm-profiles.json")
                       .read_text())["compact-v1"]["connector"]
    files = {}
    for name, path in zip(("baseline", "candidate"), map(Path, sys.argv[4:])):
        with path.open("rb") as stream:
            files[name] = (path.stat().st_size, file_sha(stream))
    source = here.read_text().split("def launch(")[0]
    client = "import json,sys,time\nfrom pathlib import Path\n" + inspect.getsource(lab["exercise"]) + "\nexercise()"
    script = "\n".join((source, "IMAGE = " + repr(lab["IMAGE"]), inspect.getsource(lab["catalogue_route"]),
                        inspect.getsource(lab["connector"]), f"compare({flags!r}, {client!r}, {files!r})"))
    print(source, inspect.getsource(launch), sep="\n")
    print(f"launch({sys.argv[2]!r}, {sys.argv[3]!r}, {files!r}, {script!r})")
