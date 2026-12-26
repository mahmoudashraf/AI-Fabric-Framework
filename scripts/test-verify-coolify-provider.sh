#!/usr/bin/env bash
# No network or stored credentials. Source the script in a subshell so curl is always a test double.
set -euo pipefail
cd "$(dirname "$0")"
unset COOLIFY_TOKEN_FILE COOLIFY_STAGING_API_TOKEN_FILE COOLIFY_PRODUCTION_API_TOKEN_FILE
unset COOLIFY_VERIFY_PRODUCTION COOLIFY_PRODUCTION_API_TOKEN
COOLIFY_STRICT_APPLICATION_SMOKE=false
COOLIFY_PUBLIC_GIT_SMOKE=false
COOLIFY_STAGING_BASE_URL=http://127.0.0.1:10001
COOLIFY_PRODUCTION_BASE_URL=https://prod.example.test
COOLIFY_STAGING_API_TOKEN=fixture-stage

curl() {
  local header expected
  read -r header
  [[ "$*" != *fixture* && "$*" == *"--header @-"* ]] || return 1
  case "${!#}" in
    http://127.0.0.1:10001/api/v1/*) expected=fixture-stage ;;
    https://prod.example.test/api/v1/*) expected=fixture-prod ;;
    *) return 1 ;;
  esac
  [[ "$header" == "Authorization: Bearer $expected" ]] || return 1
  case "${!#}" in
    */version) echo '4.1.1' ;;
    */applications) echo '[]' ;;
    *) return 1 ;;
  esac
}

check() (source ./verify-coolify-provider.sh)
result=$(check)
[[ "$result" == *'staging: version=4.1.1 liveness=version_endpoint applications=0'* ]]
[[ "$result" == *'production verification skipped'* ]]
COOLIFY_VERIFY_PRODUCTION=true
COOLIFY_PRODUCTION_API_TOKEN=fixture-prod
result=$(check)
[[ "$result" == *'production: version=4.1.1 liveness=version_endpoint applications=0'* ]]
COOLIFY_PRODUCTION_BASE_URL=http://192.0.2.1:8000
if result=$(check 2>&1); then exit 1; fi
[[ "$result" == *'trusted production controller'* ]]
COOLIFY_VERIFY_PRODUCTION=false
COOLIFY_STAGING_BASE_URL=http://192.0.2.2:8000
if result=$(check 2>&1); then exit 1; fi
[[ "$result" == *'trusted staging controller'* ]]
unset COOLIFY_STAGING_BASE_URL
if result=$(check 2>&1); then exit 1; fi
[[ "$result" == *'trusted staging controller'* ]]
echo 'PASS: staging isolation, explicit production check, private headers and public HTTP refusal.'
