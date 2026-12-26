#!/bin/bash
# Build only the qualification helper, never the Runtime or its dependencies.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/../../../.." && pwd)
runtime="$repo/ai-infrastructure-module/ai-fabric-runtime"
export JAVA_HOME=/usr/local/Cellar/openjdk@21/21.0.9/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$HOME/.nvm/versions/node/v22.23.3/bin:$PATH"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS JDK_JAVA_OPTIONS MAVEN_ARGS MAVEN_OPTS CLASSPATH NODE_OPTIONS
if [[ ${1:-} == build ]]; then
  test -f "$runtime/target/classes/com/ai/fabric/runtime/worker/WorkerSession.class" || {
    echo "Build the candidate Runtime first; this helper does not install it." >&2
    exit 1
  }
  out=$(mktemp -d "$here/.build.XXXXXXXX")
  trap 'rm -rf -- "$out"' EXIT
  mvn -o -q -f "$runtime/pom.xml" org.apache.maven.plugins:maven-dependency-plugin:3.6.1:build-classpath \
    -DincludeScope=runtime -Dmdep.outputFile="$out/deps" </dev/null
  printf '%s:%s' "$runtime/target/classes" "$(<"$out/deps")" > "$out/cp"
  javac -J-Xmx128m -proc:none --release 21 -cp "$(<"$out/cp")" -d "$out" "$here/PilotSupport.java"
  mkdir -p "$here/.build"
  mv "$out/cp" "$out/PilotSupport.class" "$here/.build/"
  echo "Built offline with the candidate Runtime."
  exit
fi
[[ -f "$here/.build/PilotSupport.class" ]] || { echo 'Run bash pilot.sh build first.' >&2; exit 1; }
exec node "$here/pilot.mjs" "$@"
