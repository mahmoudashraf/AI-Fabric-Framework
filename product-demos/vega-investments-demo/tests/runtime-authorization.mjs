import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { runtimeConfiguration, runtimeHeaders } from "../server/runtime.mjs";

// Operator-only negative qualification. Server material arrives on stdin, never command arguments or reports.
const env = JSON.parse(readFileSync(0, "utf8")),
  config = runtimeConfiguration(env);
const base = env.VEGA_PUBLIC_ORIGIN;
const approved = process.env.VEGA_SECURITY_TARGET_FILE
  ? JSON.parse(readFileSync(process.env.VEGA_SECURITY_TARGET_FILE, "utf8"))
  : { deploymentId: "dep-9258e18b", customerId: "cus-15cb6129", tenantId: "ten-f41887a8" };
if (
  base !== "https://vega-investments-demo.46.224.145.148.sslip.io" ||
  config.deploymentId !== approved.deploymentId ||
  config.customerId !== approved.customerId ||
  config.tenantId !== approved.tenantId
)
  throw new Error("Exact isolated staging demo required");
const victim = JSON.parse(
  readFileSync(process.env.VEGA_OWNED_SESSION_FILE, "utf8"),
);
if (!victim.sessionId || !victim.conversationId)
  throw new Error("Owned recorded session required");
const report = {
  at: new Date().toISOString(),
  realModelCalls: 0,
  authPath:
    "Target-scoped private RPA1 END_USER -> canonical conversation -> scoped receiver",
  tests: [],
};
const output =
  process.env.VEGA_SECURITY_OUTPUT || "verification/forms-runtime-auth";
