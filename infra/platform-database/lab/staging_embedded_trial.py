"""Compare actual, pinned Brain packages on the isolated staging worker. No external network or provider keys."""
import contextlib
import hashlib
import json
import math
import os
from pathlib import Path
import re
import signal
import statistics
import subprocess
import sys
import time

IMAGE = "sha256:5e26674e8ca06aa34cfcc0fe53ff4aef824d881658093bc42b724df0e71ed1d8"
RELEASE = "127.0.0.1:15002/loomai/runtime@sha256:e4459647675761abc5e0c975ce466ab0633eaf0bd8917c17be9702c87f30f8f5"


def need(ok, message):
    if not ok:
        raise RuntimeError(message)


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True, timeout=25, stderr=subprocess.STDOUT).strip()


def guard(minimum):
    mib = int(next(line.split()[1] for line in Path("/proc/meminfo").read_text().splitlines()
                   if line.startswith("MemAvailable:"))) / 1024
    pressure = float(next(line.split()[1].split("=")[1] for line in Path("/proc/pressure/memory").read_text()
                          .splitlines() if line.startswith("full ")))
    need(mib >= minimum and pressure < 1, "Worker memory guard")


def settings(embedded, durable=False, settle=0):
    base=dict(SPRING_CONFIG_IMPORT="classpath:test-runtime-entity-config.yml",
              SPRING_DATASOURCE_URL="jdbc:h2:mem:lab;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
              SPRING_JPA_HIBERNATE_DDL_AUTO="create-drop", SERVER_ADDRESS="127.0.0.1", PORT="8097",
              OPENAI_API_KEY="test", OPENAI_ENABLED="true", OPENAI_BASE_URL="http://127.0.0.1:1",
              ACTIONS_CONNECTOR_BASE_URL="http://127.0.0.1:8082", ACTIONS_CONNECTOR_API_KEY="test",
              AI_ACTIONS_CONNECTOR_ADMIN_API_KEY="admin-for-offline-test",
              AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE="VERIFIED_CONTEXT_REQUIRED",
              AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY="runtime-trusted-backend-secret",
              AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY="runtime-private-signing-secret",
              AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS="platform-poc:SESSION,platform-poc:API_KEY,platform-poc:SYSTEM",
              AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES="dep-runtime", LOGGING_LEVEL_ROOT="ERROR",
              LOGGING_LEVEL_COM_AI_FABRIC_RUNTIME="ERROR", LOGGING_LEVEL_AI_FABRIC="ERROR",
              LOOMAI_CONNECTOR_PLACEMENT="EMBEDDED" if embedded else "SEPARATE")
    connector=dict(APP_ADMIN_API_KEY="admin-for-offline-test", REST_CONNECTOR_ROUTING_CONFIG_LOCATION="file:/probe/route.yml")
    base["LAB_IDLE"] = str(settle + 50)
    if durable:
        base["LAB_DURABLE"] = "true"
        connector.update(REST_CONNECTOR_PERSISTENCE_ENABLED="true", REST_CONNECTOR_JDBC_USERNAME="lab_connector",
                         REST_CONNECTOR_JDBC_PASSWORD="synthetic", REST_CONNECTOR_DB_POOL_SIZE="2",
                         REST_CONNECTOR_JDBC_URL="jdbc:postgresql://127.0.0.1:5432/postgres",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED="true",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_BINDING_ID="check",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_BASE_URL="http://127.0.0.1:17991",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_API_KEY="synthetic-runtime",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_BASE_URL="http://127.0.0.1:17991",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_API_KEY="synthetic-provider",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_WEBHOOK_SIGNING_SECRET="synthetic-provider-channel-secret-not-real",
                         REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_CALLBACK_SIGNING_SECRET="synthetic-runtime-channel-secret-not-real")
    if embedded:
        base.update({"LOOMAI_EMBEDDED_"+k:v for k,v in connector.items()})
    return base,connector


def stats(groups):
    results = []
    for pid, group in groups:
        def counters(name):
            return {k: int(v) for k, v in (line.split() for line in (group/name).read_text().splitlines())}
        events = counters("memory.events")
        need(not any(events[k] for k in ["oom", "oom_kill", "max"]) and Path(f"/proc/{pid}").exists(),
             "Lost test process or hit limit")
        memory, cpu = counters("memory.stat"), counters("cpu.stat")
        peak = int((group/"memory.peak").read_text())
        cap = int((group/"memory.max").read_text())
        working = int((group/"memory.current").read_text()) - memory["inactive_file"]
        threads = len(list(Path(f"/proc/{pid}/task").iterdir()))
        results.append(dict(cpu=cpu["usage_usec"]/1e6, throttled=cpu["throttled_usec"]/1e6,
                            warm=working/1048576, anon=memory["anon"]/1048576,
                            peak=peak/1048576, headroom=round(1 - working/cap, 3), threads=threads))
    return results


