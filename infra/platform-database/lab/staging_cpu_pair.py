"""Emit a disposable two-JVM cgroup v2 test. No application boot, credentials or network."""
import base64
import contextlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
import time


def cmd(*args):
    return subprocess.check_output(args, text=True, timeout=12).strip()


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def guard(minimum=720):
    free = int(next(line.split()[1] for line in Path("/proc/meminfo").read_text().splitlines()
                    if line.startswith("MemAvailable:"))) // 1024
    full = next(line for line in Path("/proc/pressure/memory").read_text().splitlines() if line.startswith("full "))
    require(free >= minimum and float(full.split()[1].split("=")[1]) < 0.5, "Insufficient host margin")
    return free


def memory(path):
    events = counters(path, "memory.events")
    usage = counters(path, "memory.stat")
    measured = {k: round(usage[k] / 1048576, 2) for k in ("anon", "file")}
    measured["peak"] = round(int((path / "memory.peak").read_text()) / 1048576, 2)
    require(not any(events[k] for k in ("max", "oom", "oom_kill")), f"Memory event {events} MiB {measured}")
    return measured


def counters(path, name="cpu.stat"):
    return {k: int(v) for k, v in (line.split() for line in (path / name).read_text().splitlines())}


def verify_parent(path):
    require((path / "cpu.max").read_text().strip() == "125000 100000", "Wrong pair limit")
    require(int((path / "cpu.weight").read_text()) == 200, "Wrong pair weight")
    require(not int((path / "cpu.max.burst").read_text()), "Unexpected burst credits")


@contextlib.contextmanager
def parent(name):
    # Transient systemd unit: no permanent settings or changes to the worker's default parent.
    path = Path("/sys/fs/cgroup/system.slice", name)
    require(not path.exists(), "Slice already in use")
    cmd("busctl", "call", "org.freedesktop.systemd1", "/org/freedesktop/systemd1",
        "org.freedesktop.systemd1.Manager", "StartTransientUnit", "ssa(sv)a(sa(sv))", name, "fail", "3",
        "CPUQuotaPerSecUSec", "t", "1250000", "CPUQuotaPeriodUSec", "t", "100000",
        "CPUWeight", "t", "200", "0")
    try:
        for _ in range(40):
            if (path / "cpu.max").is_file():
                break
            time.sleep(0.05)
        verify_parent(path)
        yield path
    finally:
        if path.exists():
            require(not counters(path, "cgroup.events")["populated"], "Cannot remove a populated group")
            cmd("systemctl", "stop", name)
        require(not path.exists(), "Slice cleanup incomplete")


def check_container(cid, pool, cores, weight):
    pid = int(cmd("docker", "inspect", "--format", "{{.State.Pid}}", cid))
    line = Path(f"/proc/{pid}/cgroup").read_text().strip()
    require(line.startswith("0::/"), "Expected unified cgroup")
    path = Path("/sys/fs/cgroup", line[4:])
    require(path.parent == (pool or Path("/sys/fs/cgroup/system.slice"))
            and path.name == f"docker-{cid}.scope", "Unexpected placement")
    require((path / "cpu.max").read_text().strip() == f"{int(cores*100000)} 100000"
            and int((path / "cpu.weight").read_text()) == weight, "Wrong child CPU settings")
    require(int((path / "memory.max").read_text()) == 128 * 1048576
            and not int((path / "memory.swap.max").read_text()), "Memory limits changed")
    if pool:
        verify_parent(pool)
    return path


def ready(cid):
    for _ in range(50):
        if "ready" in cmd("docker", "logs", cid).splitlines():
            return
        time.sleep(0.1)
    raise RuntimeError("JVM did not become ready")


