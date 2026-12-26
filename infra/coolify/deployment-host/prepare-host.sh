#!/usr/bin/env bash
# Host-local setup only. Never creates, resizes or replaces a cloud server.
set -Eeuo pipefail

directory=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
config=${2:-}
if [[ $# != 2 && ( $# != 3 || ${3:-} != --worker-only ) ]]; then exit 2; fi
case ${1:-} in
    plan|apply) operation=$1 ;;
    check) [[ ${3:-} == --worker-only ]] || exit 2; operation=check ;;
    *) printf 'Usage: bash prepare-host.sh plan|apply /absolute/host.json\n' >&2; exit 2 ;;
esac
test -n "$config" && test -f "$config"
python3 "$directory/host_baseline.py" plan --config "$config"
if [[ "$operation" == plan ]]; then exit 0; fi

test "$EUID" -eq 0 || { printf 'Root privileges required for host preparation.\n' >&2; exit 2; }
test -d /run/systemd/system || { printf 'A normal systemd Linux host is required; use the lab runner for Docker.\n' >&2; exit 2; }
# shellcheck disable=SC1091
source /etc/os-release
[[ ${ID:-} == ubuntu && ${VERSION_ID:-} =~ ^[0-9]+\.[0-9]+$ && ${VERSION_CODENAME:-} =~ ^[a-z][a-z0-9-]*$ ]] ||
    { printf 'Ubuntu version and codename required.\n' >&2; exit 2; }
[[ "$(uname -m)" == x86_64 ]] || { printf 'Only x86_64 hosting is qualified; ARM image compatibility needs separate review.\n' >&2; exit 2; }
connection=${SSH_CONNECTION:-}
peer=${LOOMAI_OPERATOR_ADDRESS:-${connection%% *}}
test -n "$peer" || { printf 'Set LOOMAI_OPERATOR_ADDRESS to the verified operator IP before applying.\n' >&2; exit 2; }
python3 - "$config" "$peer" <<'PY'
import ipaddress,json,sys
c=json.load(open(sys.argv[1])); peer=ipaddress.ip_address(sys.argv[2])
if not any(peer in ipaddress.ip_network(n) for n in c['sshAllowedCidrs']):
    raise SystemExit('Operator address is not in the proposed SSH allowlist; refusing firewall changes.')
PY

field() { python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]])' "$config" "$1"; }
user=$(field user)
port=$(field sshPort)
version=$(field dockerVersion)
marker=/var/lib/loomai-host/baseline-v1.json
if [[ ${3:-} == --worker-only ]]; then
    [[ "$(hostname -s)" == "$(field hostName)" ]] || { printf 'Worker hostname mismatch.\n' >&2; exit 2; }
    # Never inspect a remote daemon by accident or adopt an existing installation.
    export DOCKER_HOST=unix:///var/run/docker.sock
    unset DOCKER_CONTEXT
    if [[ -e /data/coolify/source || -e /var/lib/loomai-install/state ]]; then
        printf 'Existing controller or Platform state: retire it separately first.\n' >&2
        exit 2
    fi
    if command -v docker >/dev/null 2>&1; then
        engine=$(docker version --format '{{.Client.Version}} {{.Server.Version}}')
        [[ "$engine" == "$version $version" ]] || { printf 'Worker Docker version mismatch.\n' >&2; exit 2; }
        existing=$(docker ps -aq)
        volumes=$(docker volume ls -q)
        if [[ -n "$existing" || -n "$volumes" ]]; then
            printf 'Worker must be empty, including stopped containers and volumes.\n' >&2
            exit 2
        fi
    elif [[ -e /var/lib/docker || -e /var/lib/containerd ]]; then
        printf 'Cannot verify existing Docker storage without a local engine.\n' >&2
        exit 2
    fi
fi
resources=(/data/coolify/{applications,databases,services,backups,proxy,images})
for path in /data /data/coolify "${resources[@]}"; do
    if [[ -L $path || ( -e $path && ! -d $path ) ]]; then
        printf 'Expected a real service directory at %s.\n' "$path" >&2
        exit 2
    fi
done

if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
    if [[ ! -f "$marker" && -n "$(docker ps -aq)" ]]; then
        printf 'Refusing first-time bootstrap of a host with existing containers.\n' >&2
        exit 2
    fi
fi
if [[ -f "$marker" ]]; then
    if [[ "$(field hostName)" != "$(python3 -c 'import json;print(json.load(open("/var/lib/loomai-host/baseline-v1.json"))["hostName"])')" ]]; then
        printf 'Existing host identity differs; review before making changes.\n' >&2
        exit 2
    fi
fi
if [[ "$operation" == check ]]; then
    printf 'Empty worker preflight passed. No changes made.\n'
    exit 0
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y --no-remove --no-install-recommends acl ca-certificates curl fail2ban git gnupg jq openssh-server python3 sudo ufw unattended-upgrades
python3 - "$config" <<'PY'
import json,subprocess,sys
for key in json.load(open(sys.argv[1]))['authorizedKeys']:
    result=subprocess.run(['ssh-keygen','-l','-f','/dev/stdin'],input=key+'\n',text=True,capture_output=True)
    if result.returncode:
        raise SystemExit('An SSH public key is not accepted by OpenSSH; refusing access changes.')
