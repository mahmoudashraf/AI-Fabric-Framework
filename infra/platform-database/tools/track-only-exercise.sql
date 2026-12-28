-- Private operator psql script. Run with -X and named variables, never through customer SQL or chat.
-- No operation changes funding or reopens a revoked / previously claimed assignment.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '8s';
SELECT :'operation' = 'authorize' AS authorize, :'operation' = 'revoke' AS revoke, :'operation' = 'bind' AS claim_session,
       :'operation' = 'status' AS status, floor(extract(epoch FROM clock_timestamp()))::bigint AS now_s
WHERE :'operation' IN ('authorize','bind','revoke','status')
\gset

-- A stale plan, unrelated database or stopped budget must never create an exception.
SELECT a.approval_id AS verified_approval FROM runtime_provider_budget_binding b
JOIN provider_budget_approval a ON a.approval_id = b.approval_id
WHERE b.singleton_id = 1 AND b.binding_state = 'ACTIVE'
  AND b.store_uuid = :'store_uuid' AND b.allocation_fingerprint = :'fingerprint'
  AND a.approval_id = :'approval_id' AND a.deployment_id = :'deployment_id'
  AND a.customer_id = :'customer_id' AND a.target_profile_id = :'target_id'
  AND a.environment_name = :'environment' AND (:'operation' IN ('revoke','status') OR NOT a.stopped)
FOR UPDATE OF a
\gset

\if :authorize
INSERT INTO provider_budget_exercise
   (exercise_id, mode, approval_id, store_uuid, runtime_fingerprint, tenant_id, release_id,
    owner_sha256, specialist_id, authorized_by, approval_evidence_ref, starts_second, expires_second)
SELECT :'exercise_id'::uuid::text, 'TRACK_ONLY', :'verified_approval', :'store_uuid', :'fingerprint',
       :'tenant_id', :'release_id', :'owner_sha256', :'specialist_id', :'operator_id', :'approval_ref',
       :now_s, :'until_epoch'::bigint
WHERE :'owner_sha256' ~ '^[0-9a-f]{64}$' AND :'fingerprint' ~ '^[0-9a-f]{64}$'
  AND :'specialist_id' ~ '^[a-z][a-z0-9-]{0,47}$' AND :'release_id' ~ '^rel-[a-z0-9-]+$'
  AND length(trim(:'tenant_id')) > 0 AND length(trim(:'operator_id')) > 0 AND length(trim(:'approval_ref')) > 0
  AND :'until_epoch'::bigint BETWEEN :now_s + 1 AND :now_s + 7200
  AND NOT EXISTS (SELECT FROM provider_budget_attempt
                  WHERE approval_id=:'verified_approval' AND attempt_state='RESERVED')
  AND NOT EXISTS (SELECT FROM provider_budget_exercise WHERE approval_id=:'verified_approval'
                  AND revoked_second IS NULL AND expires_second > :now_s)
RETURNING exercise_id AS authorized_exercise
\gset
\elif :claim_session
UPDATE provider_budget_exercise SET session_sha256=:'session_sha256'
WHERE exercise_id=:'exercise_id'::uuid::text AND release_id=:'release_id' AND approval_id=:'verified_approval'
  AND tenant_id=:'tenant_id' AND owner_sha256=:'owner_sha256' AND specialist_id=:'specialist_id'
  AND store_uuid=:'store_uuid' AND runtime_fingerprint=:'fingerprint'
  AND starts_second<=:now_s AND expires_second>:now_s AND revoked_second IS NULL
  AND ingress_id IS NULL AND session_sha256 IS NULL AND :'session_sha256' ~ '^[0-9a-f]{64}$'
RETURNING exercise_id AS bound_exercise
\gset
\elif :revoke
UPDATE provider_budget_exercise SET revoked_second=COALESCE(revoked_second,:now_s)
WHERE exercise_id=:'exercise_id'::uuid::text AND release_id=:'release_id'
  AND tenant_id=:'tenant_id' AND approval_id=:'verified_approval'
RETURNING exercise_id AS stopped_exercise
\gset
\elif :status
SELECT exercise_id AS verified_exercise FROM provider_budget_exercise
WHERE exercise_id=:'exercise_id'::uuid::text AND release_id=:'release_id'
  AND tenant_id=:'tenant_id' AND approval_id=:'verified_approval'
  AND store_uuid=:'store_uuid' AND runtime_fingerprint=:'fingerprint'
\gset
\endif

SELECT e.exercise_id, e.mode, e.release_id, e.specialist_id, e.session_sha256 IS NOT NULL AS bound,
       e.ingress_id IS NOT NULL AS claimed,
       to_timestamp(e.expires_second) AS expires, to_timestamp(e.authority_until) AS authority_until,
       to_timestamp(e.revoked_second) AS revoked,
       count(a.attempt_id) AS attempts,
       count(*) FILTER (WHERE a.attempt_state='SETTLED') AS settled,
       count(*) FILTER (WHERE a.attempt_state='RESERVED') AS pending,
       count(*) FILTER (WHERE a.attempt_state='AMBIGUOUS') AS unknown,
       coalesce(sum(a.actual_input_tokens),0) AS input_tokens,
       coalesce(sum(a.actual_output_tokens),0) AS output_tokens,
       coalesce(sum(a.actual_cost_nano_usd),0) AS settled_cost_nano_usd
FROM provider_budget_exercise e
LEFT JOIN provider_budget_attempt a ON a.approval_id=e.approval_id AND a.exercise_ingress_id=e.ingress_id
WHERE e.approval_id=:'verified_approval' AND e.release_id=:'release_id' AND e.tenant_id=:'tenant_id'
  AND e.exercise_id=:'exercise_id'::uuid::text
GROUP BY e.exercise_id;
COMMIT;
