import { createApp } from "../server/app.mjs";
import { createStore } from "../server/store.mjs";
import { fields } from "../shared/application.mjs";

export const completeValues = Object.fromEntries(
  fields.map((f) => [
    f.name,
    f.options?.[0] ||
      (f.type === "email"
        ? "person@example.test"
        : f.type === "date"
          ? "2017-04-12"
          : f.type === "number"
            ? String(f.min + 1)
            : `Synthetic ${f.label}`),
  ]),
);

export const testEnv = {
  LOOMAI_RUNTIME_URL: "https://alder-staging-runtime.example.test",
  LOOMAI_DEPLOYMENT_ID: "dep-alder-test",
  LOOMAI_CUSTOMER_ID: "cus-alder-test",
  LOOMAI_TENANT_ID: "ten-alder-test",
  LOOMAI_TRUSTED_BACKEND_KEY: "test-runtime-key",
  LOOMAI_ASSERTION_SIGNING_KEY: "test-signing-key",
  LOOMAI_ASSERTION_AUDIENCE: "dep-alder-test",
  ALDER_INTERNAL_KEY: "test-adapter-key",
};

export async function fixture(options = {}) {
  const store = createStore(),
    server = createApp({ store, env: testEnv, ...options }).listen(
      0,
      "127.0.0.1",
    );
  await new Promise((resolve) => server.once("listening", resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  async function request(
    path,
    { method = "GET", body, headers = {}, cookie, csrf, raw = false } = {},
  ) {
    const r = await fetch(base + path, {
      method,
      headers: {
        Origin: base,
        ...(raw ? {} : { "Content-Type": "application/json" }),
        ...(cookie ? { Cookie: cookie } : {}),
        ...(csrf ? { "X-CSRF-Token": csrf } : {}),
        ...headers,
      },
      body: body === undefined ? undefined : raw ? body : JSON.stringify(body),
    });
    const text = await r.text();
    let data;
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
    return { status: r.status, data, headers: r.headers };
  }
  async function session() {
    const r = await request("/api/session", { method: "POST", body: {} });
    const cookie = r.headers.get("set-cookie").split(";")[0];
    const id = cookie.split("=")[1];
    return {
      ...r.data,
      id,
      cookie,
      headers: { Cookie: cookie, "X-CSRF-Token": r.data.csrf },
    };
  }
  function context(s, extra = {}) {
    return {
      subjectId: `alder:${s.id}`,
      sessionId: s.id,
      subjectType: "END_USER",
      authMode: "PRIVATE_RUNTIME_BACKEND_MEDIATED",
      callerType: "TRUSTED_BACKEND",
      deploymentId: testEnv.LOOMAI_DEPLOYMENT_ID,
      customerId: testEnv.LOOMAI_CUSTOMER_ID,
      tenantId: testEnv.LOOMAI_TENANT_ID,
      issuer: "alder-demo-backend",
      expiresAt: new Date(Date.now() + 60000).toISOString(),
      grantedScopes: ["alder:read", "alder:draft:write"],
      ...extra,
    };
  }
  async function action(s, actionId, params = {}, options = {}) {
    return request("/api/internal/actions/execute", {
      method: "POST",
      headers: { "X-ALDER-INTERNAL-KEY": testEnv.ALDER_INTERNAL_KEY },
      body: {
        actionId,
        params,
        idempotencyKey: options.key || "test-key",
        trace: { authContext: context(s, options.context) },
      },
    });
  }
  return {
    store,
    server,
    base,
    request,
    session,
    context,
    action,
    async close() {
      await new Promise((resolve) => {
        server.close(resolve);
        server.closeAllConnections();
      });
      store.close();
    },
  };
}
