# Additional deployment host: local qualification

Date: 1 December 2026. Scope: local Docker Desktop only.

## Result

**Local host/controller interoperability passed. Production rollout is not
performed or certified by this record.**

Implemented reusable host planning/rendering and an explicit Ubuntu24.04
host-local preparation script under `infra/coolify/deployment-host/`.
The test environment used a real Coolify4.7.9 controller and a separate Ubuntu
worker running its own Docker27.5.1 daemon. It did not mount the laptop Docker
socket or reuse production keys, tokens, databases or customer configuration.
The older engine version is a compatibility fixture, not a production pin.

Observed successful checks:

- Native Coolify API authentication and server/private-key registration.
- SSH host-key pinning, non-root user, and OS/Docker/Compose validation.
- A new destination, project and environment on the selected worker.
- Prebuilt Nginx image deployment through the actual Coolify deployment queue.
- Configured64MiB container memory limit present after deployment and restart.
- Native Traefik route serving HTTP to the configured Host header.
- Worker restart with essential application restoration and unchanged SSH host key.
- Intentionally paused container remaining stopped with restart policy `no`.
- SSH password authentication/root login disabled in actual `sshd -T` output.
- Repeated baseline render making no configuration changes.
- Actual Platform preflight/HTTP client accepting the lab server/destination and
  rejecting an unrelated destination, with repository/secret lookup mocked only
  to avoid touching a Platform database or production secret store.

Automated test results:

- Python host baseline:11 test methods, allpassed (including17 invalid-input
  subcases, unknown-field rejection, symlink boundaries, invalid existing JSON,
  key preservation, unrelated Docker option preservation, modes and idempotence).
- Java:50 CoolifyApiClient tests +6 resolver tests +1 opt-in native local
  integration test =57 passed,0 failures/errors/skips in the qualified run.
- Both shell entry points pass `bash -n`.

## Findings resolved in the fixture

1. Coolify rejects its predefined root password unless it has mixed case,
   symbols and numbers. Fixed the generated lab credential, retaining it private.
2. Coolify's deployments-only role requires a usable dedicated build server.
   Used normal native role `both` with a prebuilt image; no source build or paid
   server was created. Production onboarding must preserve this distinction.
3. Direct nested `dockerd` startup left cgroup controllers in threaded mode and
   failed the memory-limited container. The official Docker-in-Docker wrapper
   enables delegation before startup; repeating the limited deployment passed.
   No memory-limit removal or Platform/Framework bypass was used.
4. Persisted the worker's lab SSH host key so recreation/restart does not require
   silently resetting Coolify trust. No real operator key was replaced.

The initial failed deployment and full diagnostics are retained privately.
Success is a later verified result, not deletion of the earlier failure.

## Not yet verified

- Fresh physical/VM installation of the host apply script, package availability
  for the reviewed production pin, real systemd boot/reboot and UFW/cloud firewall.
- Public DNS/TLS, swap configuration, production registry credentials, backups,
  monitoring registration, disk throughput and capacity/load qualification.
- Real Smart Brain compilation/publish/apply, knowledge indexing, chat/read/write
  authorization and Engage on this new destination. The deployment smoke used a
  public non-AI image; it made no provider/model call or paid test-budget change.
- Production target-profile creation. Current API lacks create/import; a reviewed
  new administrative record or narrowly scoped onboarding extension is needed.
  The emitted local target manifest is inactive and was never imported into prod.
- Automatic host selection, load balancing or migration of existing Brains.

See the source README's rollout checklist. Do not reassign the existing
production target, clone control-plane databases, apply stale two-host Terraform,
start Framework demos, or resize/buy infrastructure as part of this lab.

## Evidence and cleanup

`2026-12-01_QUALIFICATION.json` is a sanitized observed report. Credentials,
UUID receipts, raw failure logs and the generated SSH key remain in the private
lab folder. No production or staging mutation was made by this task.

Only this lab's labelled containers/networks/volumes were removed after recording
evidence because local disk space was limited. Verified no lab containers remain;
free local disk increased from about2.8GiB to6.7GiB. Source files/images remain,
and private credentials/receipts were archived rather than reused. Existing
developer containers and unrelated changes were not removed. Full lab
instructions are in the source module README.
