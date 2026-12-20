#!/usr/bin/env bash
# Offline only. The two modules use different JSON Schema libraries.
set -euo pipefail

if [[ $# -lt 1 || $# -gt 2 ]]; then
    echo "Usage: bash $0 PRODUS_WORKTREE [AI_SKILLS_DIRECTORY]" >&2
    exit 2
fi

root=$(cd "$(dirname "$0")/../../.." && pwd -P)
produs=$(cd "$1" && pwd -P)
skills=$(cd "${2:-$produs/AI-Skills}" && pwd -P)
fixture="$produs/docs/planning/journey-v1.json"
if [[ ! -f "$fixture" || ! -f "$skills/catalog.json" ]]; then
    echo "Expected the ProdUS journey-v1.json fixture and AI-Skills catalogue." >&2
    exit 2
fi

exchange=$(mktemp -d "${TMPDIR:-/tmp}/produs-journey.XXXXXXXX")
cleanup() {
    rm -f "$exchange/publication.json" "$exchange/reviewed.json" \
        "$exchange/overview.json" "$exchange/reviewed-overview.json" \
        "$exchange/requests.json" "$exchange/responses.json"
    rmdir "$exchange"
}
trap cleanup EXIT

run() {
    mvn -o -f "$root/$1/pom.xml" -Dmaven.compiler.useIncrementalCompilation=false \
        "-Dtest=$2" "-Dprodus.exchange=$exchange" "-Dprodus.fixture=$fixture" \
        "-Dprodus.skills=$skills" test
}

wire() {
    mvn -o -f "$produs/backend/pom.xml" -Dmaven.compiler.useIncrementalCompilation=false \
        -Dtest=JourneyWireContractTest "-Dprodus.exchange=$exchange" "-Dprodus.wire=$1" test
}

run Platfrom/backend ProdusJourneyPublicationTest
test -s "$exchange/publication.json" && test -s "$exchange/reviewed.json" || exit 1
wire request
test -s "$exchange/requests.json" || exit 1
run ai-infrastructure-module/ai-fabric-runtime ProdusJourneyRuntimeTest
test -s "$exchange/overview.json" && test -s "$exchange/reviewed-overview.json" || exit 1
test -s "$exchange/responses.json" || exit 1
wire response
run Platfrom/backend ProdusJourneyReadinessTest
