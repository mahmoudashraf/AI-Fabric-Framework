#!/usr/bin/env bash
# Offline only. The two modules use different JSON Schema libraries.
set -euo pipefail

case "${PRODUS_ASSESS:-false}" in
    true|false) ;;
    *) echo "PRODUS_ASSESS must be true or false" >&2; exit 2 ;;
esac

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
        "$exchange/conversation.json" "$exchange/conversation-overview.json" \
        "$exchange/overview.json" "$exchange/reviewed-overview.json" \
        "$exchange/requests.json" "$exchange/responses.json" \
        "$exchange/authorize.json" "$exchange/grants.json" "$exchange/engage.json"
    rm -rf -- "$exchange/classes"
    rmdir "$exchange"
}
trap cleanup EXIT

run() {
    local module=$1 suite=$2
    shift 2
    mvn -o -f "$root/$module/pom.xml" "$@" -Dmaven.compiler.useIncrementalCompilation=false \
        "-Dtest=$suite" "-Dprodus.exchange=$exchange" "-Dprodus.fixture=$fixture" \
        "-Dprodus.skills=$skills" "-Dprodus.assess=${PRODUS_ASSESS:-false}" test
}

wire() {
    mvn -o -f "$produs/backend/pom.xml" -Dmaven.compiler.useIncrementalCompilation=false \
        -Dtest=JourneyWireContractTest "-Dprodus.exchange=$exchange" "-Dprodus.wire=$1" test
}

run Platfrom/backend ProdusJourneyPublicationTest
test -s "$exchange/publication.json" && test -s "$exchange/reviewed.json" && test -s "$exchange/conversation.json" || exit 1
wire request
test -s "$exchange/requests.json" || exit 1
# Include the local connector engine rather than requiring an installed preview JAR.
run ai-infrastructure-module ProdusJourneyRuntimeTest,ProdusJourneyActionsTest \
    -pl ai-fabric-runtime -am -Dsurefire.failIfNoSpecifiedTests=false
test -s "$exchange/overview.json" && test -s "$exchange/reviewed-overview.json" || exit 1
test -s "$exchange/responses.json" || exit 1
wire response
run Platfrom/backend ProdusJourneyReadinessTest

# Run each codec with its own freshly tested dependency versions.
classpath() {
    xmllint --nonet --xpath 'string(//property[@name="java.class.path"]/@value)' "$1"
}
runtime_cp=$(classpath "$root/ai-infrastructure-module/ai-fabric-runtime/target/surefire-reports/TEST-com.ai.fabric.runtime.worker.ProdusJourneyRuntimeTest.xml")
app_cp=$(classpath "$produs/backend/target/surefire-reports/TEST-com.produs.journey.JourneyWireContractTest.xml")
fixtures="$root/infra/qualification/produs-journey/preflight"
classes="$exchange/classes"
mkdir "$classes"
javac -proc:none -cp "$runtime_cp" -d "$classes" "$fixtures/WorkerGrantExchange.java" "$fixtures/EngageExchange.java"
javac -proc:none -cp "$app_cp" -d "$classes" "$fixtures/ReviewGrantExchange.java"
java -cp "$classes:$runtime_cp" com.ai.fabric.runtime.worker.WorkerGrantExchange "$exchange" request
java -cp "$classes:$app_cp" com.produs.review.ReviewGrantExchange "$exchange"
java -cp "$classes:$runtime_cp" com.ai.fabric.runtime.worker.WorkerGrantExchange "$exchange" response

# Generate the short-lived synthetic assertions last so prior builds cannot age them out.
PRODUS_ENGAGE_FIXTURES="$exchange" mvn -o -f "$produs/backend/pom.xml" \
    -Dmaven.compiler.useIncrementalCompilation=false -Dtest=EngageRuntimeTest test
test -s "$exchange/engage.json" || exit 1
java -cp "$classes:$runtime_cp" com.ai.fabric.runtime.workflow.EngageExchange "$exchange/engage.json"
