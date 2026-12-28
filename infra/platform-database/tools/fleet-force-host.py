#!/usr/bin/env python3
"""Platform operator step on the managed Docker host. No Runtime API or review replay."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import time
from pathlib import Path
from urllib.parse import urlsplit


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def docker(*args, data=None):
    out = subprocess.run(["docker", *args], capture_output=True, input=data, text=True, timeout=45)
    require(out.returncode == 0, "Host check or transaction refused; keep starts closed")
    return out.stdout.strip()


def inspect(cid):
    unit, = json.loads(docker("inspect", cid))
    require(unit["Id"] == cid and unit["State"]["Status"] == "running"
            and unit["State"]["Health"]["Status"] == "healthy"
            and not unit["HostConfig"]["Privileged"] and not unit["HostConfig"]["PortBindings"],
            "Unexpected container or isolation")
    return unit


def env(unit):
    return dict(s.split("=", 1) for s in unit["Config"]["Env"] if "=" in s)


def sql(db, statement):
    return docker("exec", "-i", db, "sh", "-c",
                  'exec psql -XqAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"', data=statement)


def sole_writer_gone(app, db, scope):
    for cid in docker("ps", "-aq", "--no-trunc").splitlines():
        unit, = json.loads(docker("inspect", cid))
        if not unit["State"]["Running"] and not unit["State"]["Restarting"]:
            continue
        values = env(unit)
        require(unit["Id"] != scope["runtime"]
                and (unit["Config"]["Labels"] or {}).get("com.docker.compose.project") != app
                and values.get("PLATFORM_DEPLOYMENT_ID") != scope["brain"]
                and values.get("AI_FABRIC_RUNTIME_DEPLOYMENT_ID") != scope["brain"]
                and db not in values.get("SPRING_DATASOURCE_URL", ""), "Old writer still present")


def release_check(scope):
    if not scope.get("idle_without_worker"):
        return f"EXISTS (SELECT 1 FROM loomai_worker_release WHERE release_id='{scope['release']}')"
    # A Brain that has never started a worker has no release row. The live container
    # identifies the release; independently require a dedicated, idle database.
    return f"""EXISTS (SELECT 1 FROM provider_budget_approval)
        AND NOT EXISTS (SELECT 1 FROM provider_budget_approval
            WHERE deployment_id IS DISTINCT FROM '{scope["brain"]}'
               OR target_profile_id IS DISTINCT FROM '{scope["target"]}')
        AND NOT EXISTS (SELECT 1 FROM loomai_worker_release)
        AND NOT EXISTS (SELECT 1 FROM loomai_worker_run)
        AND NOT EXISTS (SELECT 1 FROM ai_specialist_execution
            WHERE completed_at IS NULL OR goal_notification_pending)
        AND NOT EXISTS (SELECT 1 FROM ai_specialist_chain_execution WHERE completed_at IS NULL)"""


def abandon(scope, authorization):
    # This is a scheduling boundary, never a claim that an external action failed or succeeded.
    # Keep only opaque journal fingerprints; business results, grants and billing are untouched.
    return f"""
BEGIN;
SET LOCAL lock_timeout='3s';
SET LOCAL statement_timeout='15s';
LOCK TABLE loomai_worker_release, loomai_worker_run, ai_specialist_execution,
    ai_specialist_chain_execution IN ACCESS EXCLUSIVE MODE;
{"LOCK TABLE provider_budget_approval IN SHARE MODE;" if scope.get("idle_without_worker") else ""}
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid()
             AND backend_type='client backend')
     OR NOT ({release_check(scope)})
  THEN RAISE EXCEPTION 'writer or scope changed'; END IF;
END $$;
CREATE TABLE IF NOT EXISTS loomai_fleet_abandonment (
    authorization_hash char(64) PRIMARY KEY, release_id varchar(160) NOT NULL UNIQUE,
    abandoned_at timestamptz NOT NULL DEFAULT now(), pending_count bigint NOT NULL,
    expired_markers bigint NOT NULL, execution_count bigint NOT NULL, work_digest char(64) NOT NULL);
