\set ON_ERROR_STOP on
-- Run once on a NEW staging instance. Never supply passwords in this file or psql arguments.
SELECT current_database()='postgres' AND current_user='loomai_dba'
   AND current_setting('server_version_num')::int BETWEEN 160000 AND 189999
   AND NOT EXISTS (SELECT FROM pg_database WHERE datname IN ('loomai_staging','operations'))
   AND (inet_server_addr() IS NULL OR (
      :'HOST' ~ '^loomai-staging-control\.[a-z0-9]+\.eu-north-1\.rds\.amazonaws\.com$'
      AND (SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid())
      AND current_setting('server_version_num')::int >= 180006
   )) AS approved \gset
\if :approved
\else
  \echo 'Wrong endpoint, role or existing database'
  DO $$ BEGIN RAISE EXCEPTION 'Staging database guard failed'; END $$;
\endif

BEGIN;
CREATE ROLE platform_owner NOLOGIN;
CREATE ROLE operations_owner NOLOGIN;
CREATE ROLE platform_migrate LOGIN NOINHERIT CONNECTION LIMIT 2;
CREATE ROLE operations_migrate LOGIN NOINHERIT CONNECTION LIMIT 2;
CREATE ROLE staging_service LOGIN NOINHERIT CONNECTION LIMIT 16;
CREATE ROLE operations_service LOGIN NOINHERIT CONNECTION LIMIT 10;
GRANT platform_owner TO platform_migrate, loomai_dba WITH INHERIT FALSE;
GRANT operations_owner TO operations_migrate, loomai_dba WITH INHERIT FALSE;
COMMIT;

CREATE DATABASE loomai_staging OWNER platform_owner TEMPLATE template0 ENCODING 'UTF8';
CREATE DATABASE operations OWNER operations_owner TEMPLATE template0 ENCODING 'UTF8';

BEGIN;
SET LOCAL ROLE platform_owner;
REVOKE ALL ON DATABASE loomai_staging FROM PUBLIC;
GRANT CONNECT ON DATABASE loomai_staging TO platform_migrate, staging_service;
SET LOCAL ROLE operations_owner;
REVOKE ALL ON DATABASE operations FROM PUBLIC;
GRANT CONNECT ON DATABASE operations TO operations_migrate, operations_service;
RESET ROLE;
ALTER ROLE staging_service IN DATABASE loomai_staging SET search_path = public;
ALTER ROLE operations_service IN DATABASE operations SET search_path = public;
COMMIT;
-- The four login roles have NO PASSWORD. Use psql \password over a verified
-- connection for independent, randomly generated passwords. Disable migration
-- logins again as soon as the operation and privilege verification are complete.
