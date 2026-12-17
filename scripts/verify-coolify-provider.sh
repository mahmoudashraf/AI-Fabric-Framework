#!/usr/bin/env bash
set -euo pipefail

TOKEN_FILE="${COOLIFY_TOKEN_FILE:-}"
STAGING_BASE_URL="${COOLIFY_STAGING_BASE_URL:-http://10.44.0.2:8000}"
PRODUCTION_BASE_URL="${COOLIFY_PRODUCTION_BASE_URL:-}"
STRICT_APPLICATION_SMOKE="${COOLIFY_STRICT_APPLICATION_SMOKE:-false}"
PUBLIC_GIT_SMOKE="${COOLIFY_PUBLIC_GIT_SMOKE:-false}"
KEEP_SMOKE_APP="${COOLIFY_KEEP_SMOKE_APP:-false}"
VERIFY_PRODUCTION="${COOLIFY_VERIFY_PRODUCTION:-false}"
CURL_CONNECT_TIMEOUT_SECONDS="${COOLIFY_CURL_CONNECT_TIMEOUT_SECONDS:-10}"
CURL_MAX_TIME_SECONDS="${COOLIFY_CURL_MAX_TIME_SECONDS:-30}"

STAGING_PROJECT_UUID="${COOLIFY_STAGING_PROJECT_UUID:-id069t43frp519u5i3dg2jpr}"
STAGING_ENVIRONMENT_NAME="${COOLIFY_STAGING_ENVIRONMENT_NAME:-staging}"
STAGING_ENVIRONMENT_UUID="${COOLIFY_STAGING_ENVIRONMENT_UUID:-h1433m09ezg882q7xmf3ae0x}"
STAGING_SERVER_UUID="${COOLIFY_STAGING_SERVER_UUID:-zf25hgk9694bt7q0zwb98ado}"
STAGING_DESTINATION_UUID="${COOLIFY_STAGING_DESTINATION_UUID:-xjhfu65nacrr30xax5cp0ry7}"
SMOKE_IMAGE="${COOLIFY_SMOKE_IMAGE:-nginx}"
SMOKE_IMAGE_TAG="${COOLIFY_SMOKE_IMAGE_TAG:-latest}"
SMOKE_PORT="${COOLIFY_SMOKE_PORT:-80}"
SMOKE_DOMAIN_SUFFIX="${COOLIFY_SMOKE_DOMAIN_SUFFIX:-46.224.145.148.sslip.io}"
PUBLIC_GIT_REPOSITORY="${COOLIFY_PUBLIC_GIT_REPOSITORY:-https://github.com/mahmoudashraf/AI-Fabric-Framework.git}"
PUBLIC_GIT_BRANCH="${COOLIFY_PUBLIC_GIT_BRANCH:-Platform-V10}"
PUBLIC_GIT_DOCKERFILE="${COOLIFY_PUBLIC_GIT_DOCKERFILE:-/ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile}"
PUBLIC_GIT_BASE_DIRECTORY="${COOLIFY_PUBLIC_GIT_BASE_DIRECTORY:-/}"
PUBLIC_GIT_PORT="${COOLIFY_PUBLIC_GIT_PORT:-8080}"

if [[ -n "${TOKEN_FILE}" ]]; then
  set -a
  # shellcheck disable=SC1090
  source "${TOKEN_FILE}"
  set +a
fi

load_secret_file_var() {
  local name="$1"
  local file_var="${name}_FILE"
  local file_path="${!file_var:-}"
  if [[ -z "${!name:-}" && -n "${file_path}" && -f "${file_path}" ]]; then
    export "${name}=$(<"${file_path}")"
  fi
}

load_secret_file_var COOLIFY_STAGING_API_TOKEN
if [[ "${VERIFY_PRODUCTION}" == true ]]; then
  load_secret_file_var COOLIFY_PRODUCTION_API_TOKEN
else
  unset COOLIFY_PRODUCTION_API_TOKEN COOLIFY_PRODUCTION_API_TOKEN_FILE
