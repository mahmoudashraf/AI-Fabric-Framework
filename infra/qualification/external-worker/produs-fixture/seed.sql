-- ProdUS 010.82 | synthetic scanner review qualification, PostgreSQL / psql.
-- Use a NEW disposable local database named produs_01082_qualification, never
-- a clone, shared store or production database. Apply db.changelog-master.yaml
-- through V036 in public first. Stop the app and migrator; use a fresh session.
-- Run once per database. To repeat, provision another empty migrated database.
--
-- Example from this directory, over a local Unix socket (fictional inputs only):
-- psql -X -d produs_01082_qualification -v owner_subject=qual-01082-owner \
--   -v owner_email=owner-01082@example.invalid -v unrelated_subject=qual-01082-other \
--   -f seed.sql
-- Subjects map to users.supabase_id, NOT users.id. Use qual-01082-* labels or
-- synthetic v4 UUIDs starting with 01082000. No sign-in, worker or grant is issued.
\set ON_ERROR_STOP on
\set ON_ERROR_ROLLBACK off
BEGIN;
SET LOCAL search_path = pg_catalog, pg_temp;
SET LOCAL TIME ZONE 'UTC';

DO $guard$
DECLARE
    rel record;
    populated boolean;
    actual_ids uuid[];
    expected_ids uuid[];
BEGIN
    IF current_database() <> 'produs_01082_qualification'
       OR inet_client_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)
       OR inet_server_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)
       OR EXISTS (SELECT FROM pg_stat_activity
                  WHERE datname = current_database() AND pid <> pg_backend_pid()) THEN
        RAISE EXCEPTION 'Requires sole local access to disposable produs_01082_qualification';
    END IF;

    -- Refuse concurrent writes through commit. Never read foreign tables.
    FOR rel IN
        SELECT n.nspname, c.relname, c.relkind, c.oid
        FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname NOT IN ('pg_catalog', 'information_schema')
          AND n.nspname !~ '^pg_' AND c.relkind IN ('r', 'p', 'f', 'm')
        ORDER BY n.nspname, c.relname
    LOOP
        IF rel.nspname <> 'public' OR rel.relkind <> 'r' THEN
            RAISE EXCEPTION 'Expected only ordinary ProdUS tables in public';
        END IF;
        EXECUTE format('LOCK TABLE ONLY public.%I IN SHARE ROW EXCLUSIVE MODE NOWAIT', rel.relname);
        -- Stock migrations need FK triggers, not custom hooks or filtered reads.
        IF EXISTS (SELECT FROM pg_class WHERE oid = rel.oid AND (relrowsecurity OR relhasrules))
           OR EXISTS (SELECT FROM pg_trigger WHERE tgrelid = rel.oid AND NOT tgisinternal) THEN
            RAISE EXCEPTION 'Unexpected row security, rule or trigger on public.%', rel.relname;
        END IF;
        IF rel.relname NOT IN ('databasechangelog', 'databasechangeloglock',
                               'service_categories', 'service_modules', 'service_dependencies') THEN
            EXECUTE format('SELECT EXISTS (SELECT FROM ONLY public.%I)', rel.relname) INTO populated;
            IF populated THEN
                RAISE EXCEPTION 'Not a fresh database: public.% contains rows', rel.relname;
            END IF;
        END IF;
    END LOOP;

    -- 96 YAML changesets plus review changesets 3500 and 3600. No MARK_RAN.
    IF (SELECT locked FROM public.databasechangeloglock WHERE id = 1) IS DISTINCT FROM false
       OR (SELECT count(*) <> 98 OR count(DISTINCT id) <> 98
                  OR NOT bool_and(author = 'produs' AND exectype = 'EXECUTED')
                  OR count(*) FILTER (WHERE id IN ('3500', '3600')) <> 2
           FROM public.databasechangelog)
       OR EXISTS (
           SELECT FROM generate_series(1, 36) AS v(num)
           WHERE NOT EXISTS (
               SELECT FROM public.databasechangelog
               WHERE starts_with(filename, 'db/changelog/V' || lpad(v.num::text, 3, '0') || '__')
           )
       ) THEN
        RAISE EXCEPTION 'Expected the complete, unlocked ProdUS V001-V036 Liquibase baseline';
    END IF;

    -- V002 changesets 106-108 populate these three tables even on a fresh DB.
    FOR rel IN
        SELECT * FROM (VALUES ('service_categories', 101, 108),
                              ('service_modules', 201, 214),
                              ('service_dependencies', 301, 305)) AS seeds(tbl, lo, hi)
    LOOP
        EXECUTE format('SELECT array_agg(id ORDER BY id) FROM public.%I', rel.tbl) INTO actual_ids;
        SELECT array_agg(('00000000-0000-0000-0000-000000000' || i)::uuid ORDER BY i)
        INTO expected_ids FROM generate_series(rel.lo, rel.hi) AS ids(i);
        IF actual_ids IS DISTINCT FROM expected_ids THEN
            RAISE EXCEPTION 'Unexpected V002 baseline in public.%', rel.tbl;
        END IF;
    END LOOP;
