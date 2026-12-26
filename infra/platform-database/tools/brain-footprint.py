"""Read-only Linux cgroup v2 sampler. Run on the worker with role=container-id arguments."""
import argparse
import json
import math
from pathlib import Path
import re
import subprocess
import time


def locate(cid):
    if not re.fullmatch(r"[0-9a-f]{12,64}", cid):
        raise ValueError("Use a container ID, not a name")
    raw = subprocess.check_output(["docker", "inspect", "--type", "container", "--format",
                                   "{{.Id}} {{.State.Pid}} {{.State.Running}}", cid],
                                  text=True, timeout=10)
    identity, pid, live = raw.strip().split()
    if live != "true" or int(pid) <= 1 or not identity.startswith(cid):
        raise RuntimeError("Not a running container")
    rows = (Path("/proc") / pid / "cgroup").read_text().splitlines()
    group, = [line[3:] for line in rows if line.startswith("0::")]
    root = Path("/sys/fs/cgroup")
    folder = (root / group.lstrip("/")).resolve()
    if not folder.is_relative_to(root) or identity not in folder.name:
        raise RuntimeError("Container cgroup not confirmed")
    return folder, pid, folder.stat().st_ino


def read(folder):
    def value(key):
        return (folder / key).read_text().strip()

    def fields(key):
        return {row.split()[0]: int(row.split()[1]) for row in value(key).splitlines()}

    memory = fields("memory.stat")
    events = fields("memory.events")
    cpu = fields("cpu.stat")
    quota, period = value("cpu.max").split()
    ceiling = value("memory.max")
    return dict(time=time.monotonic(), working=max(0, int(value("memory.current")) - memory.get("inactive_file", 0)),
                peak=int(value("memory.peak")), swap=int(value("memory.swap.current")),
                ceiling=None if ceiling == "max" else int(ceiling),
                cpus=None if quota == "max" else int(quota) / int(period),
                kills=events["oom_kill"], limit_hits=events.get("max"), usage=cpu["usage_usec"],
                throttled_usec=cpu.get("throttled_usec"),
                throttled=cpu["nr_throttled"], periods=cpu["nr_periods"])


def mib(n):
    return round(n / 1048576, 1) if n is not None else None


def report(rows):
    if len(rows) < 2:
        raise ValueError("Insufficient sampling interval")
    first, last = rows[0], rows[-1]
    counters = ("usage", "periods", "throttled", "kills", "limit_hits", "throttled_usec")
    for prior, later in zip(rows, rows[1:]):
        if later["time"] <= prior["time"]:
            raise ValueError("Insufficient sampling interval")
        if any(later[k] != prior[k] for k in ("ceiling", "cpus")):
            raise RuntimeError("Counters reset or limits changed; repeat the measurement")
        for key in counters:
            a, b = prior.get(key), later.get(key)
            if a != b and (a is None or b is None or b < a):
                raise RuntimeError("Counters reset or limits changed; repeat the measurement")
    seconds = last["time"] - first["time"]
    cost = (last["usage"] - first["usage"]) / 1e6

    return dict(seconds=round(seconds, 2), cpu_limit=last["cpus"], cpu_seconds=round(cost, 3),
                mean_cores=round(cost / seconds, 4), throttled_periods=last["throttled"] - first["throttled"],
                periods=last["periods"] - first["periods"], memory_limit_mib=mib(last["ceiling"]),
                working_high_mib=mib(max(row["working"] for row in rows)),
                lifetime_peak_mib=mib(last["peak"]), swap_high_mib=mib(max(row["swap"] for row in rows)),
                oom_kills=last["kills"] - first["kills"])


def distribution(working, cores):
    working = sorted(working)
    cores = sorted(cores)

    def percentile(values, p):
        return values[math.ceil(len(values) * p / 100) - 1]

    return {
        "working_mib": {f"p{p}": mib(percentile(working, p)) for p in (50, 95, 99, 100)},
        "cpu_millicores": {f"p{p}": round(percentile(cores, p) * 1000, 1) for p in (50, 95, 99, 100)},
    }


def summarize(samples):
    # Sum the same sampling round across roles before calculating peaks or percentiles.
    # A connector spike during startup may not coincide with the runtime's indexing peak.
    if len({len(rows) for rows in samples.values()}) != 1:
        raise ValueError("Expected the same number of sampling rounds for every role")
    roles = {}
    working, cores = [], []
    for role, rows in samples.items():
        result = report(rows)
        memory = [row["working"] for row in rows]
        cpu = [(b["usage"] - a["usage"]) / (b["time"] - a["time"]) / 1e6
               for a, b in zip(rows, rows[1:])]
        for key in ("limit_hits", "throttled_usec"):
            result[key] = None if rows[0].get(key) is None else rows[-1][key] - rows[0][key]
        roles[role] = {**result, **distribution(memory, cpu)}
        working.append(memory)
        cores.append(cpu)
    return {"roles": roles, "combined": distribution(
        [sum(group) for group in zip(*working)],
        [sum(group) for group in zip(*cores)])}


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("containers", nargs="+", metavar="role=container-id")
    cli.add_argument("--seconds", type=int, default=60)
    cli.add_argument("--summary", action="store_true",
                     help="Include per-role and simultaneous aggregate memory and CPU percentiles")
    args = cli.parse_args()
    if not 1 <= args.seconds <= 3600:
        cli.error("Duration must be between one second and one hour")
    containers = {}
    for pair in args.containers:
        role, _, cid = pair.partition("=")
        if role in containers or not re.fullmatch("[a-z][a-z0-9_-]{0,39}", role):
            cli.error("Each role must be a unique short label")
        containers[role] = cid
    identity = {key: locate(cid) for key, cid in containers.items()}
    paths = {key: item[0] for key, item in identity.items()}
    if len(set(paths.values())) != len(paths):
        cli.error("A container may be measured only once")
    samples = {key: [read(path)] for key, path in paths.items()}
    for _ in range(args.seconds):
        time.sleep(1)
        for key, path in paths.items():
            samples[key].append(read(path))
    if any(locate(cid) != identity[key] for key, cid in containers.items()):
        raise RuntimeError("Container restarted or changed; repeat the measurement")
    output = summarize(samples) if args.summary else {key: report(rows) for key, rows in samples.items()}
    print(json.dumps(output, indent=2))


if __name__ == "__main__":
    main()