fi
export -n COOLIFY_STAGING_API_TOKEN COOLIFY_PRODUCTION_API_TOKEN

require_secret() {
  local name="$1"
  if [[ -z "${!name:-}" ]]; then
    echo "FAIL: missing ${name}. Set it or supply ${name}_FILE." >&2
    exit 1
  fi
  if [[ "${!name}" == *$'\r'* || "${!name}" == *$'\n'* ]]; then
    echo "FAIL: invalid header value for ${name}." >&2
    exit 1
  fi
}

require_controller() {
  local label="$1" base="${2%/}"
  base="${base%/api/v1}"
  if [[ "$base" =~ ^https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?$ ||
        "$base" =~ ^http://127\.0\.0\.1:[0-9]{1,5}$ ||
        ( "$label" == staging && "$base" == http://10.44.0.2:8000 ) ]]; then
    return
  fi
  echo "FAIL: specify a trusted ${label} controller over HTTPS or a local SSH tunnel." >&2
  exit 1
}

api_url() {
  local base_url="$1"
  local path="$2"
  base_url="${base_url%/}"
  if [[ "${base_url}" == */api/v1 ]]; then
    printf '%s%s' "${base_url}" "${path}"
  else
    printf '%s/api/v1%s' "${base_url}" "${path}"
  fi
}

curl_json() {
  local method="$1"
  local base_url="$2"
  local token="$3"
  local path="$4"
  local data="${5:-}"
  local url
  url="$(api_url "${base_url}" "${path}")"
  local args=(-H "Accept: application/json")
  if [[ -n "${data}" ]]; then
    args+=(-H "Content-Type: application/json" --data "${data}")
  fi
  printf 'Authorization: Bearer %s\n' "${token}" |
    curl -q -fsS --noproxy '*' \
      --connect-timeout "${CURL_CONNECT_TIMEOUT_SECONDS}" \
      --max-time "${CURL_MAX_TIME_SECONDS}" \
      -X "${method}" \
      --header @- "${args[@]}" "${url}"
}

json_field() {
  local field="$1"
  python3 -c 'import json,sys
raw = sys.stdin.read().strip()
try:
    data = json.loads(raw)
except Exception:
    print(raw)
    raise SystemExit(0)
if isinstance(data, dict):
    print(data.get(sys.argv[1], ""))
else:
    print(data)
' "${field}"
}

json_len() {
  python3 -c 'import json,sys; data=json.load(sys.stdin); print(len(data) if isinstance(data, list) else 0)'
}

verify_instance() {
  local label="$1"
  local base_url="$2"
  local token="$3"
  local version
  local app_count
  version="$(curl_json GET "${base_url}" "${token}" "/version" | json_field version)"
  if app_count="$(curl_json GET "${base_url}" "${token}" "/applications" | json_len)"; then
    echo "[coolify] ${label}: version=${version:-unknown} liveness=version_endpoint applications=${app_count}"
  else
    echo "WARN: Coolify ${label} application inventory is not currently readable; version endpoint is healthy." >&2
    echo "[coolify] ${label}: version=${version:-unknown} liveness=version_endpoint applications=unavailable"
  fi
}

create_smoke_body() {
  local name="$1"
  local domain="$2"
  python3 - "$name" \
    "$domain" \
    "${STAGING_PROJECT_UUID}" \
    "${STAGING_SERVER_UUID}" \
    "${STAGING_ENVIRONMENT_NAME}" \
    "${STAGING_ENVIRONMENT_UUID}" \
    "${STAGING_DESTINATION_UUID}" \
    "${SMOKE_IMAGE}" \
    "${SMOKE_IMAGE_TAG}" \
    "${SMOKE_PORT}" <<'PY'
import json
import sys

name, domain, project_uuid, server_uuid, environment_name, environment_uuid, destination_uuid, image, tag, port = sys.argv[1:]
print(json.dumps({
    "project_uuid": project_uuid,
    "server_uuid": server_uuid,
    "environment_name": environment_name,
    "environment_uuid": environment_uuid,
    "destination_uuid": destination_uuid,
    "docker_registry_image_name": image,
    "docker_registry_image_tag": tag,
    "ports_exposes": port,
    "name": name,
    "description": "Disposable Coolify provider verification smoke application.",
    "domains": domain,
    "health_check_enabled": False,
    "instant_deploy": False,
    "autogenerate_domain": False,
    "is_force_https_enabled": False
}))
PY
}

create_public_git_smoke_body() {
  local name="$1"
  python3 - "$name" \
    "${STAGING_PROJECT_UUID}" \
    "${STAGING_SERVER_UUID}" \
    "${STAGING_ENVIRONMENT_NAME}" \
    "${STAGING_ENVIRONMENT_UUID}" \
    "${STAGING_DESTINATION_UUID}" \
    "${PUBLIC_GIT_REPOSITORY}" \
    "${PUBLIC_GIT_BRANCH}" \
    "${PUBLIC_GIT_DOCKERFILE}" \
    "${PUBLIC_GIT_BASE_DIRECTORY}" \
    "${PUBLIC_GIT_PORT}" <<'PY'
import json
import sys

(
    name,
    project_uuid,
    server_uuid,
    environment_name,
    environment_uuid,
    destination_uuid,
    repository,
    branch,
    dockerfile,
    base_directory,
    port,
) = sys.argv[1:]
print(json.dumps({
    "project_uuid": project_uuid,
    "server_uuid": server_uuid,
    "environment_name": environment_name,
    "environment_uuid": environment_uuid,
    "destination_uuid": destination_uuid,
    "git_repository": repository,
    "git_branch": branch,
    "build_pack": "dockerfile",
    "base_directory": base_directory,
    "dockerfile_location": dockerfile,
    "ports_exposes": port,
    "name": name,
    "description": "Disposable Coolify public Git provider verification application.",
    "health_check_enabled": False,
    "instant_deploy": False,
    "is_auto_deploy_enabled": False,
    "autogenerate_domain": True,
    "is_force_https_enabled": False
}))
PY
}

wait_for_application_delete() {
  local token="$1"
  local uuid="$2"
  for _ in $(seq 1 24); do
    if ! curl_json GET "${STAGING_BASE_URL}" "${token}" "/applications/${uuid}" >/dev/null 2>&1; then
      echo "[coolify] staging smoke cleanup confirmed."
      return
    fi
    sleep 2
  done
  echo "WARN: Coolify staging smoke cleanup did not confirm deletion before timeout. uuid=${uuid}" >&2
}

delete_application() {
  local token="$1"
  local uuid="$2"
  curl_json DELETE "${STAGING_BASE_URL}" "${token}" "/applications/${uuid}?delete_configurations=true&delete_volumes=true&docker_cleanup=true&delete_connected_networks=true" >/dev/null 2>&1 || true
  wait_for_application_delete "${token}" "${uuid}"
}

run_staging_smoke() {
  local token="$1"
  local name="codex-coolify-smoke-$(date +%s)"
  local domain="http://${name}.${SMOKE_DOMAIN_SUFFIX}"
  local body
  local uuid
  body="$(create_smoke_body "${name}" "${domain}")"
  uuid="$(curl_json POST "${STAGING_BASE_URL}" "${token}" "/applications/dockerimage" "${body}" | json_field uuid)"
  if [[ -z "${uuid}" ]]; then
    echo "FAIL: Coolify smoke application create did not return uuid." >&2
    exit 1
  fi

  cleanup_smoke() {
    if [[ "${KEEP_SMOKE_APP}" != "true" ]]; then
      delete_application "${token}" "${uuid}"
    fi
  }
  trap cleanup_smoke EXIT

  curl_json PATCH "${STAGING_BASE_URL}" "${token}" "/applications/${uuid}/envs/bulk" \
    '{"data":[{"key":"COOLIFY_PROVIDER_SMOKE","value":"true","is_preview":false,"is_literal":true,"is_multiline":false,"is_shown_once":false}]}' >/dev/null
  curl_json GET "${STAGING_BASE_URL}" "${token}" "/applications/${uuid}/start?force=true&instant_deploy=true" >/dev/null

  local status=""
  for _ in $(seq 1 24); do
    status="$(curl_json GET "${STAGING_BASE_URL}" "${token}" "/applications/${uuid}" | json_field status)"
    if [[ "${status}" == *running* || ( "${status}" == *healthy* && "${status}" != *unhealthy* ) ]]; then
      echo "[coolify] staging smoke: uuid=${uuid} status=${status}"
      echo "[coolify] staging smoke: domain=${domain}"
      curl_json GET "${STAGING_BASE_URL}" "${token}" "/applications/${uuid}/logs?lines=20" >/dev/null 2>&1 || true
      if [[ "${KEEP_SMOKE_APP}" == "true" ]]; then
        echo "[coolify] staging smoke kept for inspection."
      else
        cleanup_smoke
      fi
      trap - EXIT
      return
    fi
    sleep 5
  done

  echo "FAIL: Coolify staging smoke application did not report running/healthy status before timeout. uuid=${uuid} domain=${domain} last_status=${status:-unknown}." >&2
  exit 1
}

run_public_git_smoke() {
  local token="$1"
  local name="codex-coolify-git-smoke-$(date +%s)"
  local body
  local uuid
  local source
  body="$(create_public_git_smoke_body "${name}")"
  uuid="$(curl_json POST "${STAGING_BASE_URL}" "${token}" "/applications/public" "${body}" | json_field uuid)"
  if [[ -z "${uuid}" ]]; then
    echo "FAIL: Coolify public Git smoke application create did not return uuid." >&2
    exit 1
  fi

  cleanup_public_git_smoke() {
    if [[ "${KEEP_SMOKE_APP}" != "true" ]]; then
      delete_application "${token}" "${uuid}"
    fi
  }
  trap cleanup_public_git_smoke EXIT

  source="$(curl_json GET "${STAGING_BASE_URL}" "${token}" "/applications/${uuid}" | json_field git_repository)"
  if [[ -z "${source}" ]]; then
    echo "FAIL: Coolify public Git smoke application did not retain git source. uuid=${uuid}" >&2
    exit 1
  fi
  echo "[coolify] staging public Git smoke: uuid=${uuid} repository=${source} branch=${PUBLIC_GIT_BRANCH}"
  if [[ "${KEEP_SMOKE_APP}" == "true" ]]; then
    echo "[coolify] staging public Git smoke kept for inspection."
  else
    cleanup_public_git_smoke
  fi
  trap - EXIT
}

require_secret COOLIFY_STAGING_API_TOKEN
require_controller staging "${STAGING_BASE_URL}"
if [[ "${VERIFY_PRODUCTION}" == "true" ]]; then
  require_secret COOLIFY_PRODUCTION_API_TOKEN
  require_controller production "${PRODUCTION_BASE_URL}"
fi

verify_instance staging "${STAGING_BASE_URL}" "${COOLIFY_STAGING_API_TOKEN}"
if [[ "${VERIFY_PRODUCTION}" == "true" ]]; then
  verify_instance production "${PRODUCTION_BASE_URL}" "${COOLIFY_PRODUCTION_API_TOKEN}"
else
  echo "[coolify] production verification skipped; set COOLIFY_VERIFY_PRODUCTION=true to include production."
fi

if [[ "${STRICT_APPLICATION_SMOKE}" == "true" ]]; then
  run_staging_smoke "${COOLIFY_STAGING_API_TOKEN}"
else
  echo "[coolify] strict staging application smoke skipped; set COOLIFY_STRICT_APPLICATION_SMOKE=true to create and delete a disposable staging app."
fi

if [[ "${PUBLIC_GIT_SMOKE}" == "true" ]]; then
  run_public_git_smoke "${COOLIFY_STAGING_API_TOKEN}"
else
  echo "[coolify] public Git application smoke skipped; set COOLIFY_PUBLIC_GIT_SMOKE=true to create and delete a disposable staging Git app."
fi

echo "[coolify] provider verification completed."
