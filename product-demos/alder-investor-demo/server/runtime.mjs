import { createHmac, randomUUID } from "node:crypto";

export function runtimeConfiguration(env = process.env) {
  const config = {
    url: env.LOOMAI_RUNTIME_URL,
    deploymentId: env.LOOMAI_DEPLOYMENT_ID,
    customerId: env.LOOMAI_CUSTOMER_ID,
    tenantId: env.LOOMAI_TENANT_ID,
    key: env.LOOMAI_TRUSTED_BACKEND_KEY,
    signingKey: env.LOOMAI_ASSERTION_SIGNING_KEY,
    issuer: env.LOOMAI_ASSERTION_ISSUER || "alder-demo-backend",
    audience: env.LOOMAI_ASSERTION_AUDIENCE,
  };
  config.configured = Object.values(config).every(Boolean);
  if (config.url) {
    const url = new URL(config.url);
    if (
      url.protocol !== "https:" &&
      !(
        env.NODE_ENV !== "production" &&
        ["localhost", "127.0.0.1"].includes(url.hostname)
      )
    ) {
      throw new Error("The configured Brain must use HTTPS.");
    }
    if (
      url.username ||
      url.password ||
      url.search ||
      url.hash ||
      url.pathname !== "/"
    )
      throw new Error("Use a runtime origin, not a credential or request URL.");
    config.url = url.origin;
  }
  return config;
}

export function runtimeHeaders(config, session) {
  const payload = Buffer.from(
    JSON.stringify({
      sub: `alder:${session.id}`,
      subjectType: "END_USER",
      callerType: "TRUSTED_BACKEND",
      authMode: "PRIVATE_RUNTIME_BACKEND_MEDIATED",
      sessionId: session.id,
      deploymentId: config.deploymentId,
      tenantId: config.tenantId,
      customerId: config.customerId,
      iss: config.issuer,
      aud: config.audience,
      scopes: [
        "chat:query",
        "chat:messages",
        "chat:conversations",
        "alder:read",
        "alder:draft:write",
      ],
      exp: new Date(Date.now() + 120_000).toISOString(),
    }),
  ).toString("base64url");
  const signature = createHmac("sha256", config.signingKey)
    .update(payload)
    .digest("base64url");
  return {
    "Content-Type": "application/json",
    "X-AIFABRIC-RUNTIME-API-KEY": config.key,
    "X-AIFABRIC-RUNTIME-AUTHORIZATION": `Bearer rpa1.${payload}.${signature}`,
  };
}

export async function queryBrain(
  config,
  session,
  query,
  signal,
  transport = fetch,
  availableInformation = {},
) {
  if (!config.configured)
    throw Object.assign(
      new Error(
        "The staging Brain is not connected yet. Manual workspace controls remain available.",
      ),
      { status: 503, code: "BRAIN_NOT_CONFIGURED" },
    );
  if (!session.conversation)
    throw new Error("A server-owned canonical conversation is required.");
  const response = await transport(
    `${config.url}/api/chat/me/conversations/${encodeURIComponent(session.conversation)}/messages`,
    {
      method: "POST",
      redirect: "error",
      signal,
      headers: {
        ...runtimeHeaders(config, session),
        "Idempotency-Key": `alder-message-${randomUUID()}`,
      },
      body: JSON.stringify({
        query,
        mode: "executor",
        conversationId: session.conversation || undefined,
        context: {
          applicationId: session.application.id,
          experience: "alder-investor-workspace",
          syntheticData: true,
          availableInformation,
          declaredUserIntent:
            "Investor application assistance; no investment execution",
        },
      }),
    },
  );
  if (!response.ok)
    throw Object.assign(
      new Error(
        `The staging Brain returned HTTP ${response.status}. No successful operation is inferred.`,
      ),
      { status: 502, code: "BRAIN_UNAVAILABLE" },
    );
  const result = await response.json();
  if (!result || typeof result !== "object")
    throw Object.assign(new Error("The Brain returned an invalid response."), {
      status: 502,
    });
  if (result.conversationId !== session.conversation)
    throw Object.assign(
      new Error(
        "The Brain returned a different conversation. The result was not attached to this session.",
      ),
      { status: 502 },
    );
  return result;
}

const layouts = new Set([
  "overview",
  "application",
  "comparison",
  "documents",
  "canvas",
]);
// Only actual, successful tool payloads can choose a UI component. Narrative text is never executable UI.
export function workspaceFromResult(result) {
  const candidates = [];
  for (const action of (Array.isArray(result.actions)
    ? result.actions
    : []
  ).slice(0, 30)) {
    if (action.actionResult?.success === true)
      candidates.push(action.actionResult.data);
  }
  for (const item of (Array.isArray(result.results)
    ? result.results
    : []
  ).slice(0, 30)) {
    if (item.success === true && item.actionResult?.success === true)
      candidates.push(item.actionResult.data);
  }
  let chosen = null;
  for (const data of candidates) {
    const candidate =
      data?.result?.workspace ?? data?.workspace ?? data?.data?.workspace;
    if (
      candidate?.schemaVersion === "alder.workspace.v1" &&
      layouts.has(candidate.layout)
    ) {
      chosen = {
        schemaVersion: candidate.schemaVersion,
        layout: candidate.layout,
        focus: [
          "registry",
          "declarations",
          "contact",
          "liquidity",
          "overview",
        ].includes(candidate.focus)
          ? candidate.focus
          : "overview",
      };
    }
  }
  return chosen;
}