@contextlib.contextmanager
def container(name, env, cpus, mib, network, flags, jar):
    mount = ["--mount", f"type=bind,src={Path.cwd()/'probe'},dst=/probe,readonly"]
    image, package = IMAGE, "/lab.jar"
    if os.getenv("LAB_RELEASE") == "staging":
        image, package = RELEASE, f"/app/{name}.jar"
    else:
        mount.extend(["--mount", f"type=bind,src={Path.cwd()/jar},dst=/lab.jar,readonly"])
    command = ["-jar", package] if name == "connector" else [
        "-Dloader.main=EmbeddedConnectorProbe", "-Dloader.path=/probe/", "-cp", package,
        "org.springframework.boot.loader.launch.PropertiesLauncher"]
    cid = docker("run", "-d", "--network="+network, "--pull=never", "--restart=no", "--no-healthcheck",
                 "--user", f"{os.getuid()}:{os.getgid()}", "--workdir=/tmp", "--read-only", "--cap-drop=ALL",
                 "--security-opt=no-new-privileges", "--pids-limit=192", "--memory="+str(mib)+"m",
                 "--memory-swap="+str(mib)+"m", "--cpus="+str(cpus),
                 "--tmpfs=/tmp:rw,nosuid,nodev,size=48m,mode=1777", "--label=loomai.lab=embedded",
                 *mount, *[f"--env={k}={v}" for k,v in env.items()], "--entrypoint=java",
                 image, "-XX:ActiveProcessorCount=1", "-XX:TieredStopAtLevel=1",
                 "-XX:ReservedCodeCacheSize=64m", "-XX:MaxDirectMemorySize=64m",
                 "-Dserver.tomcat.threads.min-spare=2", *flags, *command)
    need(re.fullmatch("[a-f0-9]{64}", cid), "Container identifier")
    try:
        pid = docker("inspect", "-f", "{{.State.Pid}}", cid)
        need(pid.isdigit() and int(pid)>1, "JVM did not start")
        group = Path("/sys/fs/cgroup") / Path(f"/proc/{pid}/cgroup").read_text().strip().removeprefix("0::/")
        need(cid in group.name and int((group/"memory.swap.max").read_text()) == 0
             and int((group/"memory.max").read_text()) == mib * 1048576
             and int((group/"cpu.max").read_text().split()[0]) == cpus * 100000, "Container budget mismatch")
        yield cid, (pid, group)
    except Exception:
        for line in docker("logs", "--tail", "80", cid).splitlines():
            if line.startswith(("Caused by:", "Exception", "java.", "Parameter ", "Description:")) or " ERROR " in line:
                print(name, line[:280], flush=True)
        raise
    finally:
        docker("rm", "-f", cid)


@contextlib.contextmanager
def postgres():
    cid = docker("run", "-d", "--network=none", "--pull=never", "--label=loomai.lab=embedded", "--restart=no",
                 "--memory=192m", "--memory-swap=192m", "--cpus=.25", "--tmpfs=/var/lib/postgresql/data:size=80m",
                 "-e", "POSTGRES_PASSWORD=offline", "postgres:16.15-alpine@sha256:0cefaabd882e42bcb2a2f3dc56d3ce4770560ba62fd7f197f1a2e008fd5731ab",
                 "-c", "shared_buffers=8MB", "-c", "max_connections=16")
    need(re.fullmatch("[a-f0-9]{64}", cid), "Postgres identifier")
    try:
        for _ in range(40):
            try:
                docker("exec", cid, "pg_isready", "-h", "127.0.0.1", "-U", "postgres")
                break
            except subprocess.CalledProcessError:
                time.sleep(1)
        def sql(query):
            return docker("exec", cid, "psql", "-U", "postgres", "-v", "ON_ERROR_STOP=1", "-Atc", query)
        sql("CREATE ROLE lab_connector LOGIN PASSWORD 'synthetic'; CREATE SCHEMA integration_connector AUTHORIZATION lab_connector;")
        yield cid
        need(int(sql("SELECT count(*) FROM integration_connector.flyway_schema_history WHERE success")) > 0,
             "Missing connector migrations")
    finally:
        docker("rm", "-f", "-v", cid)