END;
$guard$;

-- Quoted psql literals only. Missing variables stop the script before any insert.
WITH subjects(subject) AS (VALUES (:'owner_subject'), (:'unrelated_subject'))
SELECT count(DISTINCT lower(subject)) = 2
       AND bool_and(subject ~ '^(qual-01082-[a-zA-Z0-9_-]{1,64}|01082000-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12})$')
       AND :'owner_email' ~ '^[a-zA-Z0-9][a-zA-Z0-9._+-]{0,63}@example[.]invalid$'
       AND lower(:'owner_email') <> 'unrelated-01082@example.invalid' AS inputs_ok
FROM subjects
\gset
\if :inputs_ok
\else
    DO $$ BEGIN RAISE EXCEPTION 'Use distinct fictional subjects and a unique @example.invalid owner email'; END; $$;
\endif

-- Stable 01082 IDs: 01/02 principals, 10 product, 20-22 scan chain,
-- 31/32 evidence (the review inputs), 41/42 corresponding findings.
\set owner_id      01082000-0000-4000-8000-000000000001
\set unrelated_id  01082000-0000-4000-8000-000000000002
\set product_id    01082000-0000-4000-8000-000000000010
\set source_id     01082000-0000-4000-8000-000000000020
\set scan_id       01082000-0000-4000-8000-000000000021
\set tool_id       01082000-0000-4000-8000-000000000022
\set eligible_id   01082000-0000-4000-8000-000000000031
\set hidden_id     01082000-0000-4000-8000-000000000032
\set finding_id    01082000-0000-4000-8000-000000000041
\set hidden_finding_id 01082000-0000-4000-8000-000000000042

INSERT INTO public.users (id, supabase_id, email, role, created_at, updated_at) VALUES
    (:'owner_id', :'owner_subject', :'owner_email', 'PRODUCT_OWNER', now(), now()),
    (:'unrelated_id', :'unrelated_subject', 'unrelated-01082@example.invalid', 'PRODUCT_OWNER', now(), now());

INSERT INTO public.product_profiles (id, owner_id, name, business_stage)
VALUES (:'product_id', :'owner_id', 'Paper Lantern Bookings [Q01082]', 'PROTOTYPE');

INSERT INTO public.scan_sources
    (id, owner_id, product_profile_id, provider_type, display_name, authorization_status, created_by)
VALUES (:'source_id', :'owner_id', :'product_id', 'CI_UPLOAD', 'Q01082 synthetic CI', 'AUTHORIZED', :'owner_id');

INSERT INTO public.scan_runs
    (id, scan_source_id, product_profile_id, trigger_type, status, depth, cancel_requested,
     requested_by, created_at, started_at, completed_at)
VALUES (:'scan_id', :'source_id', :'product_id', 'CI_UPLOAD', 'COMPLETED', 'CI_EVIDENCE', false,
        :'owner_id', now(), now(), now());

INSERT INTO public.tool_runs
    (id, scan_run_id, tool_name, status, started_at, completed_at, normalized_count)
VALUES (:'tool_id', :'scan_id', 'Q01082 synthetic analyzer', 'COMPLETED', now(), now(), 2);

