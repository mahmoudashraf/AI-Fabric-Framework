"""Emit a single offline staging comparison. No serving mounts, provider calls or runtime API keys."""
import json
from pathlib import Path
import re
import statistics
import subprocess
import sys
import time


def need(condition, message):
    if not condition:
        raise RuntimeError(message)


def shell(*args, timeout=12):
    result = subprocess.run(args, text=True, capture_output=True, timeout=timeout)
    need(result.returncode == 0, result.stderr[-300:] or "Command failed: " + args[0])
    return result.stdout.strip()


def margin(minimum):
    free = int(next(x.split()[1] for x in Path("/proc/meminfo").read_text().splitlines()
                    if x.startswith("MemAvailable:"))) // 1024
    full = next(x for x in Path("/proc/pressure/memory").read_text().splitlines() if x.startswith("full "))
    pressure = float(full.split()[1].split("=")[1])
    need(free >= minimum and pressure < 1, f"Host guard: {free} MiB available, pressure {pressure}")
    return free


def check_exclusive():
    units = shell("systemctl", "list-units", "--no-legend", "--no-pager",
                  "--state=active,activating,deactivating", "loomai-compact-endurance-*.service")
    need(not units, "Do not overlap the staging endurance trial")
    need(not shell("docker", "ps", "-aq", "--filter", "label=loomai.lab=module-trial"),
         "A module trial container already exists")


def fields(path):
    return {k.rstrip(":"): int(value) for k, value, *_ in (row.split() for row in path.read_text().splitlines())
            if value.isdigit()}


def sample(pid, group):
    cpu = fields(group / "cpu.stat")
    events = fields(group / "memory.events")
    need(not any(events[k] for k in ("max", "oom", "oom_kill")), f"Container pressure: {events}")
    memory = fields(group / "memory.stat")
    smaps = fields(Path(f"/proc/{pid}/smaps_rollup"))
    return dict(cpu_s=cpu["usage_usec"]/1e6, throttled_s=cpu["throttled_usec"]/1e6,
                pss_mib=smaps["Pss"]/1024, private_mib=(smaps["Private_Dirty"]+smaps["Private_Clean"])/1024,
                anon_mib=memory["anon"]/1048576, peak_mib=int((group/"memory.peak").read_text())/1048576)


def selected_classes(lines):
    # Only bootstrap and framework classes, never application-generated proxies or lambda records.
    prefixes = ("java/", "javax/", "jdk/internal/", "sun/", "org/springframework/", "org/hibernate/",
                "com/fasterxml/", "tools/jackson/")
    for line in lines:
        if line.startswith(prefixes) and " source:" not in line:
            yield line.split()[0]


