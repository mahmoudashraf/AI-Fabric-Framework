#!/usr/bin/env python3
"""Read an exact pair on its Docker host. Return identity and aggregate evidence only."""
import hashlib
import json
import pathlib
import re
import subprocess
import sys
import time


def require(condition, reason):
    if not condition:
        raise SystemExit(reason)


def docker(*args, data=None):
    r = subprocess.run(["docker", *args], input=data, capture_output=True, timeout=20)
    require(r.returncode == 0, "Docker observation unavailable")
    return r.stdout


def fingerprint(obj):
    raw = json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(raw.encode()).hexdigest()


def observe(brain, target, release, embedded):
    require(re.fullmatch(r"dep-[a-f0-9]{8}", brain) and re.fullmatch(r"rel-[a-f0-9]{8}", release),
            "Expected registered release")
    roles, working, samples, reserved = {}, 0, [], 0
    ids = docker("ps", "-q").decode().split()
    for app in json.loads(docker("inspect", *ids)):
        pairs = [e.split("=", 1) for e in app["Config"]["Env"] if "=" in e]
        env = dict(pairs)
        if brain not in (env.get("AI_FABRIC_RUNTIME_DEPLOYMENT_ID"), env.get("PLATFORM_DEPLOYMENT_ID")):
            continue
        require(len(pairs) == len(env) and env["PLATFORM_TARGET_PROFILE_ID"] == target
                and env["PLATFORM_DEPLOYMENT_RELEASE_ID"] == release and env["PLATFORM_DEPLOYMENT_ID"] == brain,
                "Unexpected deployment or duplicate environment")
        role = env["PLATFORM_COOLIFY_SERVICE_ROLE"]
        require(role in ("runtime","connector") and role not in roles, "Unexpected second writer")
        cfg = app["HostConfig"]
        require(not cfg["Privileged"] and not cfg["PortBindings"] and not app["State"]["OOMKilled"]
                and app["State"]["Health"]["Status"] == "healthy", "Host isolation or readiness failed")
        limits = (1280, 640, 1) if embedded else (1024, 512, 1) if role == "runtime" else (768, 384, .25)
        require((cfg["Memory"] // 2**20, cfg["MemoryReservation"] // 2**20, cfg["NanoCpus"] / 1e9) == limits
                and cfg["MemorySwap"] == cfg["Memory"] and not cfg["CpusetCpus"], "Resource limits changed")
        require(app["Name"].startswith("/" + env["COOLIFY_RESOURCE_UUID"] + "-")
                and app["Image"] == env["PLATFORM_SOURCE_ARTIFACT_DIGEST"], "Unexpected serving image")
        pid = app["State"]["Pid"]
        path = pathlib.Path("/proc", str(pid), "cgroup").read_text().split("0::")[-1].strip()
        cg = pathlib.Path("/sys/fs/cgroup") / path.lstrip("/")
        usage = int((cg/"memory.current").read_text())
        inactive = int(dict(l.split() for l in (cg/"memory.stat").read_text().splitlines())["inactive_file"])
        working += usage - inactive
        reserved += cfg["Memory"]
        def cpu(path):
            return int(dict(l.split() for l in (path/"cpu.stat").read_text().splitlines())["usage_usec"])
        samples.append((cg,time.monotonic(),cpu(cg)))
        roles[role] = app, env
    require(set(roles) == ({"runtime"} if embedded else {"runtime","connector"}), "Role count")
    app, rt = roles["runtime"]
    prefix = "LOOMAI_EMBEDDED_"
    if embedded:
        require(rt.get("LOOMAI_CONNECTOR_PLACEMENT") == "EMBEDDED"
                and rt.get("ACTIONS_CONNECTOR_BASE_URL") == "http://127.0.0.1:8082", "Missing embedded selector")
        connector = {k[len(prefix):]: v for k,v in rt.items() if k.startswith(prefix)}
        require(all(k not in connector for k in ("JAVA_OPTS","PORT")), "Unexpected bootstrap settings")
    else:
        other, connector = roles["connector"]
        require(other["Image"] == app["Image"] and rt["PLATFORM_DEPLOYMENT_VERSION_ID"] == connector["PLATFORM_DEPLOYMENT_VERSION_ID"]
                and not any(k.startswith(prefix) for k in rt) and rt.get("LOOMAI_CONNECTOR_PLACEMENT","SEPARATE") == "SEPARATE",
                "Incompatible pair")
    require(connector["APP_ADMIN_API_KEY"] == rt["AI_ACTIONS_CONNECTOR_ADMIN_API_KEY"]
            and connector["CONNECTOR_API_KEY"] == rt["ACTIONS_CONNECTOR_API_KEY"]
            and connector["APP_ADMIN_API_KEY"] != connector["CONNECTOR_API_KEY"]
            and not any("BOOTSTRAP" in k for k in connector if k.startswith("REST_CONNECTOR_")), "Role credentials mismatch")
    policy = rt.get("AI_FABRIC_RUNTIME_AUTHZ_MODE") == "REMOTE_HTTP"
    if policy:
        require(rt.get("AUTHZ_BASE_URL") == rt["ACTIONS_CONNECTOR_BASE_URL"], "Independent policy origin")
    selected = {k:v for k,v in connector.items() if k.startswith(("AI_FABRIC_RUNTIME_I","REST_CONNECTOR_",
                "APP_ADMIN_","CORS_","CUSTOMER_","MANAGED_EXTERNAL_")) or k == "CONNECTOR_API_KEY"}
    if policy:
        selected["AUTHZ_BASE_URL"] = rt["AUTHZ_BASE_URL"]
    for k in ["REST_CONNECTOR_RUNTIME_PROXY_BASE_URL","AI_FABRIC_RUNTIME_INTERNAL_BASE_URL",
              "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_BASE_URL"]:
        if k in selected:
            local = "http://127.0.0.1:8097"
            require(not embedded or selected[k] == local, "Not a local runtime")
            selected[k] = local
    def probe(path):
        return docker("exec", app["Id"], "curl", "-qsS", "--max-time", "6", "-w", "%{http_code}",
                      "-o", "/dev/null", "http://127.0.0.1:8097" + path).decode()
    require(probe("/actuator/health/readiness") == "200", "Readiness failed")
    require(probe("/api/admin/connector/overview") in ("401","403"), "Anonymous admin access")
    require(probe("/api/chat/me/auth-context") in ("401","403"), "Anonymous chat access")
    time.sleep(6)
    cpu_percent = sum((cpu(cg)-prev)/(time.monotonic()-at)/10000 for cg,at,prev in samples)
    mem = int(re.search(r"MemAvailable:\s+(\d+)",pathlib.Path("/proc/meminfo").read_text())[1]) // 1024
    return dict(deploymentId=brain,releaseId=release,targetId=target,version=rt["PLATFORM_DEPLOYMENT_VERSION_ID"],
                image=app["Image"],runtime=rt["COOLIFY_RESOURCE_UUID"],remotePolicy=policy,
                connector=None if embedded else connector["COOLIFY_RESOURCE_UUID"],contract=fingerprint(selected),
                workingMiB=round(working/2**20,1),cpuPercent=round(cpu_percent,3),availableMiB=mem,
                allocatedMiB=reserved//2**20, desk=selected.get("REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED")=="true",
                contractKeys=len(selected), observedAt=int(time.time()),embedded=embedded)


if __name__ == "__main__":
    _, brain, target, release, mode = sys.argv
    require(mode in ("SEPARATE","EMBEDDED"),"Unknown mode")
    print(json.dumps(observe(brain,target,release,mode=="EMBEDDED")))
