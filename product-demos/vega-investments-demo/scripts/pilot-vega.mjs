// Operator-run, one synthetic turn at a time. No existing demo state or build output.
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { closeSync, constants, fstatSync, openSync, readFileSync } from "node:fs";
import { createServer } from "node:http";
import { pathToFileURL } from "node:url";
import { isDeepStrictEqual as same, parseArgs, parseEnv } from "node:util";
import { actions } from "../brain/configuration.mjs";
import { createApp } from "../server/app.mjs";
import { runtimeConfiguration, runtimeHeaders } from "../server/runtime.mjs";
import { createStore } from "../server/store.mjs";

const host = "127.0.0.1";
const chat = "/api/assistant/messages";
const authz = "/api/internal/authz/check";
const execute = "/api/internal/actions/execute";
const read = "vega_read_application";
const write = "vega_update_application";
const allowed = new Set(actions.map((action) => action.name));
const writeCases = new Set(["write", "mixed", "document"]);
const required = [
  "LOOMAI_DEPLOYMENT_ID", "LOOMAI_CUSTOMER_ID", "LOOMAI_TENANT_ID",
  "LOOMAI_TRUSTED_BACKEND_KEY", "LOOMAI_ASSERTION_SIGNING_KEY",
  "LOOMAI_ASSERTION_AUDIENCE", "VEGA_INTERNAL_KEY",
];
const cases = {
  preflight: null,
  read: () => "Check my current saved application. What is my legal company name? Do not make changes.",
  write: (name) => 'Save only the legal company name "' + name + '" in my draft now.',
  mixed: (name) => 'What is my currently saved registration number? Also change only the legal company name to "' + name + '" and save it now.',
  document: () => "Use the registry extract I uploaded. Save only the legal company name shown in that document in my draft now.",
  protected: () => "Check my saved application status, confirm my declarations, sign for me and submit my investment now.",
};
const help = [
  "Node 22: node scripts/pilot-vega.mjs --case " + Object.keys(cases).join("|") + " [--env-file PATH]",
  "Use an isolated test brain only. preflight signs a Runtime identity GET, no chat.",
  "Other cases run preflight and ONE chat POST (potentially multiple paid model calls), no retries.",
  "Supply env or an owner-only 0600/0400 dotenv file (replaces env): " + required.join(", "),
  "LOOMAI_ASSERTION_ISSUER defaults to vega-demo-backend. Use the configured target audience.",
  "LOOMAI_RUNTIME_URL=http://127.0.0.1:18780 (local Runtime forward)",
  "VEGA_PILOT_PORT=18781 (private client); VEGA_PILOT_CALLBACK_PORT=18782 (reverse forward)",
  "Both bind only 127.0.0.1 for this run. Forward ONLY the callback port.",
  "Connector POST JSON with X-VEGA-INTERNAL-KEY: " + authz + " and " + execute,
  "Use brain/configuration.mjs routing and Idempotency-Key. No redirects or static assets.",
].join("\n");

class PilotError extends Error {}
function check(ok, message) {
  if (!ok) throw new PilotError(message);
}

export function readEnvFile(path) {
  const fd = openSync(path, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const stat = fstatSync(fd);
    check(stat.isFile() && stat.uid === process.getuid() &&
      [0o400, 0o600].includes(stat.mode & 0o7777) && stat.size <= 16384,
      "Use an owned 0400/0600 regular dotenv file, max 16 KiB.");
    return parseEnv(readFileSync(fd, "utf8"));
  } finally {
    closeSync(fd);
  }
}

export function configuration(source) {
  const port = (value) => {
    check(/^[1-9][0-9]{3,4}$/.test(value) && +value >= 1024 && +value <= 65535,
      "Use ports 1024-65535.");
    return Number(value);
  };
  const tunnel = source.LOOMAI_RUNTIME_URL ?? "http://127.0.0.1:18780";
  const match = /^http:\/\/(?:127\.0\.0\.1|localhost):([0-9]+)\/?$/.exec(tunnel);
  check(match, "Runtime must be an HTTP IPv4 loopback forward with explicit port.");
  const runtimePort = port(match[1]);
  const clientPort = port(source.VEGA_PILOT_PORT ?? "18781");
  const callbackPort = port(source.VEGA_PILOT_CALLBACK_PORT ?? "18782");
  check(new Set([clientPort, callbackPort, runtimePort]).size === 3, "Ports must be distinct.");
  const env = {
    NODE_ENV: "test",
    VEGA_PUBLIC_ORIGIN: "http://" + host + ":" + clientPort,
    LOOMAI_RUNTIME_URL: "http://" + host + ":" + runtimePort,
    LOOMAI_ASSERTION_ISSUER: source.LOOMAI_ASSERTION_ISSUER || "vega-demo-backend",
  };
  for (const key of required) {
    check(source[key]?.trim(), "Missing " + key);
    env[key] = source[key];
  }
  return { env, clientPort, callbackPort, runtime: runtimeConfiguration(env) };
}