-- V015 has reciprocal foreign keys. One PostgreSQL statement supplies both
-- sides before FK checks, without disabling constraints or updating any row.
-- Both findings are linked; only the second item's redaction excludes it.
WITH evidence AS (
    INSERT INTO public.scanner_evidence_items
        (id, finding_id, product_profile_id, scan_run_id, tool_run_id, created_by,
         evidence_type, source, title, summary, redaction_status, confidence_level)
    VALUES
        (:'eligible_id', :'finding_id', :'product_id', :'scan_id', :'tool_id', :'owner_id',
         'SCAN_RESULT', 'Q01082 synthetic analyzer', 'Q01082-A: missing booking confirmation',
         'Fictional reservation A did not display a confirmation.', 'REDACTED', 'HIGH'),
        (:'hidden_id', :'hidden_finding_id', :'product_id', :'scan_id', :'tool_id', :'owner_id',
         'SCAN_RESULT', 'Q01082 synthetic analyzer', 'Q01082-B: missing booking receipt',
         'Fictional reservation B did not display a receipt.', 'SENSITIVE_HIDDEN', 'HIGH')
    RETURNING id, finding_id, product_profile_id, scan_run_id, tool_run_id, source, title, summary
)
INSERT INTO public.normalized_findings
    (id, evidence_item_id, product_profile_id, scan_run_id, tool_run_id,
     fingerprint, source_tool, title, description, severity, status)
SELECT finding_id, id, product_profile_id, scan_run_id, tool_run_id,
       'Q01082-' || id, source, title, summary, 'HIGH', 'OPEN'
FROM evidence;

-- Verify the graph before commit. Expect two complete reciprocal links on
-- the same completed scan/tool, but only evidence ...31 in the owner's choices.
-- Mirrors ReviewGrants.ELIGIBLE, also used by OwnerReviewStore.options.
WITH linked AS (
    SELECT p.owner_id, s.owner_id AS source_owner, e.id, e.redaction_status, t.normalized_count
    FROM public.scanner_evidence_items e
    JOIN public.product_profiles p ON p.id = e.product_profile_id
    JOIN public.scan_runs r ON r.id = e.scan_run_id AND r.product_profile_id = p.id
    JOIN public.scan_sources s ON s.id = r.scan_source_id AND s.product_profile_id = p.id
    JOIN public.tool_runs t ON t.id = e.tool_run_id AND t.scan_run_id = r.id
    JOIN public.normalized_findings f ON f.id = e.finding_id AND f.product_profile_id = p.id
        AND f.scan_run_id = r.id AND f.tool_run_id = t.id AND f.evidence_item_id = e.id
    WHERE p.id = :'product_id' AND r.id = :'scan_id' AND r.status = 'COMPLETED'
      AND NOT r.cancel_requested AND t.status = 'COMPLETED' AND s.authorization_status = 'AUTHORIZED'
), choices AS (
    SELECT u.id AS actor, l.id AS evidence_id
    FROM linked l JOIN public.users u ON u.id = l.owner_id AND u.id = l.source_owner
    WHERE l.redaction_status IN ('NONE', 'REDACTED')
)
SELECT (SELECT count(*) = 2 AND bool_and(normalized_count = 2) FROM linked)
       AND EXISTS (SELECT FROM linked WHERE id = :'eligible_id' AND redaction_status = 'REDACTED')
       AND EXISTS (SELECT FROM linked WHERE id = :'hidden_id' AND redaction_status = 'SENSITIVE_HIDDEN')
       AND ARRAY(SELECT evidence_id FROM choices WHERE actor = :'owner_id') = ARRAY[:'eligible_id'::uuid]
       AND NOT EXISTS (SELECT FROM choices WHERE actor = :'unrelated_id') AS graph_ok
\gset
\if :graph_ok
\else
    DO $$ BEGIN RAISE EXCEPTION 'Unexpected scanner links or evidence eligibility'; END; $$;
\endif

-- Readback: use product_id, scan_id and the REDACTED evidence_id for an owner
-- selection, never finding_id. A hidden-only or mixed selection must fail.
SELECT product_profile_id AS product_id, scan_run_id AS scan_id, id AS evidence_id,
       finding_id, redaction_status
FROM public.scanner_evidence_items WHERE scan_run_id = :'scan_id' ORDER BY id;

-- Same role, different ownership: ...01 owns one product; ...02 owns none.
-- OwnerReviewStore.options must deny ...02 access even to the eligible item.
SELECT u.id, u.role, count(p.id) AS owned_products
FROM public.users u LEFT JOIN public.product_profiles p ON p.owner_id = u.id
GROUP BY u.id, u.role ORDER BY u.id;

-- Both zero. Eligibility is not consent, worker readiness or authorization.
SELECT (SELECT count(*) FROM public.review_workers) AS workers,
       (SELECT count(*) FROM public.review_grants) AS grants;
COMMIT;