def trial(embedded, durable=False, settle=0, minutes=0):
    guard(1380)
    def healthy():
        return set(docker("ps", "-q", "--no-trunc", "--filter", "health=healthy").split())
    before = healthy()
    need(len(before)>=4, "Staging neighbors unavailable")
    groups = []
    base, connector = settings(embedded, durable, settle)
    base["LAB_MINUTES"] = str(minutes)
    mode = base["LOOMAI_CONNECTOR_PLACEMENT"]
    print("START", mode, flush=True)
    started = time.monotonic()
    with contextlib.ExitStack() as stack:
        network = "container:"+stack.enter_context(postgres()) if durable else "none"
        if not embedded:
            other, group = stack.enter_context(container("connector", connector, .25, 384, network,
                                                         ["-Xms32m", "-Xmx288m"], "connector.jar"))
            groups.append(group)
            network = "container:"+other
        cid, group = stack.enter_context(container("runtime", base, 1.25 if embedded else 1, 1024 if embedded else 640,
                                                  network, ["-Xms64m", "-Xmx448m" if embedded else "-Xmx384m",
                                                            "-Dspring.datasource.hikari.minimum-idle=1"], "candidate.jar"))
        groups.append(group)
        def wait_for(marker):
            while time.monotonic() - started < 410:
                guard(480)
                need(docker("inspect", "-f", "{{.State.Running}}", cid) == "true", "Test JVM exited")
                lines = docker("logs", "--tail", "100", cid).splitlines()
                if marker in lines:
                    return lines
                time.sleep(.5)
            raise TimeoutError(marker)
        def totals():
            rows = stats(groups)
            return {k:sum(r[k] for r in rows) for k in ["cpu", "warm", "anon", "threads", "throttled"]}
        wait_for("LAB_READY " + str(embedded).lower())
        boot = totals()
        elapsed = round(time.monotonic()-started,2)
        print("READY", mode, elapsed, boot, flush=True)
        lines = wait_for("LAB_DONE 1457")
        hot = totals()
        latencies = {}
        for line in lines:
            if line.startswith("LAB_TIMES "):
                _, width, values = line.split(" ", 2)
                latencies.setdefault(width, []).extend(json.loads(values))
        need(set(latencies)=={"1","4","8"} and all(len(v)==480 for v in latencies.values()), "Incomplete load")
        latency = {w:[sorted(v)[math.ceil(len(v)*p)-1]/1000 for p in (.5,.95,.99)] for w,v in latencies.items()}
        print("LOAD", mode, latency, flush=True)
        for minute in range(1, minutes+1):
            for _ in range(75):
                time.sleep(1)
                guard(480)
                stats(groups)
                if _ % 5 == 4 and "LAB_PULSE %d %d" % (minute,1457+640*minute) in docker("logs","--tail","10",cid).splitlines():
                    break
            else:
                raise TimeoutError("Missing sustained-load pulse")
            need(before <= healthy(), "Neighbor state changed")
            print("MINUTE", minute, totals(), flush=True)
        for _ in range(settle):
            time.sleep(1)
            guard(480)
            stats(groups)
        baseline = totals() if settle or minutes else hot
        idle = []
        for _ in range(30):
            time.sleep(1)
            guard(480)
            idle.append(totals())
        result = dict(mode=mode, ready_s=elapsed, boot_cpu=boot["cpu"], read_cpu=hot["cpu"]-boot["cpu"],
                      read_throttled=hot["throttled"]-boot["throttled"], idle_cpu=idle[-1]["cpu"]-baseline["cpu"],
                      durable=durable, settle=settle, minutes=minutes, reads=1457+640*minutes,
                      latency=latency, roles=stats(groups),
                      **{key:statistics.median(s[key] for s in idle) for key in ("warm","anon","threads")})
    need(before <= healthy(), "Neighbor state changed")
    print("ACCEPTED", json.dumps(result), flush=True)


if __name__ == "__main__":
    need(os.uname().nodename=="loomai-stage-worker" and not os.getenv("DOCKER_HOST") and not os.getenv("DOCKER_CONTEXT")
         and re.fullmatch("/var/tmp/loom-embedded-[a-z0-9_-]+", str(Path.cwd()))
         and Path.cwd().stat().st_uid == os.getuid() and not Path.cwd().stat().st_mode & 0o077, "Wrong staging worker")
    # Let ExitStack remove the disposable containers even on a systemd timeout.
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))
    for name, digest in zip(["candidate.jar","connector.jar"],sys.argv[1:3],strict=True):
        with open(name,"rb") as source:
            need(hashlib.file_digest(source,"sha256").hexdigest()==digest, "Unreviewed package")
    need(os.getenv("LAB_RELEASE") in (None, "staging"), "Unknown lab release")
    if os.getenv("LAB_RELEASE") == "staging":
        need(docker("image", "inspect", "-f", "{{.Id}}", RELEASE) == RELEASE.split("@")[1],
             "Wrong staging image")
        sums = docker("run", "--rm", "--pull=never", "--network=none", "--read-only", "--memory=64m",
                      "--cpus=.5", "--entrypoint=sha256sum", RELEASE, "/app/runtime.jar", "/app/connector.jar")
        need([line.split()[0] for line in sums.splitlines()] == sys.argv[1:3], "Image packages differ")
        print("STAGING", RELEASE, flush=True)
    minutes = int(os.getenv("LAB_MINUTES","0"))
    need(0 <= minutes <= 1440, "Invalid trial duration")
    durable = "--durable" in sys.argv
    settle = 90 if "--settle" in sys.argv else 0
    for placement in (arg for arg in sys.argv[3:] if arg not in ("--durable", "--settle")):
        need(placement in ("SEPARATE","EMBEDDED"), "Unknown placement")
        need(not docker("ps","-q","--filter","label=loomai.lab=embedded")
             and not docker("ps","-q","--filter","name=cold-")
             and not docker("ps","-q","--filter","name=compact-read-"), "Other lab running")
        trial(placement=="EMBEDDED", durable, settle, minutes)