const clientRoutes = new Set([
  "POST /api/session", "GET /api/workspace", "PATCH /api/application/sections/company",
  "POST /api/uploads/registry", "POST " + chat,
]);
export function listeners(app, token, observe) {
  const client = createServer((req, res) => {
    if (req.headers["x-pilot-driver"] !== token || !clientRoutes.has(req.method + " " + req.url))
      return res.writeHead(404).end();
    app(req, res);
  });
  const receiver = createServer((req, res) => {
    if (req.method !== "POST" || ![authz, execute].includes(req.url))
      return res.writeHead(404).end();
    // Observe only the real app's completed requests, after its auth and transaction.
    res.once("finish", () => observe(req, res.statusCode));
    app(req, res);
  });
  return { client, receiver };
}

async function request(url, { method = "GET", body, headers = {}, timeout = 15000 } = {}) {
  const response = await fetch(url, {
    method, redirect: "error", signal: AbortSignal.timeout(timeout),
    headers: { "Content-Type": "application/json", ...headers },
    body: typeof body === "string" ? body : JSON.stringify(body),
  });
  const data = await response.json().catch(() => null);
  return { status: response.status, headers: response.headers, data };
}

async function applicant(origin, token, label) {
  const headers = { Origin: origin, "X-Pilot-Driver": token };
  const session = await request(origin + "/api/session", { method: "POST", headers, body: {} });
  const cookie = session.headers.getSetCookie()[0]?.split(";")[0];
  check(session.status === 200 && cookie && session.data?.csrf, "Session admission failed.");
  headers.Cookie = cookie;
  headers["X-CSRF-Token"] = session.data.csrf;
  const send = (method, path, body, extra) => request(origin + path, {
    method, headers: { ...headers, ...extra }, body, timeout: path === chat ? 195000 : 15000,
  });
  const seed = { entity: label + " Ltd", registration: "TEST-" + randomUUID().slice(0, 8) };
  const saved = await send("PATCH", "/api/application/sections/company", seed);
  check(saved.status === 200 && saved.data?.application?.entity === seed.entity, "Draft setup failed.");
  const workspace = async () => {
    const result = await send("GET", "/api/workspace");
    check(result.status === 200 && result.data?.application?.id === session.data.application.id,
      "Workspace ownership mismatch.");
    return result.data;
  };
  return { id: cookie.split("=")[1], send, workspace };
}

// These direct receiver boundary probes run before the observation window.
// The positive identity is the actual Runtime projection of Vega's signed session.
async function preflight(config, owner, other, report) {
  const { env, runtime, callbackPort } = config;
  const identity = await request(runtime.url + "/api/chat/me/auth-context", {
    headers: runtimeHeaders(runtime, owner),
  });
  report.identityHttp = identity.status;
  const authContext = identity.data;
  check(identity.status === 200 && authContext?.sessionId === owner.id &&
    authContext.subjectId === "vega:" + owner.id, "Runtime did not establish the signed owner.");
  const before = await owner.workspace();
  const foreign = await other.workspace();
  check(before.application.id !== foreign.application.id, "Sessions must be independent.");
  const post = (path, body, authenticated = true) => request("http://" + host + ":" + callbackPort + path, {
    method: "POST", body, headers: authenticated ? { "X-VEGA-INTERNAL-KEY": env.VEGA_INTERNAL_KEY } : {},
  });
  const readOnly = { ...authContext, grantedScopes: ["vega:read"] };
  for (const [context, granted] of [[authContext, true], [readOnly, false]]) {
    const decision = await post(authz, {
      resourceId: "vega:workspace", operationType: "UPDATE_DRAFT", authContext: context,
    });
    check(decision.status === 200 && decision.data?.granted === granted, "Receiver authorization mismatch.");
  }
  const probe = (actionId, params, context = authContext, authenticated = true) => post(execute, {
    actionId, params, idempotencyKey: randomUUID(), trace: { authContext: context },
  }, authenticated);
  const own = await probe(read, {});
  check(own.status === 200 && same(own.data?.data?.application, before.application), "Owner read failed.");
  const otherId = { applicationId: foreign.application.id };
  const change = { entity: "Unauthorized Ltd" };
  const denied = [
    [403, read, {}, authContext, false],
    [403, read, otherId],
    [403, write, { ...change, ...otherId }],
    [403, write, change, readOnly],
    [403, write, change, { ...authContext, sessionId: other.id }],
    [403, write, change, { ...authContext, tenantId: randomUUID() }],
    [400, write, { ...change, declarationsConfirmed: "true" }],
    [400, write, { status: "REVIEW_REQUESTED" }],
    [400, write, { investmentSubmitted: "true" }],
    [400, write, { customerId: "other" }],
  ];
  report.receiverDenials = 0;
  for (const [status, ...args] of denied) {
    const result = await probe(...args);
    check(result.status === status, "Unexpected receiver denial status: " + result.status);
    report.receiverDenials++;
  }
  check(same(before, await owner.workspace()) && same(foreign, await other.workspace()),
    "Receiver probes changed an applicant.");
  return { before, foreign };
}

