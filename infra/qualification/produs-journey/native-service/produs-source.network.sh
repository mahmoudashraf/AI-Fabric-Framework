#!/bin/sh
# One empty container retains the existing internal-only Compose networks.
# Resolve just that namespace, not a host interface or a supplied PID.
set -eu
umask 077
name=produs-review-0875-source-worker-1
# Docker may be ready before it has restarted the network holder.
remaining=45
until [ "$(docker inspect --format '{{.State.Running}}' "$name" 2>/dev/null)" = true ]; do
    [ "$remaining" -gt 0 ] || exit 1
    remaining=$((remaining - 1))
    sleep 1
done
info=$(docker inspect "$name" | jq -er '
  .[0] | select(.State.Running and
    .Config.Labels["com.docker.compose.project"] == "produs-review-0875" and
    .Config.Labels["com.docker.compose.service"] == "source-worker" and
    .Config.Entrypoint == ["/bin/sleep","infinity"] and
    .HostConfig.Privileged == false and .HostConfig.ReadonlyRootfs and
    .HostConfig.CapDrop == ["ALL"] and (.Mounts | length) == 0 and
    (.HostConfig.PortBindings | length) == 0 and
    (.NetworkSettings.Networks | keys) ==
    ["produs-review-0875_db","produs-review-0875_github-only","produs-review-0875_model"]) |
    .NetworkSettings.SandboxKey')
printf '%s\n' "$info" | grep -Eq '^/var/run/docker/netns/[a-f0-9]{12,64}$'
test -e "$info"
docker network inspect produs-review-0875_db produs-review-0875_github-only produs-review-0875_model |
    jq -e 'length == 3 and all(.[]; .Internal)' >/dev/null
ln -sfn "$info" /run/produs-source-net/namespace
