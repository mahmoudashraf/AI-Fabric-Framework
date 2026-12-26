-- psql -X -qAt -v ON_ERROR_STOP=1 -f desk-check.sql
-- Compare the output in memory while both writers are stopped. Keep it private.
-- Do not use a successful comparison as proof of decryption or callback access.
\set ON_ERROR_STOP on
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL search_path = pg_catalog;
SET LOCAL statement_timeout = '30s';
SET LOCAL TIME ZONE 'UTC';
SET LOCAL DateStyle = 'ISO, YMD';
SET LOCAL bytea_output = 'hex';
SET LOCAL extra_float_digits = 3;
DO $$
DECLARE
    names text[];
BEGIN
    SELECT array_agg(c.relname::text ORDER BY c.relname COLLATE "C") INTO names
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname !~ '^pg_'
      AND c.relkind IN ('r','S','p','m','f');
    IF current_database() <> 'desk' OR names IS DISTINCT FROM ARRAY[
        'desk_assignment','desk_audit','desk_binding','desk_context_provider','desk_oauth_client',
        'desk_operator','desk_owner','desk_support_notification_outbox','desk_support_notification_subscription',
        'desk_support_request','desk_support_requester','desk_support_space','desk_support_ticket',
        'desk_support_ticket_episode','desk_support_ticket_event','desk_support_ticket_operation',
        'desk_support_ticket_tombstone','desk_workspace','flyway_schema_history','inbox_callback_outbox',
        'inbox_conversation','inbox_dispatch_receipt','inbox_message','inbox_operator_operation'
    ] OR (SELECT count(*) FROM pg_tables WHERE schemaname='public') <> 24 THEN
        RAISE EXCEPTION 'Desk database layout changed; review before moving data';
    END IF;
END $$;

-- Row order can change in pg_restore. Include duplicates, empty tables and nulls.
SELECT format($sql$
    SELECT %L, count(*), encode(sha256(convert_to(coalesce(
        string_agg(row_digest, '' ORDER BY row_digest COLLATE "C"), ''), 'UTF8')), 'hex')
    FROM (SELECT encode(sha256(convert_to(to_jsonb(r)::text, 'UTF8')), 'hex') AS row_digest
          FROM public.%I r) rows
$sql$, tablename, tablename)
FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename COLLATE "C"
\gexec
ROLLBACK;