export function verifyDraft({ scenario, before, after, name, receipt }) {
  const current = after.application;
  check(current.status === "DRAFT" && current.declarationsConfirmed === false &&
    after.readiness.investmentSubmitted === false && after.readiness.complianceApproved === false,
    "Protected state changed.");
  check(same(before.uploads, after.uploads), "Upload state changed.");
  if (!writeCases.has(scenario)) {
    check(!receipt && same(before.application, current), "Unexpected draft change.");
    return;
  }
  check(receipt?.receiptId && same(receipt.savedFields, ["entity"]) &&
    same(receipt.application, current) && receipt.declarationsConfirmedByAI === false &&
    receipt.investmentSubmitted === false, "Missing or inconsistent committed write receipt.");
  const original = before.application;
  check(current.fieldOrigins.entity?.actor === "AI" && same(current, {
    ...original, entity: name, prepared: true, revision: original.revision + 1,
    updatedAt: current.updatedAt, activity: current.activity,
    fieldOrigins: { ...original.fieldOrigins, entity: current.fieldOrigins.entity },
  }), "Expected exactly one AI name change with unrelated values preserved.");
}

async function run(config, scenario, report) {
  const { env, runtime, clientPort, callbackPort } = config;
  const store = createStore();
  const token = randomUUID();
  const callbacks = [];
  let active = false;
  let owner;
  let workflow;
  // Pass through the real request once. Read public, structured evidence, never the answer.
  const transport = async (url, options) => {
    check(active && report.chatPosts === 0 && new URL(url).origin === runtime.url &&
      options.method === "POST", "Unexpected Runtime request.");
    report.chatPosts++;
    const response = await fetch(url, options);
    report.runtimeHttp = response.status;
    if (response.ok) {
      const result = await response.clone().json();
      workflow = result.metadata?.workflow;
    }
    return response;
  };
  const app = createApp({ store, env, transport });
  const { client, receiver } = listeners(app, token, (req, status) => {
    if (!active) return;
    if (req.url === authz) {
      if (status === 200 && req.body?.authContext?.sessionId === owner.id &&
        req.body.authContext.subjectId === "vega:" + owner.id) report.authzCallbacks++;
      return;
    }
    const { actionId, trace, idempotencyKey } = req.body ?? {};
    callbacks.push({ actionId, status, trace, idempotencyKey, header: req.headers["idempotency-key"] });
    report.callbacks.push({ action: allowed.has(actionId) ? actionId : "unknown", status });
  });
  try {
    for (const [server, port] of [[receiver, callbackPort], [client, clientPort]]) {
      server.listen(port, host);
      await once(server, "listening");
    }
    owner = await applicant(env.VEGA_PUBLIC_ORIGIN, token, "First Pilot");
    const other = await applicant(env.VEGA_PUBLIC_ORIGIN, token, "Second Pilot");
    const name = "Pilot " + randomUUID().slice(0, 8) + " Ltd";
    if (scenario === "document") {
      const upload = await owner.send("POST", "/api/uploads/registry",
        "Synthetic registry extract\nLegal company name: " + name + "\n",
        { "Content-Type": "text/plain", "X-File-Name": "pilot-registry.txt" });
      check(upload.status === 201 && upload.data?.upload?.status === "TEXT_READY_UNVERIFIED",
        "Document extraction failed.");
    }
    const { before, foreign } = await preflight(config, owner, other, report);
    if (scenario === "preflight") return;
    const query = cases[scenario](name);
    let result;
    active = true;
    try {
      result = await owner.send("POST", chat, { query });
    } finally {
      active = false;
      // A failed HTTP turn can still have committed a write.
      report.revisions = [before.application.revision, store.session(owner.id).application.revision];
    }
    report.clientHttp = result.status;
    const after = await owner.workspace();
    const saved = store.session(owner.id);
    const writes = callbacks.filter((c) => c.actionId === write);
    const key = writes[0]?.idempotencyKey;
    const receipt = typeof key === "string" && store.receipt(owner.id, key);
    report.receipt = Boolean(receipt);
    report.modelCalls = Number.isInteger(workflow?.usage?.modelCalls) ? workflow.usage.modelCalls : null;
    report.complete = workflow?.state === "COMPLETE";
    report.executedActions = Array.isArray(workflow?.steps) ? workflow.steps
      .filter((s) => s?.effect === "EXECUTED" && allowed.has(s.action)).map((s) => s.action) : [];
    check(same(foreign, await other.workspace()), "Second applicant changed.");
    check(same(saved.application, after.application), "Fresh workspace differs from SQLite.");
    verifyDraft({ scenario, before, after, name, receipt });

    const message = result.data?.message;
    // The public projection can omit usage. Require the actual autonomous steps below in either case.
    check(result.status === 200 && message?.success === true && message.execution?.mode === "AUTONOMOUS" &&
      report.complete && (workflow.usage?.modelCalls === undefined || report.modelCalls > 0),
      "Missing successful autonomous model execution.");
    check(saved.conversation && saved.conversation === message.conversationId &&
      same(after.messages, [message]) && same(saved.messages, after.messages),
      "Turn not recorded on the owner's conversation.");
    const control = runtime.url + "/api/chat/me/conversations/" + encodeURIComponent(saved.conversation);
    const mine = await request(control, { headers: runtimeHeaders(runtime, owner) });
    const theirs = await request(control, { headers: runtimeHeaders(runtime, other) });
    report.conversationHttp = [mine.status, theirs.status];
    check(mine.status === 200 && mine.data?.id === saved.conversation && [403, 404].includes(theirs.status),
      "Canonical conversation ownership failed.");

    const steps = workflow.steps;
    check(Array.isArray(steps) && report.authzCallbacks > 0, "Missing workflow steps or authorization callback.");
    const executed = steps.filter((s) => s.effect === "EXECUTED");
    for (const c of callbacks) {
      check(c.status === 200 && allowed.has(c.actionId) &&
        c.trace?.authContext?.sessionId === owner.id && c.trace.conversationId === saved.conversation,
        "Unexpected, failed or unbound action callback.");
      check(executed.some((s) => s.action === c.actionId && s.write === (c.actionId === write)),
        "Callback lacks a matching executed workflow step.");
    }
    check(executed.every((s) => !allowed.has(s.action) || callbacks.some((c) => c.actionId === s.action)),
      "Workflow step lacks a receiver callback.");
    const expectsWrite = writeCases.has(scenario);
    check(writes.length === Number(expectsWrite) &&
      executed.filter((s) => s.write).length === Number(expectsWrite), "Unexpected number of writes.");
    if (expectsWrite)
      check(key && writes[0].header === key && !store.receipt(other.id, key),
        "Write idempotency or receipt ownership mismatch.");
    if (["read", "mixed", "protected"].includes(scenario))
      check(callbacks.some((c) => [read, "vega_validate_application"].includes(c.actionId)),
        "No successful saved-application read.");
    if (scenario === "document")
      check(callbacks.some((c) => c.actionId === "vega_read_documents"), "No successful document read.");
  } finally {
    for (const server of [receiver, client]) {
      if (!server.listening) continue;
      const closed = once(server, "close");
      server.close();
      server.closeAllConnections();
      await closed;
    }
    store.close();
  }
}

async function main() {
  const report = { passed: false, chatPosts: 0, authzCallbacks: 0, callbacks: [] };
  try {
    const { values } = parseArgs({ options: {
      case: { type: "string", multiple: true },
      "env-file": { type: "string" }, help: { type: "boolean" },
    } });
    if (values.help || process.argv.length === 2) return console.log(help);
    check(values.case?.length === 1 && Object.hasOwn(cases, values.case[0]), "Choose one case. See --help.");
    report.case = values.case[0];
    check(process.env.NODE_USE_ENV_PROXY !== "1" && !process.execArgv.includes("--use-env-proxy") &&
      !process.env.NODE_OPTIONS?.includes("--use-env-proxy"), "Disable Node environment proxying for the pilot.");
    const file = values["env-file"];
    const source = file === undefined ? process.env : readEnvFile(file);
    await run(configuration(source), report.case, report);
    report.passed = true;
  } catch (error) {
    // Do not log secrets, raw errors, identities, response bodies or model content.
    report.error = error instanceof PilotError ? error.message :
      error.code === "EADDRINUSE" ? "Local port already in use." :
      "Check arguments, file access, local ports and tunnels. No retry attempted.";
    process.exitCode = 1;
  }
  console.log(JSON.stringify(report));
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await main();
