"""Customer-managed split placement. Only the trusted operator sees the unsplit download."""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
from urllib.parse import urlsplit

CONTRACT = "loomai-split-host-v1"
CONNECTOR_KEYS = {
    "APP_ADMIN_API_KEY", "CONNECTOR_API_KEY", "REST_CONNECTOR_RUNTIME_PROXY_API_KEY",
    "AI_FABRIC_RUNTIME_INTEGRATION_SERVICE_API_KEY", "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_API_KEY",
    "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_CALLBACK_SIGNING_SECRET",
}
DB = {"POSTGRES_PASSWORD", "CONNECTOR_DATABASE_PASSWORD"}
CONFIG = {"ai-actions.yml", "ai-entity-config.yml", "ai-prompt-config.json",
          "ai-knowledge-source-config.json", "ai-shell-config.json", "ai-marketplace-dataset-config.json",
          "deployment-manifest.json", "actions-routing.yml"}
ROLES = ("connector", "runtime")


def need(ok, message):
    if not ok:
        raise ValueError(message)


def directory(folder):
    need(folder.is_absolute() and folder.is_dir() and not folder.is_symlink()
         and folder.stat().st_uid == os.getuid() and not folder.stat().st_mode & 0o077,
         "Use an absolute, private, owner-only directory")


def read(folder, name, private=False):
    path = folder / name
    need(path.resolve() == folder.resolve() / name and path.is_file(), "Expected regular installation file")
    if private:
        need(path.stat().st_uid == os.getuid() and not path.stat().st_mode & 0o077,
             "Credential and state files must be owner-only (chmod 600)")
    return path.read_bytes()


def write(path, data, mounted=False):
    if not isinstance(data, bytes):
        data = (data if isinstance(data, str) else json.dumps(data, indent=2) + "\n").encode()
    with path.open("xb") as out:
        out.write(data)
    path.chmod(0o444 if mounted else 0o600)
    return hashlib.sha256(data).hexdigest()


def origin(url):
    parts = urlsplit(url)
    need(re.fullmatch(r"https://[a-zA-Z0-9.-]+(?::[1-9][0-9]{0,4})?/?", url)
         and parts.hostname and "." in parts.hostname and (parts.port or 443) <= 65535,
         "Use an approved HTTPS origin without credentials, query, path or fragment")
    return url.rstrip("/")


