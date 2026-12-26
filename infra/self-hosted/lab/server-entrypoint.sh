#!/usr/bin/env bash
set -Eeuo pipefail

# Reuse the deployment-host lab's baseline, SSH identity and cgroup delegation.
# Only this self-hosted fixture changes the Docker storage driver default.
case "${DOCKER_DRIVER:-overlay2}" in overlay2|vfs) ;; *) echo 'Unsupported local lab Docker driver' >&2; exit 1 ;; esac
python3 /usr/local/lib/loomai/host_baseline.py render --config /run/lab/host.json --root /
chmod 700 /home/loomops/.ssh
chown -R loomops:loomops /home/loomops/.ssh
for directory in applications databases services backups proxy images; do
    install -d -m 755 "/data/coolify/$directory"
    setfacl -m u:loomops:rwx,d:u:loomops:rwx "/data/coolify/$directory"
done
install -d -m 700 /data/coolify/.lab-ssh
if [[ ! -f /data/coolify/.lab-ssh/ssh_host_ed25519_key ]]; then
    ssh-keygen -q -t ed25519 -N '' -f /data/coolify/.lab-ssh/ssh_host_ed25519_key
fi
ln -sf /data/coolify/.lab-ssh/ssh_host_ed25519_key /etc/ssh/ssh_host_ed25519_key
ln -sf /data/coolify/.lab-ssh/ssh_host_ed25519_key.pub /etc/ssh/ssh_host_ed25519_key.pub
/usr/sbin/sshd -t
# /run can survive a Docker Desktop shutdown in this lab. PID numbers can be
# reused in the new container namespace; never clear a running daemon's files.
if [[ ${LOOMAI_ISOLATED_LAB:-} = true ]]; then
    for daemon in dockerd containerd; do
        if grep -qsx "$daemon" /proc/[0-9]*/comm; then
            echo "Refusing to replace an active $daemon" >&2
            exit 1
        fi
    done
    for pidfile in /var/run/docker.pid /var/run/docker/containerd/containerd.pid; do
        if [[ -f $pidfile && ! -L $pidfile ]]; then
            mv "$pidfile" "$pidfile.interrupted.$(date +%s)"
        fi
    done
fi
/usr/local/bin/dind dockerd --host=unix:///var/run/docker.sock --storage-driver="${DOCKER_DRIVER:-overlay2}" > /var/log/lab-dockerd.log 2>&1 &
docker_pid=$!
shutdown() {
    if [[ -n "${ssh_pid:-}" ]]; then kill "$ssh_pid" 2>/dev/null || true; fi
    kill "$docker_pid" 2>/dev/null || true
    wait "$docker_pid" 2>/dev/null || true
}
trap shutdown TERM INT EXIT
for attempt in $(seq 1 60); do
    if docker info >/dev/null 2>&1; then break; fi
    sleep 1
done
docker info >/dev/null
chgrp docker /var/run/docker.sock
/usr/sbin/sshd -D -e &
ssh_pid=$!
wait "$ssh_pid"
