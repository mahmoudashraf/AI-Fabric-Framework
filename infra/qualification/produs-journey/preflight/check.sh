#!/usr/bin/env bash
# Use a trusted, already-built backend classpath. No Maven, downloads or server.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd -P)
root=$(cd "$here/../../../.." && pwd -P)
backend="$root/Platfrom/backend"
package=com.ai.fabric.platform.backend.deployment
sources="$backend/src/main/java/${package//.//}"
tests="$backend/src/test/java/${package//.//}"
if [[ -z ${PLATFORM_OFFLINE_CP:-} ]]; then
  report="$backend/target/surefire-reports/TEST-$package.specialist.ProdusJourneyPublicationTest.xml"
  [[ -r $report ]] || { echo 'Need cached backend test classpath (PLATFORM_OFFLINE_CP).' >&2; exit 2; }
  PLATFORM_OFFLINE_CP=$(xmllint --nonet --xpath 'string(//property[@name="java.class.path"]/@value)' "$report")
fi

native=("$sources"/skills/*.java "$sources"/tasks/ManagedTaskCompiler.java
        "$sources"/specialist/{ExternalWorkerBinding,WorkflowAssistanceCompiler}.java
        "$sources"/service/TaskClientProperties.java "$sources"/behavior/DeploymentBehaviorCatalogService.java)
reference=${PLATFORM_BINDING_REVISION:-HEAD}
revision=$(git -C "$root" rev-parse --verify --end-of-options "$reference^{commit}")
git --no-optional-locks -C "$root" diff --quiet --no-ext-diff "$revision" -- "${native[@]}" ||
  { echo "Check the Platform binding sources against $revision before use." >&2; exit 2; }
build=$(mktemp -d "$here/.build.XXXXXXXX")
trap 'rm -rf -- "$build"' EXIT
main=$package.skills.BindingPreflight
extra=("$here/BindingPreflight.java")
if [[ ${1:-} == test ]]; then
  main=$package.specialist.BindingPreflightTest
  extra+=("$tests"/skills/SkillFixtures.java "$tests"/specialist/ExternalWorkerBindingTest.java "$here"/BindingPreflightTest.java)
fi
javac -J-XX:-UsePerfData -J-Djava.io.tmpdir="$build" -proc:none -parameters -encoding UTF-8 \
  -cp "$PLATFORM_OFFLINE_CP" -d "$build" "${native[@]}" "${extra[@]}"
if [[ ${1:-} == test ]]; then
  cd "$backend" # Native SkillFixtures locates managed-tasks.v1.json from here.
  set -- "$build"
fi
java -XX:-UsePerfData -Djava.io.tmpdir="$build" -cp "$build:$PLATFORM_OFFLINE_CP" "$main" "$@"
