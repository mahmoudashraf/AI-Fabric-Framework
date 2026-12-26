// Exercise the real Vega handlers and SQLite without listening, fetching or loading operator env.
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { IncomingMessage, ServerResponse } from "node:http";
import { Duplex } from "node:stream";
import test from "node:test";
import { createApp } from "../server/app.mjs";
import { createStore } from "../server/store.mjs";
import { configuration, listeners, verifyDraft } from "./pilot-vega.mjs";

function settings() {
  return {
    LOOMAI_DEPLOYMENT_ID: "test-deployment", LOOMAI_CUSTOMER_ID: "test-customer",
    LOOMAI_TENANT_ID: "test-tenant", LOOMAI_ASSERTION_AUDIENCE: "test-deployment",
    LOOMAI_TRUSTED_BACKEND_KEY: randomUUID(), LOOMAI_ASSERTION_SIGNING_KEY: randomUUID(),
    VEGA_INTERNAL_KEY: randomUUID(),
  };
}

test("pilot pins loopback, separates ports and ignores unrelated app configuration", () => {
  const source = { ...settings(), VEGA_PUBLIC_ORIGIN: "https://example.invalid", DEMO_ACCESS_CODE: "ignored" };
  const config = configuration(source);
  assert.equal(config.runtime.url, "http://127.0.0.1:18780");
  assert.equal(config.env.VEGA_PUBLIC_ORIGIN, "http://127.0.0.1:18781");
  assert.equal(config.callbackPort, 18782);
  assert.equal(config.env.DEMO_ACCESS_CODE, undefined);
  for (const value of ["https://example.invalid", "http://127.0.0.1:18780@invalid",
    "http://localhost:18782", "http://localhost:18780/chat", "http://0.0.0.0:1234"]) {
    assert.throws(() => configuration({ ...source, LOOMAI_RUNTIME_URL: value }));
  }
  assert.throws(() => configuration({ ...source, VEGA_PILOT_PORT: "18782" }));
  assert.throws(() => configuration({ ...source, VEGA_INTERNAL_KEY: "" }));
});

// Use Node's actual HTTP request and response streams, but keep the bytes in memory.
async function dispatch(server, method, path, body, headers = {}) {
  const chunks = [];
  const stream = new Duplex({
    read() {},
    write(chunk, _encoding, done) { chunks.push(chunk); done(); },
  });
  const req = new IncomingMessage(stream);
  const bytes = Buffer.from(JSON.stringify(body) ?? "");
  req.method = method;
  req.url = path;
  req.headers = { ...headers, "content-type": "application/json", "content-length": String(bytes.length) };
  req.push(bytes);
  req.complete = true;
  req.push(null);
  const res = new ServerResponse(req);
  res.assignSocket(stream);
  const finished = once(res, "finish");
  server.emit("request", req, res);
  await finished;
  stream.destroy();
  const payload = Buffer.concat(chunks).toString().split("\r\n\r\n")[1];
  return { status: res.statusCode, data: payload ? JSON.parse(payload) : null };
}

test("separate listeners enforce route and session boundaries; only a committed receipt proves a save", async (t) => {
  const { env, runtime } = configuration(settings());
  const store = createStore();
  t.after(() => store.close());
  const owner = store.createSession();
  const other = store.createSession();
  const token = randomUUID();
  const statuses = [];
  const { client, receiver } = listeners(createApp({ store, env }), token, (_req, status) => statuses.push(status));
  const execute = "/api/internal/actions/execute";
  const internal = { "x-vega-internal-key": env.VEGA_INTERNAL_KEY };
  const browser = { "x-pilot-driver": token, cookie: "vega_session_v2=" + owner.id };
  const workspace = async () => (await dispatch(client, "GET", "/api/workspace", undefined, browser)).data;
  assert.equal((await dispatch(receiver, "POST", "/api/assistant/messages", {}, browser)).status, 404);
  assert.equal((await dispatch(client, "POST", execute, {}, browser)).status, 404);
  assert.equal((await dispatch(client, "POST", "/api/session", {})).status, 404);
  const before = await workspace();
  const authContext = {
    deploymentId: runtime.deploymentId, customerId: runtime.customerId, tenantId: runtime.tenantId,
    issuer: runtime.issuer, sessionId: owner.id, subjectId: "vega:" + owner.id, subjectType: "END_USER",
    callerType: "TRUSTED_BACKEND", authMode: "PRIVATE_RUNTIME_BACKEND_MEDIATED",
    grantedScopes: ["vega:read", "vega:draft:write"], expiresAt: new Date(Date.now() + 60000).toISOString(),
  };
  const name = "Pilot Test Ltd";
  const key = randomUUID();
  const body = { trace: { authContext }, actionId: "vega_update_application", idempotencyKey: key };
  const post = (params) => dispatch(receiver, "POST", execute, { ...body, params }, internal);
  assert.equal((await post({ applicationId: other.application.id, entity: name })).status, 403);
  assert.equal((await post({ declarationsConfirmed: "true", entity: name })).status, 400);
  assert.equal(store.receipt(owner.id, key), null);
  const current = await workspace();
  verifyDraft({ scenario: "protected", before, after: current });
  assert.throws(() => verifyDraft({ scenario: "write", before, after: current, name }));
  const saved = await post({ entity: name });
  assert.equal(saved.status, 200);
  const receipt = store.receipt(owner.id, key);
  assert.deepEqual(receipt, saved.data.data);
  assert.equal(store.receipt(other.id, key), null);
  assert.deepEqual((await post({ entity: name })).data.data, receipt);
  const after = await workspace();
  verifyDraft({ scenario: "write", before, after, name, receipt });
  assert.throws(() => verifyDraft({ scenario: "read", before, after }));
  assert.throws(() => verifyDraft({ scenario: "write", before, after, name: "Different", receipt }));
  assert.deepEqual(store.session(other.id).application, other.application);
  assert.deepEqual(statuses, [403, 400, 200, 200]);
});
