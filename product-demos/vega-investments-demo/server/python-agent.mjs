import { createPrivateKey, createPublicKey, randomUUID, timingSafeEqual } from "node:crypto";
import { SignJWT, jwtVerify } from "jose";

const tools = ["vega_read_application", "vega_read_documents", "vega_read_guidance",
  "vega_update_application", "vega_validate_application"];
const denied = () => Object.assign(new Error("Access denied."), { status: 403 });
const unavailable = () => Object.assign(new Error("The Python AI experience is not connected yet. The existing Brain and forms are still available."), { status: 503 });

export function pythonAgent(env, runtime, transport = fetch) {
  const configured = Boolean(env.VEGA_PYTHON_URL && env.VEGA_PYTHON_SIGNING_KEY_BASE64 &&
    env.VEGA_PYTHON_SERVICE_KEY && runtime.configured);
  let privateKey, publicKey, origin;
  if (configured) {
    const url = new URL(env.VEGA_PYTHON_URL);
    const local = env.VEGA_PYTHON_ALLOW_LOCAL_HTTP === "true" &&
      ["localhost", "127.0.0.1"].includes(url.hostname);
    if ((!local && url.protocol !== "https:") || url.username || url.password ||
      url.search || url.hash || url.pathname !== "/" || env.VEGA_PYTHON_SERVICE_KEY.length < 32)
      throw new Error("Use a fixed HTTPS Python service origin and a strong service key.");
    origin = url.origin;
    privateKey = createPrivateKey(Buffer.from(env.VEGA_PYTHON_SIGNING_KEY_BASE64, "base64"));
    if (privateKey.asymmetricKeyType !== "ed25519") throw new Error("An Ed25519 Python grant key is required.");
    publicKey = createPublicKey(privateKey);
  }
  const grant = (session, thread) => {
    if (!configured) throw unavailable();
    return new SignJWT({ sid: session.id, applicationId: session.application.id,
      threadId: thread.id, engine: "python", tools, scopes: ["vega:read", "vega:draft:write"],
      customerId: runtime.customerId, tenantId: runtime.tenantId, deploymentId: runtime.deploymentId })
      .setProtectedHeader({ alg: "EdDSA", typ: "JWT" }).setIssuer("vega-demo-backend")
      .setAudience(["vega-python-agent", "vega-business-callback"]).setSubject(`vega:${session.id}`)
      .setJti(randomUUID()).setIssuedAt().setExpirationTime("3m").sign(privateKey);
  };
  const call = async (path, session, thread, body, signal) => {
    const token = await grant(session, thread);
    const response = await transport(origin + path, { method: "POST", redirect: "error", signal,
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}`,
        "X-VEGA-PYTHON-KEY": env.VEGA_PYTHON_SERVICE_KEY }, body: JSON.stringify(body) });
    const result = await response.json();
    if (!response.ok) throw Object.assign(new Error(result.detail || "Python AI request failed. Check saved state before retrying."), {status: response.status});
    return result;
  };
  return {
    configured,
    run: (session, thread, query, runId, signal) => call("/v1/runs", session, thread,
      { query, run_id: runId }, signal),
    cancel: (session, thread, runId) => call("/v1/cancel", session, thread, {run_id:runId}, AbortSignal.timeout(10000)),
    async authorize(req, store, write = false) {
      if (!configured) throw denied();
      const key = req.get("X-VEGA-PYTHON-KEY"), expected = env.VEGA_PYTHON_SERVICE_KEY;
      if (!key || Buffer.byteLength(key) !== Buffer.byteLength(expected) ||
        !timingSafeEqual(Buffer.from(key), Buffer.from(expected))) throw denied();
      const authorization = req.get("Authorization");
      if (!authorization?.startsWith("Bearer ")) throw denied();
      let p;
      try { p = (await jwtVerify(authorization.slice(7), publicKey, {
        algorithms: ["EdDSA"], issuer: "vega-demo-backend", audience: "vega-business-callback",
        requiredClaims: ["exp", "iat", "sub", "jti"], maxTokenAge: "3m" })).payload;
      } catch { throw denied(); }
      const session = store.session(p.sid), thread = session && store.pythonThread(session.id);
      if (!session || p.sub !== `vega:${session.id}` || p.applicationId !== session.application.id ||
        p.threadId !== thread?.id || p.engine !== "python" || p.customerId !== runtime.customerId ||
        p.tenantId !== runtime.tenantId || p.deploymentId !== runtime.deploymentId ||
        !Array.isArray(p.tools) || p.tools.length !== tools.length || !tools.every(t => p.tools.includes(t)) ||
        !p.scopes?.includes(write ? "vega:draft:write" : "vega:read") || p.exp - p.iat > 180 ||
        (req.body?.actionId && !p.tools.includes(req.body.actionId))) throw denied();
      return session;
    },
  };
}
