import { randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { listeners } from "../../../../product-demos/vega-investments-demo/scripts/pilot-vega.mjs";
import { createApp } from "../../../../product-demos/vega-investments-demo/server/app.mjs";
import { createStore } from "../../../../product-demos/vega-investments-demo/server/store.mjs";

// Real demo routes, real session and SQLite, no existing database or Brain connection.
export async function startVega(internalKey) {
  const store = createStore(":memory:");
  const session = store.createSession();
  const env = {
    NODE_ENV: "test", VEGA_INTERNAL_KEY: internalKey,
    LOOMAI_RUNTIME_URL: "http://127.0.0.1:1",
    LOOMAI_DEPLOYMENT_ID: "synthetic-deployment", LOOMAI_CUSTOMER_ID: "synthetic-customer",
    LOOMAI_TENANT_ID: "synthetic-tenant", LOOMAI_ASSERTION_ISSUER: "synthetic-issuer",
    LOOMAI_ASSERTION_AUDIENCE: "synthetic-audience",
    LOOMAI_TRUSTED_BACKEND_KEY: randomBytes(32).toString("hex"),
    LOOMAI_ASSERTION_SIGNING_KEY: randomBytes(32).toString("hex")
  };
  let writes = 0;
  const { receiver: server } = listeners(createApp({ store, env }), randomUUID(), (request, status) => {
    if (request.url === "/api/internal/actions/execute" && status === 200
      && request.body.actionId === "vega_update_application") writes++;
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  return {
    port: server.address().port,
    async close() {
      const closed = once(server, "close");
      server.close();
      await closed;
      store.close();
    },
    async probe(origin, key) {
      const authContext = {
        subjectId: "vega:" + session.id, subjectType: "END_USER", sessionId: session.id,
        authMode: "PRIVATE_RUNTIME_BACKEND_MEDIATED", callerType: "TRUSTED_BACKEND",
        deploymentId: env.LOOMAI_DEPLOYMENT_ID, customerId: env.LOOMAI_CUSTOMER_ID,
        tenantId: env.LOOMAI_TENANT_ID, issuer: env.LOOMAI_ASSERTION_ISSUER,
        expiresAt: new Date(Date.now() + 60000).toISOString(), grantedScopes: ["vega:read"]
      };
      const trace = { requestId: randomUUID(), conversationId: randomUUID(), authContext };
      const post = async (path, body, authorized = true) => {
        const response = await fetch(origin + path, {
          method: "POST", redirect: "error", signal: AbortSignal.timeout(5000),
          headers: { "content-type": "application/json", "X-AIFABRIC-API-KEY": authorized ? key : randomUUID() },
          body: JSON.stringify(body)
        });
        if (response.status !== (authorized ? 200 : 401)) throw new Error(path + ": HTTP " + response.status);
        return response.json();
      };
      const action = (actionId, params = {}, idempotencyKey) =>
        post("/actions/execute", { actionId, params, idempotencyKey, trace });
      const authz = { resourceId: "vega:workspace", operationType: "READ", authContext };
      const expect = (ok, name) => {
        if (!ok) throw new Error("Local probe failed: " + name);
        console.log("PASS " + name);
      };
      for (const path of ["/actions/execute", "/api/authz/check"]) {
        expect((await post(path, {}, false)).errorCode === "UNAUTHORIZED", "invalid key rejected: " + path);
      }
      expect((await post("/api/authz/check", authz)).granted === true, "authorized Vega workspace");
      expect((await post("/api/authz/check", { ...authz, authContext: { ...authContext, tenantId: "other" } }))
        .granted === false, "foreign tenant denied");
      const read = await action("vega_read_application");
      expect(read.success && read.data?.application?.id === session.application.id, "read session application");
      expect((await action("vega_read_documents")).success, "read documents");
      expect((await action("vega_read_guidance")).data?.syntheticData === true, "read synthetic guidance");
      const patch = { contactName: "Synthetic Pilot" };
      const update = id => action("vega_update_application", patch, id);
      const denied = await update(randomUUID());
      expect(denied.errorCode === "AUTHZ_DENIED" &&
        store.session(session.id).application.contactName === session.application.contactName, "read-only write denied");
      authContext.grantedScopes.push("vega:draft:write");
      const id = randomUUID();
      const saved = await update(id);
      expect(saved.success && saved.data?.receiptId && saved.data.investmentSubmitted === false
        && saved.data.declarationsConfirmedByAI === false, "draft save without submission");
      expect((await update(id)).data?.receiptId === saved.data.receiptId && writes === 1,
        "same-key receipt with one Vega write");
      expect((await action("vega_validate_application")).data?.application?.contactName === patch.contactName,
        "validate persisted synthetic draft");
    }
  };
}
