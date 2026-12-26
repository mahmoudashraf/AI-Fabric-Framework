# Additional LoomAI deployment hosts

This module prepares an additional Ubuntu x86_64 **worker**, attached to the
existing production Coolify controller. It does not clone Console, Desk,
Platform PostgreSQL, customer data or an entire Coolify control plane.
It never creates, resizes, purchases or replaces a cloud server.

## Ubuntu compatibility

Keep the existing supported Ubuntu release. The installer reads the release
and codename from `/etc/os-release` instead of requiring a particular LTS.
It requires a real systemd host, amd64, Python 3 and the reviewed Docker
version in the private host configuration. Check
[Docker's Ubuntu support](https://docs.docker.com/engine/install/ubuntu/)
and Ubuntu security maintenance before onboarding a new release.

For a fresh install, the host's own signed Docker stable repository must
offer the **same revision** of the requested engine and CLI. The installer
checks dependencies without permitting package removals. If no match is
available, stop and review availability. Never borrow another release's
packages. Existing Docker installations must already have matching client
and server versions and a working Compose plugin. `plan` validates the
configuration offline; package checks happen on the host at `apply`.

Live evidence: existing Ubuntu 24.04 worker and new Ubuntu 26.04.1 demo
worker both resolved Docker 29.10.1 from their own package indexes. The
26.04.1 host passed installation, repeat apply, Coolify validation and an
HTTP smoke test on 2026-12-17. This does not qualify every Ubuntu release,
other Linux distributions, ARM or a complete customer deployment.

## Current qualification

The local Docker lab passed native Coolify registration, SSH/OS/Docker
validation, destination creation, prebuilt-image deployment with an enforced
memory limit, HTTP through the native proxy, and worker restart. A deliberately
paused container remained stopped. The original worker SSH host key persisted.
Platform's actual `CoolifyTargetProfileResolver` and HTTP client accepted the
lab target and rejected an unrelated destination. See the dated verification
record under `verification-support/deployment-host-local-lab/`.

This is **not** a production rollout, complete server recovery drill or a real
Brain conversation qualification. Docker cannot establish the real VM's boot,
systemd, swap, cloud firewall, DNS, TLS, disk throughput or production capacity.

## Layout

- `host_baseline.py`: strict, versioned host inputs; plan and atomic file render.
  No services or external commands are run by the renderer. Existing authorized
  keys and unrelated Docker options are preserved; symlinked paths are refused.
- `prepare-host.sh`: explicit host-local plan/apply, Ubuntu/systemd checks,
  restricted SSH access, reviewed Docker engine pin, deployment-user ACLs,
  bounded Docker logs, firewall allow rules and managed-file rollback on error.
- `host.example.json`: intentionally invalid until reviewed keys, networks and
  an available production Docker version are supplied. Documentation addresses
  are examples, not real operator access or an approved network plan.
- `lab/`: disposable real Coolify controller and privileged Ubuntu worker with
  its **own** Docker daemon. No laptop Docker socket, production credentials,
  host root filesystem, real data or SSH agent is mounted.

## Local Docker lab

Requires Docker Desktop's `desktop-linux` context, Compose v2, Node 20+, Python 3
and OpenSSH. Allow several GB of free disk space before building. Images are
pinned by digest; Ubuntu package security updates are not an OS disk snapshot.
The controller is bound to `127.0.0.1:18800` only. This is a privileged local lab,
not a sandbox for untrusted code. Do not expose its port through a public tunnel.

```sh
node infra/coolify/deployment-host/lab/lab.mjs prepare
node infra/coolify/deployment-host/lab/lab.mjs up
node infra/coolify/deployment-host/lab/lab.mjs verify
node infra/coolify/deployment-host/lab/lab.mjs stop
```

Credentials, generated key, API receipts and full diagnostics are created under
`<private-operator-path>`, not in Git. Private files use0600,
the directory0700. Do not commit these files or paste `docker inspect` output.
The verifier refuses a controller not bound to the expected loopback port.

The worker uses Docker27.5.1 as a **local compatibility fixture**, not a
recommendation to install that older version in production. Production engine
selection must be reviewed against the actual new host and current supported
packages, then explicitly pinned. The host apply refuses implicit upgrades or
downgrades of an installed engine. The production host is not given the lab's
`vfs` storage driver; that driver is only for nested Docker.

Coolify4.7.9 requires an existing usable build server before accepting its
`deployment`-only server role. The lab therefore uses native role `both`, but
deploys prebuilt images and never requests a source build. Do not mark the new
host build-only: that prevents deployment. A normal role with image-only
deployment is sufficient; no additional paid build server is required.

The official Docker-in-Docker wrapper enables cgroup delegation before starting
the nested daemon. Without it, the first probe reproduced a real memory-cgroup
failure. Do not remove memory limits to make a test pass. This wrapper and the
persistent lab SSH host key are specific to the Docker fixture, not VM boot.

To remove only disposable lab containers/networks/volumes:

```sh
node infra/coolify/deployment-host/lab/lab.mjs destroy --confirm-destroy-lab-volumes
```

Destruction archives the private lab directory automatically before a new
`prepare`. Old API tokens/UUIDs must not be reused against a new controller database.
Never run global `docker system prune` or remove unrelated developer containers.

## Automated tests

```sh
python3 -m unittest discover -s infra/coolify/deployment-host -p 'test_*.py' -v
bash -n infra/coolify/deployment-host/prepare-host.sh
bash -n infra/coolify/deployment-host/docker-web-guard.sh
```

With a running qualified lab and generated private target manifest:

```sh
cd Platfrom/backend
LOOMAI_COOLIFY_LOCAL_HOST_LAB=true mvn \
  -Dtest=CoolifyApiClientTest,CoolifyTargetProfileResolverTest,CoolifyLocalHostLabIntegrationTest test
```

Use the project's supported Java toolchain. This session used Java25 with
`-Dnet.bytebuddy.experimental=true`; the application remains Java21-targeted.
The extra integration test is disabled in ordinary CI unless explicitly opted
in. It hard-restricts its connection to the generated loopback lab manifest.

## Optional web-only worker protection

UFW alone does not restrict Docker-published ports. For an empty worker
dedicated to web traffic, install this guard **before registering the
worker**, after host preparation. It requires Docker's iptables backend
with the DOCKER-USER hook. Verify the default-route interfaces are the
public uplinks and that no earlier rules bypass the guard. Do not apply
this policy to a router or a worker requiring other inbound protocols.

Run as root from this directory on the verified empty worker:

```sh
install -m 0755 docker-web-guard.sh /usr/local/sbin/loomai-docker-web-guard
/usr/local/sbin/loomai-docker-web-guard
install -d -m 0755 /etc/systemd/system/docker.service.d
install -m 0644 docker-web-guard.conf /etc/systemd/system/docker.service.d/90-loomai-web-guard.conf
systemctl daemon-reload
```

The guard permits established replies and new forwarded TCP connections
to original ports 80 and 443 only, including on IPv6 when routed. UDP
443 (HTTP/3) is intentionally blocked. Host SSH is still governed by UFW.
The systemd hook reapplies the rules on Docker starts. Verify the hook on
the empty worker before deploying and recheck after firewall or network
changes. Confirm from outside that HTTP works and management ports do not.

## Real-server rollout

Inspect the **live** controller version before using API examples. The disposable
lab used 4.7.9; production was verified as 4.1.1 on 2026-12-01. On 4.1.1,
server creation accepts `is_build_server: false`, not `server_role` or
`ssh_host_key`, and server validation/application start are GET operations.
Its destination endpoints are absent. Do not upgrade an existing controller or
change global lifecycle methods merely to onboard a new worker.

For a fresh destination on 4.1.1, inspect the new server's native destination
relation, create one explicitly scoped disposable application there, then run
normal Platform preflight. Its existing resource-inventory verification can
establish server/destination membership without bypassing authorization. Remove
only that probe after actual Brain resources provide the same evidence; do not
delete the shared Docker network or run a global image cleanup.

Production also has an explicit `PLATFORM_DEPLOYMENT_TEAM_AUTHORIZED_TARGETS`
allowlist. Target registration does not grant provider usage. Append only the
newly approved target while preserving existing entries. Applying that startup
configuration requires a separately approved backend restart on the same image;
never switch funding mode, reset usage, or impersonate an existing target to
avoid the check.

1. Obtain the owner-provided host address, OS, SSH port/user, independently
   verified SSH host-key fingerprint, existing accepted key reference and
   CPU/RAM/disk specification. Do not request pasted passwords or private keys.
2. Confirm this is an additional empty worker, not a replacement for an existing
   server. Approve network/firewall scope; no existing host or cloud plan is
   resized. Do not blindly apply the old fixed-two-host Hetzner Terraform module.
3. Select current supported Docker packages explicitly. Prepare a private copy
   of `host.example.json` with operator and Coolify deployment public keys and
   their actual SSH network allowlists. Plan first:

   ```sh
   bash prepare-host.sh plan /absolute/private/host.json
   sudo LOOMAI_OPERATOR_ADDRESS=<verified-operator-IP> bash prepare-host.sh apply /absolute/private/host.json
   ```

4. Verify a second SSH connection as the configured deployment user. Keep the
   original session and provider console available until access is confirmed.
   Host preparation backs up/rolls back its four managed files on error; it is
   not a package or whole-firewall transaction. It never resets the firewall.
5. Add the worker to the **existing production Coolify** using its trusted host
   key, dedicated SSH connection, new server UUID and its own destination.
   Run native validation; do not reassign an existing target's placement.
   For a **demo-only worker**, verify the proxy and a disposable web route
   and stop here. Do not add a Platform target or authorize customer Brains.
6. Configure scoped read-only registry access through the existing Coolify
   registry/secret path. Keep credentials out of image builds and source files.
7. Create a **new inactive Platform target profile**, referencing the existing
   control-plane credential, new server/destination and approved resource
   defaults. Reuse an existing qualified profile as a settings template, not as
   the same identity. Do not change current defaults or move current Brains.
8. Install the existing host metrics collector with a unique host ID and
   host-scoped ingest credential; add its read source to Operations/Platform.
   See `scripts/infrastructure-monitoring/README.md`. Configure and verify swap,
   disk monitoring and the chosen backup policy on the real VM. No demo or
   scheduled demo-image adoption is installed by this baseline.
   Central telemetry source registration is startup configuration in the
   existing Operations service and Platform backend; installing a collector or
   observing a local sample is not proof that the admin metrics screen includes
   the worker. Qualify that separately if restarts are outside the approved
   rollout. Docker-published ports also require forwarding-chain controls:
   UFW's incoming policy alone does not restrict their exposure.
9. Run Platform preflight and actual runtime/connector/database image pulls.
   Test DNS/TLS, resource limits, a controlled reboot and paused-service policy.
10. Deploy one disposable Brain using normal Platform publish/apply, test
    knowledge and read/write authorization with actual scoped credentials, then
    test Engage. Remove only that canary after verification. No live customer
    data, model budget reset or unapproved business write is required.
11. Activate the new target for approved placement only after acceptance.

### Remaining integration work

The current Platform target-profile API lists, patches, changes placement and
runs preflight; it does not have a create/import endpoint. The lab emits a
target-profile manifest but **does not register a target in production**.
During rollout, new-profile creation needs a reviewed administrative migration
or a small admin-only onboarding extension. Do not work around this by editing
the existing production target or disabling its authorization checks.

This module does not add automatic least-loaded-host scheduling, redistribute
existing deployments, bypass customer environment quotas, or implement full
server/data disaster recovery. Those remain separate decisions/features.
