"""V252 -> V253 upgrade for the verified staging installation."""
from datetime import datetime, timedelta, timezone
import fcntl
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys

ROOT = Path('/etc/loomai/staging-candidate')


def upgrade(rds, master, image):
    m, require = rds['m'], rds['require']
    login = rds['credentials']('platform', True)
    host, database, role, password = login
    sql = rds['psql']
    require((database, role) == ('loomai_staging', 'platform_migrate') and master[0] == host,
            'Unexpected migration destination')
    require(sql(master, """SELECT current_database()='postgres' AND current_user='loomai_dba'
               AND (SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid())
               AND NOT EXISTS(SELECT FROM pg_stat_activity WHERE datname='loomai_staging')
               AND NOT EXISTS(SELECT FROM pg_db_role_setting WHERE setrole='platform_migrate'::regrole)
               AND (SELECT NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb
                  AND pg_has_role(oid,'platform_owner','MEMBER') AND NOT pg_has_role(oid,'operations_owner','MEMBER')
                    FROM pg_roles WHERE rolname='platform_migrate');""", readonly=True) == 't',
            'Writer, default role, or migration identity changed')
    service = rds['credentials']('platform')
    base = json.loads(sql(service, m['INVENTORY'], readonly=True))
    require(base == m['reviewed_catalog']('platform', '252'), 'Unexpected initial database schema')
    until = (datetime.now(timezone.utc) + timedelta(minutes=5)).isoformat()
    try:
        sql(master, f"""BEGIN;
            ALTER ROLE platform_migrate IN DATABASE loomai_staging SET role=platform_owner;
            ALTER ROLE platform_migrate WITH LOGIN VALID UNTIL '{until}'; COMMIT;""")
        # RESET restores the configured owner. NONE inspects TLS as the actual login.
        require(sql(login, """SELECT current_database()='loomai_staging' AND current_user='platform_owner'
            AND session_user='platform_migrate';
            SET ROLE NONE;
            SELECT session_user=current_user AND session_user='platform_migrate'
                AND (SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid());
            SET ROLE platform_owner;
            SELECT current_user='platform_owner';""", readonly=True) == 't\nt\nt',
            'Migration owner or TLS verification failed')
        jdbc = f'jdbc:postgresql://{host}:5432/loomai_staging?sslmode=verify-full&sslrootcert=/ca.pem&connectTimeout=5'
        process = subprocess.run(['docker','run','--rm','-i','--pull=never','--network=bridge',
            '--read-only','--cap-drop=ALL','--security-opt=no-new-privileges','--log-driver=none',
            '--tmpfs=/tmp:size=96m','--memory=600m','--memory-swap=600m','--cpus=1',
            '--mount',f"type=bind,src={rds['CA']},dst=/ca.pem,readonly",'--entrypoint=java',image,
            '-Xmx320m','-jar','/app/platform-backend.jar','--migrate-installation-database',jdbc,role],
            input=password.encode(),capture_output=True,timeout=155)
        if process.returncode:
            reasons = ('checksum mismatch','Unsupported Database','permission denied','out of order',
                       'Unable to obtain connection','Validate failed','SSL error','out of memory')
            failure = next((r for r in reasons if r.lower().encode() in (process.stdout+process.stderr).lower()),'failed')
            raise RuntimeError('Migration process: '+failure)
        require(json.loads(sql(login,m['INVENTORY'],readonly=True)) == m['reviewed_catalog']('platform','253'),
                'Unexpected migrated schema')
        require(sql(login, """SELECT NOT EXISTS(SELECT FROM public.flyway_schema_history WHERE NOT success)
            AND (SELECT array_agg(version::text ORDER BY installed_rank) FROM public.flyway_schema_history
              WHERE installed_rank>(SELECT installed_rank FROM public.flyway_schema_history WHERE version='252'))
              =ARRAY['253']
            AND (SELECT count(*) FROM platform_fleet_gate WHERE slot=1 AND active_run IS NULL)=1
            AND NOT EXISTS(SELECT FROM platform_fleet_claim)
            AND (SELECT count(*) FROM platform_local_installation WHERE id='local' AND NOT initialized)=1;""",
            readonly=True)=='t','Unexpected migration result')
        sql(login, """BEGIN;
          REVOKE ALL ON platform_fleet_run, platform_fleet_release, platform_fleet_claim, platform_fleet_evidence,
            platform_fleet_item, platform_fleet_gate FROM staging_service;
          GRANT SELECT,INSERT ON platform_fleet_release, platform_fleet_evidence TO staging_service;
          GRANT SELECT,INSERT,UPDATE ON platform_fleet_run, platform_fleet_item TO staging_service;
          GRANT SELECT,UPDATE ON platform_fleet_gate TO staging_service;
          GRANT SELECT,INSERT,DELETE ON platform_fleet_claim TO staging_service;
          COMMIT;""")
        require(sql(service, """SELECT has_table_privilege('platform_local_installation','SELECT')
          AND NOT has_table_privilege('platform_fleet_evidence','UPDATE,DELETE')
          AND NOT has_table_privilege('platform_fleet_release','UPDATE,DELETE')
          AND has_table_privilege('platform_fleet_gate','UPDATE')
          AND NOT has_table_privilege('flyway_schema_history','INSERT,UPDATE,DELETE')
          AND NOT has_schema_privilege('public','CREATE')
          AND NOT has_database_privilege('operations','CONNECT');""",readonly=True)=='t',
          'Runtime role boundary changed')
    finally:
        sql(master,'ALTER ROLE platform_migrate NOLOGIN;')
        sql(master,'ALTER ROLE platform_migrate IN DATABASE loomai_staging RESET role;')
        require(sql(master,"SELECT NOT rolcanlogin FROM pg_roles WHERE rolname='platform_migrate';",
                    readonly=True)=='t','Check migration role')
    print('Staging migration 253 verified, service boundaries intact, migration login disabled')


def main():
    os.umask(0o077)
    os.chdir(ROOT)
    rds = runpy.run_path('control-1083/tools/staging-rds.py')
    rds['require_cloud']()
    require = rds['require']
    request = json.load(sys.stdin)
    image = request['image']
    require(re.fullmatch('ghcr.io/mahmoudashraf/loomai-platform-backend@sha256:[a-f0-9]{64}',image),
            'Expected immutable Platform image')
    row, = json.loads(rds['run']('docker','image','inspect',image))
    require(image in row['RepoDigests'] and row['Architecture']=='amd64' and
            row['Config']['Labels']['org.opencontainers.image.revision']==request['revision'],
            'Unexpected revision')
    master = (rds['route']['endpoint'](request['host']),'postgres','loomai_dba',request['password'])
    with open('.stage-next.lock','a') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX | fcntl.LOCK_NB)
        upgrade(rds,master,image)


if __name__=='__main__':
    main()
