\set ON_ERROR_STOP on
-- One-time bootstrap. The caller must verify the account, RDS resource, TLS
-- hostname and private network. No shared server or staging installation.
SELECT current_user='loomai_dba' AND current_database()='postgres'
  AND current_setting('server_version_num')::int=180006
  AND :'HOST' ~ '^loomai-production-control\.[a-z0-9]+\.eu-north-1\.rds\.amazonaws\.com$'
  AND inet_server_addr() <<= '10.219.41.0/24'::cidr
  AND inet_client_addr()='10.219.41.10'::inet
  AND (SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid())
  AND NOT EXISTS (SELECT FROM pg_database WHERE NOT datistemplate AND datname NOT IN ('postgres','rdsadmin'))
  AS reviewed \gset
\if :reviewed
\else
  DO $$ BEGIN RAISE EXCEPTION 'Stop: wrong endpoint, client or existing data'; END $$;
\endif

BEGIN;
CREATE ROLE platform_owner NOLOGIN;
CREATE ROLE operations_owner NOLOGIN;
CREATE ROLE platform_service NOLOGIN NOINHERIT CONNECTION LIMIT 16;
CREATE ROLE operations_service NOLOGIN NOINHERIT CONNECTION LIMIT 10;
CREATE ROLE platform_migrate NOLOGIN NOINHERIT CONNECTION LIMIT 2;
CREATE ROLE operations_migrate NOLOGIN NOINHERIT CONNECTION LIMIT 2;
GRANT platform_owner TO platform_migrate, loomai_dba WITH INHERIT FALSE;
GRANT operations_owner TO operations_migrate, loomai_dba WITH INHERIT FALSE;
COMMIT;
CREATE DATABASE platform OWNER platform_owner TEMPLATE template0 ENCODING 'UTF8';
CREATE DATABASE operations OWNER operations_owner TEMPLATE template0 ENCODING 'UTF8';
BEGIN;
SET LOCAL ROLE platform_owner;
REVOKE ALL ON DATABASE platform FROM PUBLIC;
GRANT CONNECT ON DATABASE platform TO platform_migrate, platform_service;
SET LOCAL ROLE operations_owner;
REVOKE ALL ON DATABASE operations FROM PUBLIC;
GRANT CONNECT ON DATABASE operations TO operations_migrate, operations_service;
RESET ROLE;
ALTER ROLE platform_service IN DATABASE platform SET search_path = public;
ALTER ROLE operations_service IN DATABASE operations SET search_path = public;
ALTER ROLE platform_migrate IN DATABASE platform SET role = platform_owner;
ALTER ROLE operations_migrate IN DATABASE operations SET role = operations_owner;
COMMIT;