def run(image, jars, options, app, mode):
    home = Path.cwd()
    need(re.fullmatch(r"/var/tmp/loom-module-lab\.[A-Za-z0-9]+", str(home)), "Expected isolated lab directory")
    need(re.fullmatch(r"sha256:[a-f0-9]{64}", image) and re.fullmatch("[a-z][a-z0-9-]+", app), "Bad fixture")
    need(mode in ("plain", "train", "dump", "cds", "metamodel"), "Unknown variant")
    need((home / (app + ".jar")).is_file() and all((home/"lib"/j).is_file() for j in jars), "Incomplete classpath")
    uid = home.stat().st_uid
    need(uid > 0 and home.stat().st_mode & 0o077 == 0, "Lab must be private and non-root owned")
    check_exclusive()
    need(shell("docker", "info", "--format", "{{.CgroupVersion}}") == "2", "Need cgroup v2")
    low = margin(1024)
    archive = home / "out" / (app + ".jsa")
    # Leave space for native metadata and the training archive on the small staging host.
    flags = ["-Xshare:on"]
    mounts = ["--mount", f"type=bind,src={home},dst=/lab,readonly"]
    classes = archive.with_suffix(".lst")
    if mode in ("train", "dump"):
        need(not archive.exists() and archive.parent.is_dir() and not archive.parent.is_symlink(), "Use fresh output")
        mounts += ["--mount", f"type=bind,src={archive.parent},dst=/out"]
        if mode == "train":
            need(not classes.exists(), "Use fresh class list")
            flags += ["-XX:DumpLoadedClassList=/out/" + classes.name]
        else:
            selected = classes.with_suffix(".selected")
            need(selected.is_file() and not selected.is_symlink(), "Missing filtered class list")
            flags = ["-Xshare:dump", "-XX:SharedClassListFile=/out/" + selected.name,
                     "-XX:SharedArchiveFile=/out/" + archive.name]
    elif mode == "cds":
        need(archive.is_file(), "Missing trained archive")
        flags += ["-XX:SharedArchiveFile=/lab/out/" + archive.name]
    elif mode == "metamodel":
        flags += ["-Dspring.jpa.properties.hibernate.jpa.static_metamodel.population=disabled"]
    env = dict(SPRING_CONFIG_IMPORT="classpath:test-runtime-entity-config.yml",
               SPRING_DATASOURCE_URL="jdbc:h2:mem:lab;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
               SPRING_JPA_HIBERNATE_DDL_AUTO="create-drop", SERVER_ADDRESS="127.0.0.1", PORT="8097",
               OPENAI_API_KEY="test", OPENAI_ENABLED="true", OPENAI_BASE_URL="http://127.0.0.1:1",
               ACTIONS_CONNECTOR_BASE_URL="http://127.0.0.1:1", ACTIONS_CONNECTOR_API_KEY="test",
               AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE="VERIFIED_CONTEXT_REQUIRED",
               AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY="runtime-trusted-backend-secret",
               AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY="runtime-private-signing-secret",
               AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS="platform-poc:SESSION,platform-poc:API_KEY,platform-poc:SYSTEM",
               AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES="dep-runtime")
    cp = ":".join(["/lab/" + app + ".jar"] + ["/lab/lib/" + jar for jar in jars])
    cid = shell("docker", "create", "--pull=never", "--network=none", "--read-only",
                "--cap-drop=ALL", "--security-opt=no-new-privileges", "--user", f"{uid}:{uid}",
                "--pids-limit=128", "--cpus=1", "--memory=576m", "--memory-swap=576m",
                "--tmpfs=/tmp:rw,nosuid,nodev,size=32m,mode=1777", "--workdir=/tmp", "--no-healthcheck",
                "--label=loomai.lab=module-trial", *mounts, *[f"--env={k}={v}" for k, v in env.items()],
                "--entrypoint=java", image, *options.split(), *flags, "-cp", cp,
                *([] if mode == "dump" else ["com.ai.fabric.runtime.AIFabricRuntimeApplication"]))
    need(re.fullmatch("[0-9a-f]{64}", cid), "Missing container id")
    try:
        started = time.monotonic()
        shell("docker", "start", cid)
        if mode == "dump":
            while shell("docker", "inspect", "--format", "{{.State.Running}}", cid) == "true":
                low = min(low, margin(560))
                need(time.monotonic() - started < 120, "Archive build timed out")
                time.sleep(0.5)
            need(shell("docker", "inspect", "--format", "{{.State.ExitCode}}", cid) == "0"
                 and archive.is_file() and archive.stat().st_size > 0, "Archive failed: " + shell("docker", "logs", cid)[-300:])
            print(json.dumps(dict(app=app, mode=mode, archive_mib=archive.stat().st_size/1048576)), flush=True)
            return
        pid = int(shell("docker", "inspect", "--format", "{{.State.Pid}}", cid))
        proc = Path("/proc", str(pid))
        group = Path("/sys/fs/cgroup", (proc/"cgroup").read_text().strip().removeprefix("0::/"))
        need(group.name == "docker-" + cid + ".scope" and (group/"cpu.max").read_text().strip() == "100000 100000"
             and int((group/"memory.max").read_text()) == 576*1048576
             and not int((group/"memory.swap.max").read_text()), "Unexpected effective limits")
        while True:
            time.sleep(0.5)
            low = min(low, margin(560))
            logs = shell("docker", "logs", cid)
            if not proc.exists() or time.monotonic() - started > 90:
                raise RuntimeError("Startup failed: " + logs[-650:])
            if "Started AIFabricRuntimeApplication in " in logs:
                break
        need(("out/" + archive.name in (proc/"maps").read_text()) == (mode == "cds"), "Archive mapping mismatch")
        url = "http://127.0.0.1:8097/actuator/health/readiness"
        curl = ("docker", "exec", cid, "curl", "-qfsS", "--noproxy", "*", "--max-time", "4")
        need(json.loads(shell(*curl, url)).get("status") == "UP", "Not ready")
        ready = time.monotonic() - started
        boot = sample(pid, group)
        times = shell(*curl, "-o", "/dev/null", "-w", "%{http_code} %{time_total}\\n", url+"?n=[1-200]").splitlines()
        need(len(times) == 200 and all(x.startswith("200 ") for x in times), "Not all requests succeeded")
        hot = sample(pid, group)
        idle = []
        for _ in range(10):
            time.sleep(1)
            low = min(low, margin(560))
            idle.append(sample(pid, group))
        result = dict(app=app, mode=mode, ready_s=ready, boot=boot, reads_cpu_s=hot["cpu_s"]-boot["cpu_s"],
                      p95_ms=sorted(float(x.split()[1])*1000 for x in times)[189],
                      idle_cpu_s=idle[-1]["cpu_s"]-hot["cpu_s"], host_min_mib=low,
                      warm={k: statistics.median(row[k] for row in idle) for k in ("pss_mib", "private_mib", "anon_mib")},
                      peak_mib=idle[-1]["peak_mib"], threads=len(list((proc/"task").iterdir())))
        shell("docker", "stop", "-t", "40", cid, timeout=45)
        need(shell("docker", "inspect", "--format", "{{.State.OOMKilled}}", cid) == "false", "OOM on exit")
        if mode == "train":
            need(classes.is_file() and classes.stat().st_size, "Class list not generated")
        print(json.dumps(result), flush=True)
    finally:
        shell("docker", "rm", "-f", cid)


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--select":
        classes = Path(sys.argv[2])
        need(classes.suffix == ".lst" and not classes.is_symlink(), "Expected class list")
        names = list(selected_classes(classes.read_text().splitlines()))
        with classes.with_suffix(".selected").open("x") as output:
            output.write("\n".join(names) + "\n")
        print(len(names), "class names")
        sys.exit(0)
    if len(sys.argv) < 4 or sys.argv[1] != "--emit":
        sys.exit("Use --emit IMAGE baseline:plain candidate:train, then --select out/candidate.lst, "
                 "then --emit IMAGE candidate:dump candidate:cds")
    here = Path(__file__).resolve()
    root = here.parents[3]
    cp = root / "ai-infrastructure-module/ai-fabric-runtime/target/memory-lab-cp"
    jars = [Path(p).name for p in cp.read_text().strip().split(":")]
    need(len(set(jars)) == len(jars) and all(re.fullmatch(r"[\w.+-]+\.jar", j) for j in jars), "Unsafe classpath")
    profiles = json.loads((root / "Platfrom/backend/src/test/resources/brain-jvm-profiles.json").read_text())
    print(here.read_text().split('if __name__ == "__main__":')[0])
    print("jars =", repr(jars))
    options = profiles["compact-v1"]["runtime"].split()
    options[options.index("-Xmx384m")] = "-Xmx160m"
    print("options =", repr(" ".join(options)))
    for spec in sys.argv[3:]:
        name, mode = spec.split(":")
        print("run(%r, jars, options, %r, %r)" % (sys.argv[2], name, mode))