def prepare(bundle, endpoint, output):
    directory(bundle)
    need(output.is_absolute() and not output.exists(), "Use a new absolute output directory")
    info = json.loads(read(bundle, "bundle.json"))
    need(info.get("splitHostContract") == CONTRACT and info.get("connectorPlacement", "SEPARATE") == "SEPARATE",
         "Export a separate Brain with authenticated connector invocation enabled")
    need(re.fullmatch(r"[a-z0-9._:/-]+@sha256:[a-f0-9]{64}", info["image"]), "Unpinned application image")

    def verified(name):
        data = read(bundle, name)
        need(hashlib.sha256(data).hexdigest() == info["filesSha256"][name], "Bundle file changed: " + name)
        return data

    plan = json.loads(verified("split-host.json"))
    identity = json.loads(verified("identity.json"))
    need(plan["contract"] == CONTRACT and all(info[key] == identity[key] and info[key]
         for key in ("customerId", "tenantId", "deploymentId", "targetId", "releaseId")), "Wrong installation identity")
    addresses = {"connector": origin(endpoint), "runtime": origin(identity["runtimeBaseUrl"])}
    need(addresses["connector"] != addresses["runtime"], "Connector and runtime need separate origins")
    lines = read(bundle, "runtime-credentials.env", True).decode().splitlines()
    need(info["authorityFingerprint"] and [s for s in lines if s.startswith("# Binding: ")]
         == ["# Binding: " + info["authorityFingerprint"]], "Download credentials for this exact binding")
    keys = {}
    for line in lines:
        if not line or line.startswith("#"):
            continue
        match = re.fullmatch(r"([A-Z][A-Z0-9_]*)='([a-zA-Z0-9_+=/.-]{24,8192})'", line)
        need(match and match[1] not in keys, "Invalid or duplicate authority credential")
        keys[match[1]] = match[2]
    need(keys["APP_ADMIN_API_KEY"] == keys["AI_ACTIONS_CONNECTOR_ADMIN_API_KEY"]
         and keys["CONNECTOR_API_KEY"] == keys["ACTIONS_CONNECTOR_API_KEY"]
         and keys["APP_ADMIN_API_KEY"] != keys["CONNECTOR_API_KEY"], "Mismatched connector keys")
    need(set(plan["connector"]["credentials"]) <= CONNECTOR_KEYS, "Unrelated credential requested on connector")
    output.mkdir(mode=0o700)
    for role in ROLES:
        root = output / role
        root.mkdir(mode=0o700)
        config = root / "config"
        config.mkdir()
        config.chmod(0o755)  # The containers drop privileges; their bind mount is read-only.
        data = plan[role]
        compose = data["compose"]
        app = compose["services"][role]
        env = app["environment"]
        need(set(compose["services"]) == {"postgres", role} and app["image"] == info["image"]
             and env["PLATFORM_COOLIFY_SERVICE_ROLE"] == role, "Wrong application plan")
        inputs = set(data["inputs"])
        files = {}
        if role == "connector":
            need(not any(name.startswith(("OPENAI_", "AI_PROVIDERS_", "AI_FABRIC_RUNTIME_PRIVATE_"))
                         for name in inputs), "Do not send provider or signing credentials to the connector")
            for name in ("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL", "AI_FABRIC_RUNTIME_INTERNAL_BASE_URL",
                         "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_BASE_URL"):
                if name in env:
                    env[name] = addresses["runtime"]
            inputs.remove("PAIRED_RUNTIME_ORIGIN")
            init = "postgres-init/10-connector.sql"
            (root / "postgres-init").mkdir()
            (root / "postgres-init").chmod(0o755)
            files[init] = write(root / init, verified(init), True)
        else:
            env["ACTIONS_CONNECTOR_BASE_URL"] = addresses["connector"]
            inputs.remove("PAIRED_CONNECTOR_ORIGIN")
            if env.get("AUTHZ_BASE_URL", "").startswith("$"+"{PAIRED_CONNECTOR_ORIGIN:"):
                env["AUTHZ_BASE_URL"] = addresses["connector"]
            (root / "documents" / "_uploads").mkdir(parents=True)
            (root / "documents").chmod(0o755)
            (root / "documents" / "_uploads").chmod(0o755)
            for name in ("identity.json", "PRIVATE_API.md", "tools/check-identity.mjs"):
                (root / name).parent.mkdir(exist_ok=True)
                content = verified(name)
                if name == "PRIVATE_API.md":
                    content = content.replace(b"runtime-credentials.env", b"authority.env")
                files[name] = write(root / name, content)
        for filename in ({"actions-routing.yml"} if role == "connector" else CONFIG):
            name = "config/" + filename
            content = verified(name)
            if filename == "deployment-manifest.json" and env.get("AUTHZ_BASE_URL") == addresses["connector"]:
                manifest = json.loads(content)
                manifest["securityConfig"]["authzBaseUrl"] = addresses["connector"]
                content = manifest
            files[name] = write(root / name, content, True)
        files["compose.yaml"] = write(root / "compose.yaml", compose)
        files["authority.env"] = write(root / "authority.env", "".join(
            f"{name}='{keys[name]}'\n" for name in sorted(data["credentials"])))
        write(root / "local.env", "".join(name+"=\n" for name in sorted(inputs - DB)))
        write(root / ".gitignore", "*\n")
        owner = [info[k] for k in ("customerId", "tenantId", "deploymentId", "targetId")]
        project = "loomai-" + role + "-" + hashlib.sha256(json.dumps(owner).encode()).hexdigest()[:24]
        write(root / "installation.json", dict(contract=CONTRACT, project=project, role=role,
              release=info["releaseId"], origins=addresses, image=info["image"],
              database=compose["services"]["postgres"]["image"], files=files))
    print("Prepared private connector/ and runtime/ directories. Keep the original download on the operator host.")


def release(root, role):
    directory(root)
    info = json.loads(read(root, "installation.json", True))
    need({"compose.yaml", "authority.env", "config/actions-routing.yml"} <= set(info["files"]),
         "Missing role files")
    need(info["contract"] == CONTRACT and info["role"] == role
         and re.fullmatch("loomai-"+role+"-[a-f0-9]{24}", info["project"]), "Wrong host package")
    for name, digest in info["files"].items():
        need(not Path(name).is_absolute() and ".." not in Path(name).parts, "Unexpected file path")
        need(hashlib.sha256(read(root, name, name == "authority.env")).hexdigest() == digest,
             "Prepared installation changed; prepare again")
    read(root, "local.env", True)
    return info


def compose(root, state, info, *args, stdin=None):
    # Never inherit Compose substitutions, proxy settings or Docker context from a login shell.
    command = ["docker", "--context", "default", "compose", "--project-name", info["project"],
               "-f", str(root / "compose.yaml"), "--env-file", str(root / "local.env"),
               "--env-file", str(root / "authority.env"), "--env-file", str(state / "database.env"), *args]
    result = subprocess.run(command, cwd=root, env={k: os.environ[k] for k in ("PATH", "HOME") if k in os.environ},
                            input=stdin or b"", capture_output=True, timeout=480)
    need(result.returncode == 0, "Compose check failed. Review private inputs, image availability and service health locally.")
    return result.stdout


