> Public example: the account, host and resource identifiers are placeholders, not a live deployment configuration. Do not apply these values.

# Private production database access

**Frankfurt: prepared, not provisioned.** For the separate Stockholm
installation use the [pilot runbook](../production-stockholm/README.md).
Only the Platform API and Deployment Operations
are clients. Keep the authoring runtime, Brain databases, retrieval stores,
workers, Desk, staging and demos out of this network. This is not a VPN for
the entire server. See the [cost estimate](../../README.md) and the separate
[production release and migration gates](../../../../platform-database/PRODUCTION.md).

The gateway uses a dedicated public IPv4 for an encrypted forwarding service,
not a public database. One verified production egress IPv4 can reach TCP 2222
with a dedicated client key. The gateway can initiate TCP 5432 only to the
database security group. OpenSSH also restricts the destination to the exact
RDS endpoint. The original PostgreSQL TLS connection, hostname verification
and separate database logins run **through** the forwarder. No database
password, TLS private key, SSH private key from a client, instance profile,
login shell, remote port forwarding or operator key pair belongs on the gateway.
This single path and the database without a standby can both cause downtime.

## Offline tests

From the repository root, keep Terraform data outside Git. Use the committed
provider lock. No real account or state is needed for mock plans.

```sh
export TF_DATA_DIR="$(mktemp -d)"
access=infra/aws/platform-database/modules/production-access
lab="$(mktemp -d)"
cp -R "$access/." "$lab/"
cp infra/aws/platform-database/environments/production-access/.terraform.lock.hcl "$lab/"
terraform -chdir="$lab" init -backend=false -lockfile=readonly
terraform -chdir="$lab" validate
terraform -chdir="$lab" test
node --test infra/aws/platform-database/test/*.test.mjs
python3 -B infra/platform-database/test/test_stockholm_link.py
docker run --rm --pull=never --network none \
  --add-host db.example.invalid:127.0.0.1 \
  --tmpfs /run --tmpfs /etc/loomai \
  --mount type=bind,src="$PWD/$access/forward.sh.tftpl",target=/lab/forward.sh.tftpl,readonly \
  --mount type=bind,src="$PWD/infra/aws/platform-database/test/gateway-lab.sh",target=/lab/check,readonly \
  --entrypoint /bin/bash loomai-host-lab-worker:latest /lab/check
```

The Docker test requires the existing local host lab image. It generates
temporary keys, uses the actual server configuration and a synthetic TLS
listener, and replaces the init manager and console output. It does not
qualify Amazon Linux startup, real RDS, throughput, failover or reconnection.

## Separate approvals and state

1. Confirm the intended project, approved cost and region with the owner.
   [Paid access](https://docs.aws.amazon.com/accounts/latest/reference/upgrade-account.html)
   and [advanced features](https://docs.aws.amazon.com/accounts/latest/reference/activate-advanced-features.html)
   are owner decisions. The latter is irreversible. Never upgrade the
   account from the installer. Check the short-lived identity and run:

   ```sh
   node infra/aws/platform-database/preflight.mjs production ACCOUNT_ID 18.6 eu-central-1 single-az dedicated-gateway
   ```

   Stop on denial or unreviewed drift. With no instance,
   `privateDatabaseVerified` must be false. No preflight permits cutover.
   Verify account quotas, pricing, notifications and approved spending first.
2. Use separate encrypted, locked production state keys in Frankfurt for
   `production-access` and `production`, distinct from staging and backups.
   Use the reviewed backend bucket and `allowed_account_ids` for each.
   Review saved plans independently; never apply from an unreviewed directory.
   First configure only `account_id` in `production-access`. Leave `gateway`
   null. Check 10.219.41.0/24 does not overlap existing or planned routes.
   Expect two private subnets, no public address, compute or internet route.
3. After approval, pass just the `network` output to the database root,
   alongside the same account, confirmed notification topic, reviewed engine
   version and `production_single_az = true`. Do not use remote-state access.
   Require deletion protection, 35-day automatic backups, 35-day protected
   archives, encryption and only 10.219.41.10/32 as a database source.
   Review availability and pricing before creating anything. With the empty
   database available, rerun the preflight. Require `privateDatabaseVerified`
   true. Verify its security group is not shared and there are no existing
   resources using the reserved address.
4. For the second access plan, verify actual egress from **both** services.
   If addresses differ, stop. Do not broaden the allowlist. Verify the
   reviewed Amazon Linux 2023 ARM64 AMI is current, patched and available,
   and t4g.nano is offered in the database zone. Set `gateway` in private
   variables to the following object, replacing placeholders:

   ```hcl
   gateway = {
     ami_id      = "<reviewed Amazon image ID>"
     client_ipv4 = "<verified production egress IPv4, no prefix>"
     public_key  = "ssh-ed25519 <dedicated public key only, no comment>"
   }
   ```

   Generate the matching key on the approved client, not in Terraform.
   Review the plan for exactly one new host, one encrypted 8 GiB root
   volume and one Elastic IP. The two existing subnets and database must
   not change. Confirm only the gateway subnet has an internet route. No
   NAT gateway, additional public IP, load balancer or managed VPN.

## Verify before traffic

- Check instance status and the current instance ID against the approved
  plan. Through authenticated EC2 console output obtain the
  `LOOMAI_FORWARD_HOST` public key, **not** the normal OS SSH host key.
  Pin it as `[GATEWAY_IP]:2222 ssh-ed25519 ...` in a dedicated known-hosts
  file. Stop if the marker is missing or ambiguous. Never trust first use.
- Test in an isolated copy of each approved service network namespace.
  Use a supervised, unprivileged forwarder with only its own read-only
  credentials, no Docker socket, no published ports and a loopback listener.
  Resolve the exact RDS hostname to loopback **only within that client**.
  The gateway resolves the real hostname independently. Do not alter host
  DNS, other containers or the JDBC hostname. Example invocation with
  reviewed variables:

  ```sh
  ssh -F /dev/null -NT -p 2222 -i "$CLIENT_KEY" \
    -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes \
    -o UserKnownHostsFile="$PIN_FILE" -o ExitOnForwardFailure=yes \
    -o ServerAliveInterval=15 -o ServerAliveCountMax=3 \
    -L "127.0.0.1:5432:$RDS_ENDPOINT:5432" "ec2-user@$GATEWAY_IP"
  ```

- Require `sslmode=verify-full`, the reviewed RDS CA and original endpoint.
  Check actual queries from both clients, wrong-name and wrong-key denial,
  no worker or unrelated container access, service-role separation and
  negative shell, other-destination and reverse-forward tests. A listening
  port is not a health check. Check CPU credits, memory, throughput, query
  latency, reconnect on gateway and client restart, alarms, restore and
  rollback before approving any user data or writer change.
- Plan immutable replacement to patch the gateway. Pin a newly reviewed
  AMI and replace only the gateway in a maintenance window. Its public
  address should be retained, but rotate and recheck the host pin before
  resuming traffic. A replacement interrupts all connections. If it fails,
  use the previously approved AMI and configuration with a freshly verified
  pin. Never expose RDS as a fallback or revert a database with new writes.