UPDATE loomai_worker_release SET draining=true WHERE release_id='{scope["release"]}';
WITH removed AS (
    DELETE FROM loomai_worker_run WHERE due<>9223372036854775807 OR purge_after=9223372036854775807
    RETURNING ref, due, purge_after, payload
), stopped AS (
    UPDATE ai_specialist_execution SET status='CANCELLED', failure_reason='FLEET_ABANDONED_UNCONFIRMED',
      completed_at=now(), updated_at=now(), lease_owner=NULL, lease_until=NULL,
      goal_notification_pending=false, next_eligible_at=NULL, version=version+1
    WHERE completed_at IS NULL AND status NOT IN ('SUCCEEDED','FAILED','CANCELLED','EXPIRED')
    RETURNING invocation_id
), chains AS (
    UPDATE ai_specialist_chain_execution SET status='CANCELLED', failure_reason='FLEET_ABANDONED_UNCONFIRMED',
      completed_at=now(), updated_at=now(), lease_owner=NULL, lease_until=NULL, version=version+1
    WHERE completed_at IS NULL AND status NOT IN ('SUCCEEDED','FAILED','CANCELLED','EXPIRED')
    RETURNING execution_id
), refs AS (
    SELECT 'w:'||ref||':'||encode(sha256(convert_to(payload,'UTF8')),'hex') AS value FROM removed
    UNION ALL SELECT 's:'||invocation_id FROM stopped UNION ALL SELECT 'c:'||execution_id FROM chains
)
INSERT INTO loomai_fleet_abandonment(authorization_hash,release_id,pending_count,expired_markers,execution_count,work_digest)
SELECT '{authorization}', '{scope["release"]}', (SELECT count(*) FROM removed),
    (SELECT count(*) FROM removed WHERE due=9223372036854775807 AND purge_after=9223372036854775807),
    (SELECT count(*) FROM stopped)+(SELECT count(*) FROM chains),
    encode(sha256(convert_to(coalesce(string_agg(value,',' ORDER BY value),''),'UTF8')),'hex') FROM refs
RETURNING json_build_object('pending',pending_count,'markers',expired_markers,'executions',execution_count,'digest',work_digest);
COMMIT;
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=["prepare", "abandon"])
    for name in ("brain", "target", "release", "runtime", "database", "image", "application", "postgres", "item"):
        parser.add_argument("--"+name, required=True)
    parser.add_argument("--authorization")
    parser.add_argument("--idle-without-worker", action="store_true",
                        help="Only for a verified idle Brain with no worker journal or registrations")
    args = parser.parse_args()
    scope = vars(args).copy()
    del scope["phase"], scope["authorization"], scope["idle_without_worker"]
    require(os.geteuid() == 0 and all(re.fullmatch(r"[a-zA-Z0-9_-]{1,128}", v)
            for k,v in scope.items() if k != "image") and re.fullmatch(r"sha256:[0-9a-f]{64}", args.image)
            and re.fullmatch(r"rel-[a-f0-9]{8}",args.release) and re.fullmatch(r"item-[a-f0-9-]{36}",args.item),
            "Invalid host scope")
    if args.idle_without_worker:
        scope["idle_without_worker"] = True
    os.umask(0o077)
    path = Path("/run") / ("loomai-fleet-"+args.item)
    db = inspect(args.database)
    require(db["Config"]["Labels"].get("com.docker.compose.project") == args.postgres,
            "Database identity changed")
    if args.phase == "prepare":
        unit = inspect(args.runtime)
        values = env(unit)
        require(values.get("PLATFORM_DEPLOYMENT_ID") == args.brain
                and values.get("PLATFORM_TARGET_PROFILE_ID") == args.target
                and values.get("PLATFORM_DEPLOYMENT_RELEASE_ID") == args.release
                and values.get("COOLIFY_RESOURCE_UUID") == args.application
                and values.get("PLATFORM_COOLIFY_SERVICE_ROLE") == "runtime"
                and unit["Image"] == args.image
                and urlsplit(values.get("SPRING_DATASOURCE_URL", "").removeprefix("jdbc:")).hostname == args.postgres,
                "Writer does not match the approved database or release")
        require(sql(args.database, f"SELECT ({release_check(scope)})::int;") == "1",
                "Unknown source release")
        with path.open("x") as f:
            json.dump(scope, f, sort_keys=True)
        print("Prepared exact writer and database")
        return
    require(args.authorization and re.fullmatch("[0-9a-f]{64}",args.authorization)
            and path.is_file() and not path.is_symlink() and path.stat().st_uid == 0
            and 0 <= time.time()-path.stat().st_mtime < 1800 and json.loads(path.read_text()) == scope,
            "Fresh host preparation and approved Fleet authorization digest required")
    sole_writer_gone(args.application, args.postgres, scope)
    receipt = json.loads(sql(args.database, abandon(scope, args.authorization)))
    sole_writer_gone(args.application, args.postgres, scope)
    print(json.dumps(dict(receipt, authorization=args.authorization, state="ABANDONED_UNCONFIRMED",
                          scope=hashlib.sha256(path.read_bytes()).hexdigest()), sort_keys=True))


if __name__ == "__main__":
    main()