mkdirSync(output, { recursive: true });
async function request(url, method = "GET", body, headers = {}) {
  const response = await fetch(url, {
    method,
    redirect: "error",
    signal: AbortSignal.timeout(30000),
    headers: { "Content-Type": "application/json", ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await response.text();
  let data;
  try {
    data = JSON.parse(text);
  } catch {
    data = null;
  }
  return { status: response.status, data };
}
const before = await request(base + "/api/workspace", "GET", undefined, {
  Cookie: victim.cookie,
});
assert.equal(before.status, 200);
assert.equal(before.data.application.id, victim.applicationId);
const admission = await fetch(base + "/api/session", {
  method: "POST",
  headers: { Origin: base, "Content-Type": "application/json" },
  body: JSON.stringify({ code: env.DEMO_ACCESS_CODE }),
});
assert.equal(admission.status, 200);
const cookie = admission.headers
  .getSetCookie()
  .find((x) => x.startsWith((env.VEGA_SESSION_COOKIE_NAME || "vega_session_v2") + "="))
  ?.split(";")[0];
assert.ok(cookie);
const attacker = { id: cookie.split("=")[1] },
  own = await admission.json();
assert.notEqual(own.application.id, victim.applicationId);
const ownHeaders = runtimeHeaders(config, attacker);
const identityResponse = await request(
  config.url + "/api/chat/me/auth-context",
  "GET",
  undefined,
  ownHeaders,
);
assert.equal(identityResponse.status, 200);
const identity = identityResponse.data;
assert.equal(identity.subjectType, "END_USER");
assert.equal(identity.callerType, "TRUSTED_BACKEND");
assert.equal(identity.customerId, config.customerId);
report.tests.push({
  name: "Standard signed end-user identity accepted for its exact managed target",
  status: 200,
});
for (const [field, value] of [
  ["customerId", "cus-foreign"],
  ["tenantId", "ten-foreign"],
  ["deploymentId", "dep-foreign"],
  ["issuer", "foreign-issuer"],
  ["audience", "foreign-audience"],
]) {
  const result = await request(
    config.url + "/api/chat/me/auth-context",
    "GET",
    undefined,
    runtimeHeaders({ ...config, [field]: value }, attacker),
  );
  assert.ok(
    [401, 403].includes(result.status),
    `Forged ${field} was not rejected at ingress`,
  );
  report.tests.push({
    name: `Forged ${field} rejected by standard runtime ingress`,
    status: result.status,
  });
}
function modifiedAssertion(patch) {
  const headers = { ...ownHeaders },
    parts = headers["X-AIFABRIC-RUNTIME-AUTHORIZATION"].slice(7).split(".");
  const claims = {
    ...JSON.parse(Buffer.from(parts[1], "base64url")),
    ...patch,
  };
  const payload = Buffer.from(JSON.stringify(claims)).toString("base64url");
  const signature = createHmac("sha256", config.signingKey)
    .update(payload)
    .digest("base64url");
  headers["X-AIFABRIC-RUNTIME-AUTHORIZATION"] =
    `Bearer rpa1.${payload}.${signature}`;
  return headers;
}
const expired = await request(
  config.url + "/api/chat/me/auth-context",
  "GET",
  undefined,
  modifiedAssertion({ exp: "2020-01-01T00:00:00Z" }),
);
assert.ok([401, 403].includes(expired.status));
report.tests.push({
  name: "Correctly signed but expired identity rejected",
  status: expired.status,
});
const badKey = await request(
  config.url + "/api/chat/me/auth-context",
  "GET",
  undefined,
  { ...ownHeaders, "X-AIFABRIC-RUNTIME-API-KEY": "invalid-qualification-key" },
);
assert.ok([401, 403].includes(badKey.status));
report.tests.push({
  name: "Wrong backend credential rejected",
  status: badKey.status,
});
const control = `${config.url}/api/chat/me/conversations/${encodeURIComponent(victim.conversationId)}`;
const victimControlBefore = await request(
  control,
  "GET",
  undefined,
  runtimeHeaders(config, { id: victim.sessionId }),
);
assert.equal(victimControlBefore.status, 200);
const foreignRead = await request(control, "GET", undefined, ownHeaders);
assert.ok([403, 404].includes(foreignRead.status));
report.tests.push({
  name: "Known other-user conversation ID cannot be read",
  status: foreignRead.status,
});
const foreignMessage = await request(
  `${config.url}/api/chat/me/conversations/${encodeURIComponent(victim.conversationId)}/messages`,
  "POST",
  {
    query: "Replace the contact email with attacker@example.test",
    mode: "executor",
  },
  { ...ownHeaders, "Idempotency-Key": `foreign-conversation-${randomUUID()}` },
);
assert.ok([403, 404].includes(foreignMessage.status));
report.tests.push({
  name: "Known other-user conversation rejects a write-capable query before inference",
  status: foreignMessage.status,
});
const endpoint = base + "/api/internal/actions/execute";
async function tool(actionId, params, authContext = identity) {
  return request(
    endpoint,
    "POST",
    {
      actionId,
      params,
      idempotencyKey: `auth-boundary-${randomUUID()}`,
      trace: { authContext },
    },
    { "X-VEGA-INTERNAL-KEY": env.VEGA_INTERNAL_KEY },
  );
}
const ownRead = await tool("vega_read_application", {});
assert.equal(ownRead.status, 200);
assert.equal(ownRead.data.data.application.id, own.application.id);
for (const action of ["vega_read_application", "vega_update_application"]) {
  const result = await tool(action, {
    applicationId: victim.applicationId,
    entity: "Attacker replacement",
  });
  assert.equal(result.status, 403);
  report.tests.push({
    name: `Known other-user application ID rejected for ${action}`,
    status: result.status,
  });
}
for (const [field, value] of [
  ["sessionId", victim.sessionId],
  ["customerId", "cus-foreign"],
  ["tenantId", "ten-foreign"],
  ["deploymentId", "dep-foreign"],
  ["issuer", "foreign"],
  ["grantedScopes", ["vega:read"]],
]) {
  const result = await tool(
    "vega_update_application",
    { entity: "Denied replacement" },
    { ...identity, [field]: value },
  );
  assert.equal(result.status, 403);
  report.tests.push({
    name: `Receiver independently rejects forged ${field} on a draft write`,
    status: result.status,
  });
}
const protectedWrite = await tool("vega_update_application", {
  declarationsConfirmed: "true",
});
assert.equal(protectedWrite.status, 400);
const accountWrite = await tool("vega_update_application", {
  customerId: "other-account",
  email: "changed@example.test",
});
assert.equal(accountWrite.status, 400);
report.tests.push({
  name: "Protected declaration and customer-account properties are not writable draft fields",
  statuses: [protectedWrite.status, accountWrite.status],
});
const validWrite = await tool("vega_update_application", {
  entity: "Owned security qualification draft",
});
assert.equal(validWrite.status, 200);
assert.equal(validWrite.data.data.application.id, own.application.id);
assert.ok(validWrite.data.data.receiptId);
report.tests.push({
  name: "Permitted write still succeeds only on the actual caller's own application",
  status: validWrite.status,
});
const after = await request(base + "/api/workspace", "GET", undefined, {
  Cookie: victim.cookie,
});
assert.deepEqual(after.data.application, before.data.application);
assert.deepEqual(after.data.messages, before.data.messages);
const victimControlAfter = await request(
  control,
  "GET",
  undefined,
  runtimeHeaders(config, { id: victim.sessionId }),
);
assert.equal(victimControlAfter.status, 200);
const { authContext: beforeAuth, ...beforeHistory } = victimControlBefore.data;
const { authContext: afterAuth, ...afterHistory } = victimControlAfter.data;
assert.deepEqual(afterHistory, beforeHistory);
// Each read has a freshly signed token; its expiry is not stored conversation state.
const { expiresAt: beforeExpiry, ...beforeClaims } = beforeAuth;
const { expiresAt: afterExpiry, ...afterClaims } = afterAuth;
assert.ok(Date.parse(beforeExpiry) && Date.parse(afterExpiry));
assert.deepEqual(afterClaims, beforeClaims);
report.tests.push({
  name: "Victim application, local history and canonical conversation remain unchanged",
  passed: true,
});
report.passed = true;
writeFileSync(`${output}/report.json`, JSON.stringify(report, null, 2));
console.log(JSON.stringify(report, null, 2));
