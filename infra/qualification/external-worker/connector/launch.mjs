import { spawn, spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { copyFileSync, cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { pathToFileURL } from "node:url";
import { isDeepStrictEqual } from "node:util";

const here = import.meta.dirname;
const modules = resolve(here, "../../../../ai-infrastructure-module");
const connector = join(modules, "ai-infrastructure-generic-rest-connector");
const host = "127.0.0.1";
const randomKey = () => randomBytes(32).toString("hex");
const [mode, input, ...extra] = process.argv.slice(2);
const smoke = mode === "--smoke";

function check(ok, reason) {
  if (!ok) throw new Error(reason);
}

function port(value) {
  check(/^\d{4,5}$/.test(value) && Number(value) >= 1024 && Number(value) <= 65535,
    "Use a local TCP port between 1024 and 65535.");
  return Number(value);
}

function routing(file, upstreamPort) {
  // Project only this pilot's routes. Never inherit a draft destination, auth value,
  // provider profile, per-action upstream override or Spring placeholder.
  const { draft } = JSON.parse(readFileSync(file, "utf8"));
  const { connector: config, actions, authz } = draft.routingConfig;
  const inbound = config["inbound-auth"];
  const apiKey = inbound["api-key"];
  const upstream = { "base-url": "http://" + host + ":" + upstreamPort,
    auth: { type: "API_KEY", header: "X-VEGA-INTERNAL-KEY", value: "${VEGA_INTERNAL_KEY}" } };
  check(inbound["allow-unauthenticated"] === false && apiKey.enabled === true && apiKey.header === "X-AIFABRIC-API-KEY"
    && authz.enabled === true && authz.path === "/api/internal/authz/check"
    && [authz.upstream, config.upstream].every(u => u.auth.type === "API_KEY" && u.auth.header === upstream.auth.header)
    && config.http.retry.enabled === false && config.idempotency.enabled === true, "Unexpected Vega auth or retry policy.");
  const expected = ["vega_read_application", "vega_read_documents", "vega_read_guidance",
    "vega_update_application", "vega_validate_application"];
  check(isDeepStrictEqual(Object.keys(actions).sort(), expected)
    && isDeepStrictEqual(draft.actionsConfig.actions.map(a => a.name).sort(), expected), "Unexpected Vega action set.");
  for (const [id, route] of Object.entries(actions)) {
    check(isDeepStrictEqual(route, {
      method: "POST", path: "/api/internal/actions/execute", "idempotency-header": "Idempotency-Key",
      request: { body: { actionId: "{{actionId}}", params: "{{params}}", idempotencyKey: "{{idempotencyKey}}",
        trace: { requestId: "{{trace.requestId}}", conversationId: "{{trace.conversationId}}", authContext: "{{trace.authContext}}" } } },
      response: { "success-http-status": [200], result: "{{body.data}}" },
      authz: { enabled: true, "resource-id": "vega:workspace",
        "operation-type": id === "vega_update_application" ? "UPDATE_DRAFT" : "READ" }
    }), "Unexpected Vega action contract.");
  }
  const limit = value => {
    check(Number.isSafeInteger(value) && value > 0 && value <= 86400, "Invalid connector limit.");
    return value;
  };
  return JSON.stringify({
    connector: {
      "inbound-auth": { "allow-unauthenticated": false,
        "api-key": { enabled: true, header: apiKey.header, value: "${CONNECTOR_API_KEY}" } },
      upstream,
      http: { "connect-timeout-ms": limit(config.http["connect-timeout-ms"]),
        "timeout-ms": limit(config.http["timeout-ms"]), retry: { enabled: false } },
      idempotency: { enabled: true, "ttl-seconds": limit(config.idempotency["ttl-seconds"]) }
    },
    authz: { enabled: true, path: authz.path, upstream }, actions
  });
}

function compile(work, env) {
  // Build current sources, not the potentially stale shared target. No reactor,
  // packaging, install, writes to the checkout's Maven targets or dependency copies.
  const project = join(work, "connector");
  mkdirSync(join(project, "src"), { recursive: true });
  copyFileSync(join(modules, "pom.xml"), join(work, "pom.xml"));
  copyFileSync(join(connector, "pom.xml"), join(project, "pom.xml"));
  cpSync(join(connector, "src/main"), join(project, "src/main"), { recursive: true });
  const settings = join(here, "offline-settings.xml");
  const cp = join(work, "runtime-classpath");
  const mvn = spawnSync("mvn", ["-o", "-B", "-q", "-s", settings, "-gs", settings,
    "compile", "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath",
    "-DincludeScope=runtime", "-Dmdep.outputFile=" + cp], {
    cwd: project, env: { ...env, MAVEN_SKIP_RC: "true", MAVEN_OPTS: "-Djava.io.tmpdir=" + work },
    stdio: "inherit", timeout: 120000
  });
  check(mvn.status === 0, "Offline connector compilation failed. Check the candidate dependencies in the local Maven cache.");
  return join(project, "target/classes") + ":" + readFileSync(cp, "utf8").trim();
}

async function ready(child, requestedPort) {
  // Confirm socket ownership before sending even synthetic traffic to a possibly occupied port.
  for (let i = 0; i < 120; i++) {
    check(child.exitCode === null && child.signalCode === null, "Connector exited before readiness.");
    const sockets = spawnSync("/usr/sbin/lsof", ["-nP", "-a", "-p", String(child.pid),
      "-iTCP", "-sTCP:LISTEN", "-Fn"], { encoding: "utf8", timeout: 2000 });
    const names = sockets.stdout?.split("\n").filter(line => line.startsWith("n")) ?? [];
    if (names.length) {
      const match = /^n127\.0\.0\.1:(\d+)$/.exec(names[0]);
      check(names.length === 1 && match && (!requestedPort || Number(match[1]) === requestedPort),
        "Connector listener is not exclusively on the expected loopback address.");
      const origin = "http://" + host + ":" + match[1];
      const response = await fetch(origin + "/actuator/health/readiness",
        { redirect: "error", signal: AbortSignal.timeout(2000) }).catch(() => null);
      if (response?.ok && (await response.json()).status === "UP") return origin;
    }
    await sleep(250);
  }
  throw new Error("Connector readiness timed out.");
}

async function main() {
  check((smoke || mode === "--serve") && input && !extra.length,
    "Usage: node launch.mjs (--serve|--smoke) /path/to/vega.json");
  check(process.versions.node.startsWith("22.") && process.env.JAVA_HOME
    && /^JAVA_VERSION="21\./m.test(readFileSync(join(process.env.JAVA_HOME, "release"), "utf8")),
    "Use Node 22 and set JAVA_HOME to JDK 21.");
  const connectorPort = smoke ? 0 : port(process.env.CONNECTOR_PORT ?? "18082");
  const upstreamPort = smoke ? 0 : port(process.env.VEGA_PILOT_CALLBACK_PORT ?? "18782");
  check(smoke || connectorPort !== upstreamPort, "Connector and Vega ports must differ.");
  const key = smoke ? randomKey() : process.env.CONNECTOR_API_KEY;
  const internal = smoke ? randomKey() : process.env.VEGA_INTERNAL_KEY;
  check(key !== internal && [key, internal].every(s => typeof s === "string" && /^[A-Za-z0-9+_./=-]{32,256}$/.test(s)),
    "Set distinct ephemeral CONNECTOR_API_KEY and VEGA_INTERNAL_KEY values (32-256 URL-safe or base64 characters).");
  process.umask(0o077);
  const work = mkdtempSync(join(here, ".launch-"));
  let child, closed, pilot;
  const stop = () => child?.kill("SIGTERM");
  try {
    const { JAVA_HOME, HOME, PATH } = process.env;
    const env = { JAVA_HOME, HOME, PATH, TMPDIR: work, LANG: "en_GB.UTF-8" };
    const classpath = compile(work, env);
    if (smoke) pilot = await (await import("./smoke.mjs")).startVega(internal);
    const routes = join(work, "routing.json");
    writeFileSync(routes, routing(input, pilot?.port ?? upstreamPort), { mode: 0o600 });
    child = spawn(join(JAVA_HOME, "bin/java"), [
      "-Xmx256m", "-Djava.io.tmpdir=" + work, "-Djava.net.useSystemProxies=false",
      "-cp", classpath, "com.ai.infrastructure.connector.rest.AIFabricGenericRestConnectorApplication",
      "--spring.config.location=classpath:/application.yml", "--spring.main.banner-mode=off",
      "--server.address=" + host, "--server.port=" + connectorPort,
      "--management.endpoints.web.exposure.include=health", "--logging.level.root=ERROR",
      "--rest-connector.routing-config-location=" + pathToFileURL(routes).href
    ], { cwd: work, env: { ...env, CONNECTOR_API_KEY: key, VEGA_INTERNAL_KEY: internal,
      APP_ADMIN_API_KEY: randomKey() }, stdio: ["ignore", "inherit", "inherit"] });
    closed = once(child, "close");
    process.once("SIGTERM", stop);
    process.once("SIGINT", stop);
    const origin = await ready(child, connectorPort);
    console.log("Connector ready on " + origin + "; Vega on " + host + ":" + (pilot?.port ?? upstreamPort));
    if (smoke) await pilot.probe(origin, key);
    else {
      const [code, signal] = await closed;
      check(code === 0 || code === 143 || signal === "SIGTERM", "Connector exited unexpectedly.");
    }
  } finally {
    if (child && child.exitCode === null && child.signalCode === null) {
      stop();
      const force = setTimeout(() => child.kill("SIGKILL"), 6000);
      try { await closed; } finally { clearTimeout(force); }
    }
    await pilot?.close();
    rmSync(work, { recursive: true, force: true });
  }
}

main().catch(error => {
  console.error(error instanceof SyntaxError ? "Invalid Vega draft or response JSON." : error.message);
  process.exitCode = 1;
});
