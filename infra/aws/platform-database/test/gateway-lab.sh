#!/bin/bash
# Run only inside the disposable, disconnected Docker lab in the runbook.
set -euo pipefail
[[ -f /.dockerenv && ! -e /sys/class/net/eth0 && -f /lab/forward.sh.tftpl ]] || exit 2
umask 077
cd /run
mkdir -p /run/sshd
chmod 0755 /run/sshd
useradd -m ec2-user
endpoint=loomai-production-control.example.eu-central-1.rds.amazonaws.com
for key in client denied; do ssh-keygen -q -t ed25519 -N '' -f "$key"; done
public=$(cut -d' ' -f1,2 client.pub)

# Exercise the exact bootstrap except for the OS init manager and serial output.
systemctl() { :; }
export -f systemctl
sed -e "s|\${public_key}|$public|g" -e "s|\${endpoint}|$endpoint|g" \
    -e 's|${client_ipv4}|127.0.0.1|g' -e 's|/dev/console|/run/serial|' /lab/forward.sh.tftpl | bash
grep -q '^LOOMAI_FORWARD_HOST ssh-ed25519 ' serial
printf '[127.0.0.1]:2222 %s\n' "$(cut -d' ' -f2,3 serial)" > pins
/usr/sbin/sshd -t -f /etc/loomai/sshd_config
/usr/sbin/sshd -f /etc/loomai/sshd_config -E /run/sshd.log

common=(-F /dev/null -p 2222 -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes
        -o UserKnownHostsFile=/run/pins -o ExitOnForwardFailure=yes -o ConnectTimeout=3)
client=(ssh "${common[@]}" -i client)
dest=ec2-user@127.0.0.1
deny() {
  local message=$1
  shift
  if timeout 5 "$@" >/dev/null 2>failure || ! grep -Eq "$message" failure; then
    printf 'Expected denial: %s\n' "$message" >&2
    head -5 failure >&2
    exit 1
  fi
}
deny 'Host key verification failed' ssh -o UserKnownHostsFile=/dev/null "${common[@]}" -i client "$dest" true
deny 'Permission denied' ssh "${common[@]}" -i denied "$dest" true
deny 'administratively prohibited|open failed' "${client[@]}" "$dest" true
deny 'administratively prohibited' "${client[@]}" -W "$endpoint:5433" "$dest"
deny 'administratively prohibited' "${client[@]}" -W 127.0.0.1:5432 "$dest"
deny 'remote port forwarding failed' "${client[@]}" -N -R 15433:127.0.0.1:5432 "$dest"

# Simulate the TLS endpoint, not a PostgreSQL server. The gateway has no TLS key.
openssl req -newkey rsa:2048 -nodes -x509 -days 1 -keyout server.key -out server.crt \
  -subj "/CN=$endpoint" -addext "subjectAltName=DNS:$endpoint" 2>/dev/null
openssl s_server -quiet -accept 127.0.0.1:5432 -cert server.crt -key server.key -www &
tls=$!
"${client[@]}" -N -f -L "127.0.0.1:15432:$endpoint:5432" "$dest"
verify=(openssl s_client -connect 127.0.0.1:15432 -verify_return_error -CAfile server.crt -servername "$endpoint")
timeout 5 "${verify[@]}" -verify_hostname "$endpoint" </dev/null >result 2>&1
grep -q 'Verify return code: 0 (ok)' result
deny 'hostname mismatch' "${verify[@]}" -verify_hostname wrong.example
kill "$tls"
printf 'PASS: pinned host, client key, destination, TLS and seven expected denials\n'
