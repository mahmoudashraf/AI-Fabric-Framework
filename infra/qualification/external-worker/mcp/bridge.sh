#!/bin/bash
# Run with bash. Keep all generated files out of the shared build outputs.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/../../../.." && pwd)
gateway="$repo/product-services/mcp-execution-gateway-service"
platform="$repo/Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/mcp"
export JAVA_HOME=/usr/local/Cellar/openjdk@21/21.0.9/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$HOME/.nvm/versions/node/v22.23.3/bin:$PATH"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS JDK_JAVA_OPTIONS MAVEN_ARGS MAVEN_OPTS CLASSPATH
store_pass=${PILOT_STORE_PASSWORD:-}
review_key=${PILOT_MCP_KEY:-}
bridge_key=${PILOT_BRIDGE_KEY:-}
unset PILOT_STORE_PASSWORD PILOT_MCP_KEY PILOT_BRIDGE_KEY
build=$(mktemp -d "$here/.build.XXXXXXXX")
child=
cleanup() {
  if [[ -n "$child" ]]; then
    kill "$child" 2>/dev/null || true
    wait "$child" 2>/dev/null || true
  fi
  rm -rf -- "$build"
}
trap cleanup EXIT
trap 'exit 130' INT TERM HUP
produs="$repo/../ProdUS/backend/target/classes"
test -f "$produs/com/produs/review/ReviewTool.class" || {
  echo 'Need the companion local ProdUS build (ReviewTool.class).' >&2
  exit 1
}
# No reactor compile, remote resolution, JAR extraction, test dependencies or local install.
mvn -o -q -f "$gateway/pom.xml" org.apache.maven.plugins:maven-dependency-plugin:3.6.1:build-classpath \
  -DincludeScope=runtime -Dmdep.outputFile="$build/cp" </dev/null
cp=$(<"$build/cp")
gw="$gateway/src/main/java/com/ai/fabric/product/mcp/gateway"
javac -J-Xmx128m --release 21 -proc:none -cp "$cp:$produs" -d "$build" \
  "$gw"/{client,config,model,service,web}/*.java "$platform"/connection/{McpGatewayFrames,McpSafeHttpTransport}.java \
  "$platform/runtime/McpRuntimeConnectionResolver.java" "$here"/*.java </dev/null
# Allow only the real companion catalogue class, not its application configuration or persistence layer.
mkdir -p "$build/com/produs/review"
cp "$produs/com/produs/review/ReviewTool.class" "$build/com/produs/review/"
env -i PATH="$JAVA_HOME/bin:/usr/bin:/bin" HOME="$build" \
  PILOT_PORT="${PILOT_PORT:-}" PILOT_BRIDGE_PORT="${PILOT_BRIDGE_PORT:-18100}" \
  PILOT_GRANT_FILE="${PILOT_GRANT_FILE:-}" PILOT_TRUSTSTORE="${PILOT_TRUSTSTORE:-}" \
  "$JAVA_HOME/bin/java" \
  -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -Xmx112m -XX:TieredStopAtLevel=1 \
  -Djava.io.tmpdir="$build" -Duser.home="$build" -Djdk.net.hosts.file=/dev/null \
  -cp "$build:$cp" com.ai.fabric.platform.backend.mcp.connection.LocalBridge "$@" \
  < <(printf '%s\n' "$store_pass" "$review_key" "$bridge_key") &
child=$!
wait "$child"
child=