def check_link(root, state, info):
    # Test both denial and authorization through the runtime's own network, with normal CA and hostname checks.
    key = next(line.split("=", 1)[1].strip("'") for line in read(root,"authority.env",True).decode().splitlines()
               if line.startswith("AI_ACTIONS_CONNECTOR_ADMIN_API_KEY="))
    for token in (secrets.token_hex(32), key):
        result = compose(root, state, info, "exec", "-T", "runtime", "curl", "-q", "-sS", "--max-time", "15",
                         "--proto", "=https", "-H", "@-", "-w", "\n%{http_code}",
                         origin(info["origins"]["connector"]) + "/api/admin/overview",
                         stdin=("X-ADMIN-API-KEY: " + token + "\n").encode())
        body, status = result.rsplit(b"\n", 1)
        if token != key:
            need(status in (b"401", b"403"), "Connector did not deny the wrong admin key")
        else:
            need(status == b"200", "Paired connector rejected its credentials")
            result = json.loads(body)
            auth = result["connector"]["inboundAuth"]
            need(result["success"] and not auth["allowUnauthenticated"] and auth["apiKey"]["enabled"]
                 and auth["apiKey"]["valueConfigured"], "Connector invocation authentication not active")


def manage(role, command, state, root=None):
    if command == "install" and not state.exists():
        need(state.is_absolute(), "Use an absolute state directory")
        state.mkdir(mode=0o700)
    directory(state)
    with (state / ".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        record = state / "active.json"
        saved = json.loads(read(state, "active.json", True)) if record.exists() else None
        need(bool(saved) or command == "install", "No installation to manage")
        if saved:
            current = Path(saved["current"])
            old = release(current, role)
            need(saved["identity"] == identity(old), "Active package identity changed")
            if command == "rollback":
                need(saved.get("previous"), "No previous local release")
                root = Path(saved["previous"])
            elif command in ("check", "stop"):
                root = current
            elif command == "install":
                need(root == current, "Use upgrade for a new release")
        info = release(root, role)
        need(not saved or identity(info) == saved["identity"],
             "Host, target, database version or origin changed; use a reviewed new installation")
        pending = state / "installing.json"
        if pending.exists():
            need(json.loads(read(state, "installing.json", True)) == identity(info),
                 "Another installation was interrupted; recover its original release first")
        if not (state / "database.env").exists():
            need(not saved and not pending.exists(), "Original database credentials required")
            write(state / "database.env", "".join(f"{key}={secrets.token_hex(32)}\n" for key in sorted(DB)
                  if key != "CONNECTOR_DATABASE_PASSWORD" or role == "connector"))
        read(state, "database.env", True)
        def run(*args):
            return compose(root, state, info, *args)
        run("config", "--quiet")
        if command == "stop":
            run("stop")
            print("Stopped. Data volumes retained.")
            return
        if command != "check":
            # Check before stopping anything. A failed switch leaves the previous release recorded.
            if not saved and not pending.exists():
                volumes = subprocess.check_output(["docker", "--context", "default", "volume", "ls", "-q",
                    "--filter", "label=com.docker.compose.project=" + info["project"]], timeout=15)
                need(not run("ps", "-aq").strip() and not volumes.strip(),
                     "This project already exists; use its original state")
                write(pending, identity(info))
            pull = "never" if os.getenv("LOOMAI_OFFLINE") == "true" else "missing"
            run("up", "--no-build", "--pull", pull, "--detach", "--wait", "--wait-timeout", "360")
        running = set(run("ps", "--services", "--status", "running").decode().split())
        need(running == {"postgres", role}, "Unexpected or missing service")
        for service in running:
            container = run("ps", "-q", service).decode().strip()
            need(re.fullmatch("[a-f0-9]{12,64}",container), "Expected one running service")
            expected = info["database" if service=="postgres" else "image"]
            observed = subprocess.check_output(["docker", "--context", "default", "inspect", "--format",
                "{{.Config.Image}} {{.State.Health.Status}}", container], timeout=10, stderr=subprocess.DEVNULL)
            need(observed.decode().strip() == expected+" healthy", "Image or readiness mismatch")
        if role == "runtime":
            check_link(root, state, info)
        if command != "check" and (not saved or current != root):
            tmp = state / ("active-"+secrets.token_hex(8))
            write(tmp, dict(identity=identity(info), current=str(root), previous=saved["current"] if saved else None))
            os.replace(tmp, record)
        if pending.exists():
            pending.unlink()
        print(role + " healthy; release " + info["release"])


def identity(info):
    return {key:info[key] for key in ("project","origins","database","role","contract")}


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("role", choices=["brain","connector"])
    commands = parser.add_subparsers(dest="command",required=True)
    split = commands.add_parser("prepare")
    split.add_argument("bundle",type=Path)
    split.add_argument("connector_origin")
    split.add_argument("output",type=Path)
    for action in ("install","upgrade","rollback","check","stop"):
        sub = commands.add_parser(action)
        if action in ("install","upgrade"):
            sub.add_argument("directory",type=Path)
        sub.add_argument("state",type=Path)
    args = parser.parse_args()
    if args.command == "prepare":
        need(args.role=="connector", "Use connector prepare")
        prepare(args.bundle,args.connector_origin,args.output)
    else:
        manage("runtime" if args.role=="brain" else "connector",args.command,args.state,getattr(args,"directory",None))


if __name__ == "__main__":
    try:
        main()
    except (OSError, KeyError, TypeError, StopIteration, ValueError, subprocess.SubprocessError) as error:
        # Never include subprocess arguments, credential file contents or rendered Compose data.
        sys.exit(str(error) if type(error) is ValueError else "Check installation files, lock, credentials and local Docker.")