PY
# Install from Docker's signed Ubuntu repository, not a mutable convenience script.
if ! command -v docker >/dev/null 2>&1; then
    install -d -m 755 /etc/apt/keyrings
    curl --proto '=https' --tlsv1.2 --fail --silent --show-error https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
    chmod 644 /etc/apt/keyrings/docker.asc
    architecture=$(dpkg --print-architecture)
    [[ $architecture = amd64 ]]
    printf 'deb [arch=%s signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu %s stable\n' \
        "$architecture" "$VERSION_CODENAME" > /etc/apt/sources.list.d/loomai-docker.list
    chmod 644 /etc/apt/sources.list.d/loomai-docker.list
    apt-get update -qq --error-on=any
    package=$(LC_ALL=C apt-cache madison docker-ce docker-ce-cli |
        python3 "$directory/host_baseline.py" docker-package --config "$config" --ubuntu "$VERSION_ID" "$VERSION_CODENAME")
    packages=("docker-ce=$package" "docker-ce-cli=$package" containerd.io docker-buildx-plugin docker-compose-plugin)
    apt-get -s --no-remove install "${packages[@]}" >/dev/null
    apt-get install -y --no-remove "${packages[@]}"
fi
actual=$(docker version --format '{{.Client.Version}} {{.Server.Version}}')
[[ "$actual" == "$version $version" ]] || { printf 'Docker version differs from the reviewed baseline; no automatic upgrade/downgrade.\n' >&2; exit 2; }
docker compose version >/dev/null
if ! id "$user" >/dev/null 2>&1; then
    useradd -m -s /bin/bash "$user"
fi
groupadd -f docker
usermod -aG sudo,docker "$user"

install -d -m 700 /var/lib/loomai-host /var/lib/loomai-host/backups
backup=$(mktemp -d /var/lib/loomai-host/backups/baseline-XXXXXXXX)
managed_files=(/etc/docker/daemon.json /etc/ssh/sshd_config.d/00-loomai-deployment.conf "/etc/sudoers.d/90-loomai-$user" "/home/$user/.ssh/authorized_keys")
for file in "${managed_files[@]}"; do
    if [[ -f "$file" ]]; then cp --parents --preserve=mode,ownership,timestamps "$file" "$backup"; fi
done
rollback_files() {
    local status=$?
    trap - ERR
    for file in "${managed_files[@]}"; do
        if [[ -f "$backup$file" ]]; then cp --preserve=mode,ownership,timestamps "$backup$file" "$file";
        else rm -f -- "$file"; fi
    done
    if sshd -t; then systemctl reload ssh || true; fi
    printf 'Preparation failed; managed files restored. Review package/firewall state before retrying.\n' >&2
    exit "$status"
}
trap rollback_files ERR

python3 "$directory/host_baseline.py" render --config "$config" --root /
chmod 700 "/home/$user/.ssh"
chown -R "$user:$user" "/home/$user/.ssh"
visudo -cf "/etc/sudoers.d/90-loomai-$user"
sshd -t
dockerd --validate --config-file=/etc/docker/daemon.json

# A restrictive operator umask can make the parents root-only despite the
# per-service ACLs. Grant only traversal, preserving other existing access.
for parent in /data /data/coolify; do
    if [[ ! -d $parent ]]; then install -d -m 0700 "$parent"; fi
    if ! runuser -u "$user" -- test -x "$parent"; then
        setfacl -m "u:$user:--x" "$parent"
    fi
done
for resource in "${resources[@]}"; do
    if [[ ! -d $resource ]]; then install -d -m 755 "$resource"; fi
    setfacl -m "u:$user:rwx,d:u:$user:rwx" "$resource"
    runuser -u "$user" -- test -x "$resource"
done
python3 - "$config" <<'PY'
import json,subprocess,sys
c=json.load(open(sys.argv[1]))
# Add reviewed allow rules only; do not reset an existing firewall or trust Docker UFW forwarding.
for cidr in c['sshAllowedCidrs']:
    subprocess.run(['ufw','allow','from',cidr,'to','any','port',str(c['sshPort']),'proto','tcp'],check=True)
for port in ('80/tcp','443/tcp'):
    subprocess.run(['ufw','allow',port],check=True)
PY
ufw default deny incoming
ufw default allow outgoing
ufw --force enable
systemctl enable --now fail2ban unattended-upgrades docker
systemctl reload ssh
# Never restart a live Docker fleet merely to apply address-pool settings.
if [[ -n "$(docker ps -q)" ]]; then
    printf 'Existing containers retained. Docker configuration changes require a separately controlled restart.\n'
else
    systemctl restart docker
fi
python3 - "$config" "$marker" <<'PY'
import datetime,json,os,sys,tempfile
c=json.load(open(sys.argv[1])); destination=sys.argv[2]
record={'schemaVersion':1,'hostName':c['hostName'],'dockerVersion':c['dockerVersion'],
        'role':'deployment-only','preparedAt':datetime.datetime.now(datetime.timezone.utc).isoformat()}
fd,temp=tempfile.mkstemp(dir=os.path.dirname(destination))
with os.fdopen(fd,'w') as f:
    json.dump(record,f,indent=2);f.flush();os.fsync(f.fileno())
os.replace(temp,destination)
PY
trap - ERR
printf 'Deployment host prepared. Register it with Coolify, verify a second SSH session, and complete the rollout checklist.\n'