def measure(image, fixture, shared):
    guard(940)
    label = "loomcpu" + secrets.token_hex(8)
    with contextlib.ExitStack() as stack:
        pool = stack.enter_context(parent("system-" + label + ".slice")) if shared else None
        folder = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix=label, dir="/run")))
        (folder / "CpuPairProbe.class").write_bytes(base64.b64decode(fixture, validate=True))
        (folder / "CpuPairProbe.class").chmod(0o444)
        folder.chmod(0o755)
        ids, groups = {}, {}
        for role, quota in (("runtime", 1), ("connector", 0.25)):
            weight = 400 if shared and role == "runtime" else 100
            options = ["--cgroup-parent=" + pool.name] if pool else []
            # These shares are calibrated on this host. Always verify effective kernel weights.
            shares = 5776 if weight == 400 else 1024
            cid = cmd("docker", "create", "--pull=never", "--name", label + role, "--network=none",
                      "--read-only", "--cap-drop=ALL", "--security-opt=no-new-privileges", "--no-healthcheck",
                      "--user=65534:65534", "--pids-limit=40", "--memory=128m", "--memory-swap=128m",
                      "--mount", f"type=bind,src={folder},dst=/probe,readonly", "--entrypoint=java",
                      f"--cpus={quota}", f"--cpu-shares={shares}", *options, image, "-XX:+UseSerialGC",
                      "-XX:ActiveProcessorCount=1", "-Xms8m", "-Xmx16m", "-XX:-UsePerfData",
                      "-XX:TieredStopAtLevel=1", "-cp", "/probe", "CpuPairProbe", role)
            require(re.fullmatch("[0-9a-f]{64}", cid), "Missing test container ID")
            stack.callback(cmd, "docker", "rm", "-f", cid)
            ids[role] = cid
            cmd("docker", "start", cid)
            ready(cid)
            groups[role] = check_container(cid, pool, quota, weight)
            print(role, "startup MiB", memory(groups[role]), flush=True)
        if shared:
            verify_parent(pool)
            cmd("docker", "update", "--cpus=0.5", ids["connector"])
            check_container(ids["connector"], pool, 0.5, 100)
            groups["pair"] = pool
        print("verified", label, "shared" if shared else "fixed", flush=True)
        for index, workload in enumerate(("runtime", "connector", "both")):
            start = time.time() + 0.5
            for role in ids:
                flag = folder / (role + str(index))
                tmp = flag.with_suffix(".tmp")
                tmp.write_text(f"{int(start*1000)} {workload in (role, 'both')}")
                tmp.chmod(0o444)
                tmp.rename(flag)
            time.sleep(max(0, start - time.time() - 0.01))
            before = {role: counters(path) for role, path in groups.items()}
            low = guard()
            while time.time() < start + 4.15:
                time.sleep(0.2)
                low = min(low, guard())
            result = {"shared": shared, "work": workload, "low_mib": low}
            for role, path in groups.items():
                after = counters(path)
                delta = {key: after[key] - before[role][key] for key in ("usage_usec", "throttled_usec")}
                if role in ids:
                    delta["memory_mib"] = memory(path)
                    row, = [l.split() for l in cmd("docker", "logs", ids[role]).splitlines()
                            if l.startswith(str(index) + " ")]
                    if workload in (role, "both"):
                        delta.update(units=int(row[1]), p95_ms=float(row[2]), max_ms=float(row[3]))
                    else:
                        require(row[1] == "idle", "Unexpected active peer")
                result[role] = delta
            print(json.dumps(result), flush=True)
        if shared:
            check_container(ids["runtime"], pool, 1, 400)
            check_container(ids["connector"], pool, 0.5, 100)
            cmd("docker", "update", "--cpus=0.25", ids["connector"])
            check_container(ids["connector"], pool, 0.25, 100)
            print("restored original quota", flush=True)
    require(not cmd("docker", "ps", "-aq", "--filter", "name=" + label), "Fixture remained")
    print("clean", label, flush=True)


def run(image, fixture, order):
    require(os.geteuid() == 0 and cmd("docker", "info", "--format", "{{.CgroupDriver}} {{.CgroupVersion}}")
            == "systemd 2", "Requires the reviewed staging host")
    require(cmd("docker", "image", "inspect", "--format", "{{.Id}}", image) == image, "Image not local")
    for variant in order:
        measure(image, fixture, variant == "B")


if __name__ == "__main__":
    if (len(sys.argv) != 4 or sys.argv[1] != "--emit" or not re.fullmatch("sha256:[0-9a-f]{64}", sys.argv[2])
            or not re.fullmatch("[AB]{1,6}", sys.argv[3])):
        sys.exit("Usage: staging_cpu_pair.py --emit sha256:<reviewed-local-Java-21-image-id> ABBAAB")
    source = Path(__file__).resolve()
    with tempfile.TemporaryDirectory() as tmp:
        cmd("javac", "--release", "21", "-d", tmp, str(source.with_name("CpuPairProbe.java")))
        binary = base64.b64encode(Path(tmp, "CpuPairProbe.class").read_bytes()).decode()
    print(source.read_text().split('if __name__ == "__main__":')[0])
    print("fixture = %r" % binary)
    print("run(%r, fixture, %r)" % (sys.argv[2], sys.argv[3]))
