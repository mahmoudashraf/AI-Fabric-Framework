import { readFileSync, writeFileSync, existsSync, mkdirSync } from "node:fs";
import { resolve } from "node:path";
import { brainDraft, actions } from "../brain/configuration.mjs";

const args = new Set(process.argv.slice(2));
const useConversationTeam = args.has("--conversation-team");
const name = useConversationTeam ? "Vega Investments - staging team" : "Vega Investments";
if (args.has("--plan")) {
  console.log(
    JSON.stringify(
      {
        name,
        environment: "staging",
        behavior: "CONVERSATIONAL",
        conversationTeam: useConversationTeam,
        aiExecution:
          "Configured Smart Brain canonical conversation messages with conversational autonomy",
        capabilities: actions.map(({ name, accessMode, requiredScopes }) => ({
          name,
          accessMode,
          requiredScopes,
        })),
        knowledge:
          "Three approved synthetic guides returned by the authorised READ action; no claim of RAG indexing",
        writes: "Draft preparation and contact updates only",
        status: "NOT_CONFIGURED_OR_LIVE_VERIFIED",
        forbidden: [
          "Declaration confirmation by AI",
          "Compliance approval",
          "Investment submission",
          "Money movement",
        ],
        requiredEnvironment: [
          "VEGA_STAGING_PLATFORM_URL",
          ...(useConversationTeam
            ? ["VEGA_PLATFORM_SESSION_FILE", "VEGA_TARGET_PROFILE_ID=dtp-onehome-staging"]
            : ["PLATFORM_API_KEY or VEGA_PLATFORM_SESSION_FILE"]),
          "VEGA_CUSTOMER_ID",
          "VEGA_TEMPLATE_ID",
          "VEGA_UPSTREAM_URL",
          "VEGA_SERVICE_SECRET_REF",
        ],
        stages: [
          "Create a dedicated draft",
          "Bind an owned deployment integration secret and model credentials",
          "Validate",
          "Publish",
          "Apply compatible staging runtime",
          "Read effective auth/model/limits",
          "Run real-model acceptance",
        ],
      },
      null,
      2,
    ),
  );
  process.exit(0);
}
if (!args.has("--configure"))
  throw new Error(
    "Choose --plan or --configure. Publishing and applying are separate explicit flags.",
  );
for (const key of [
  "VEGA_STAGING_PLATFORM_URL",
  "VEGA_CUSTOMER_ID",
  "VEGA_TEMPLATE_ID",
  "VEGA_UPSTREAM_URL",
  "VEGA_SERVICE_SECRET_REF",
])
  if (!process.env[key]) throw new Error(`Missing ${key}`);
if (!process.env.PLATFORM_API_KEY && !process.env.VEGA_PLATFORM_SESSION_FILE)
  throw new Error(
    "Supply either PLATFORM_API_KEY or a private VEGA_PLATFORM_SESSION_FILE for normal staff-session authorization.",
  );
const base = new URL(process.env.VEGA_STAGING_PLATFORM_URL);
if (
  base.protocol !== "https:" ||
  base.username ||
  base.password ||
  base.search ||
  base.hash ||
  base.pathname !== "/"
)
  throw new Error("Use an HTTPS staging Platform origin.");
if (
  ["api.loomai.pro", "console.loomai.pro", "loomai.pro"].includes(
    base.hostname,
  ) ||
  base.hostname.includes("46.225.162.106")
)
  throw new Error("This script must not target production.");
const staffSession = process.env.VEGA_PLATFORM_SESSION_FILE
  ? JSON.parse(readFileSync(process.env.VEGA_PLATFORM_SESSION_FILE, "utf8"))
  : null;
if (
  staffSession &&
  (staffSession.base !== base.origin ||
    !staffSession.cookie ||
    !staffSession.origin)
)
  throw new Error(
    "The normal staff session must belong to this exact staging Platform origin.",
  );
const root = resolve("data/staging");
mkdirSync(root, { recursive: true, mode: 0o700 });
if (useConversationTeam && (base.origin !== "https://staging-api.loomai.pro" ||
    process.env.VEGA_TARGET_PROFILE_ID !== "dtp-onehome-staging" || !staffSession || process.env.PLATFORM_API_KEY)) {
  throw new Error("The team pilot requires the one.com staging session and destination.");
}
if (useConversationTeam) {
  const upstream = new URL(process.env.VEGA_UPSTREAM_URL);
  if (upstream.protocol !== "https:" || upstream.username || upstream.password ||
      upstream.origin === base.origin || !upstream.hostname.endsWith(".staging-apps.loomai.pro")) {
    throw new Error("Use an isolated Vega receiver under staging-apps.loomai.pro.");
  }
}
const stateFile = resolve(root, useConversationTeam ? "team-deployment.private.json" : "deployment.private.json");
let state = existsSync(stateFile)
  ? JSON.parse(readFileSync(stateFile, "utf8"))
  : {};
if (state.base && state.base !== base.origin)
  throw new Error("The saved deployment belongs to a different Platform.");
const save = (patch) => {
  state = {
    ...state,
    ...patch,
    base: base.origin,
    observedAt: new Date().toISOString(),
  };
  writeFileSync(stateFile, JSON.stringify(state, null, 2), { mode: 0o600 });
};
async function api(path, method = "GET", body, extraHeaders = {}) {
  const response = await fetch(base.origin + path, {
    method,
    redirect: "error",
    signal: AbortSignal.timeout(30000),
    headers: {
      ...(staffSession
        ? { Cookie: staffSession.cookie, Origin: staffSession.origin }
        : { "X-PLATFORM-API-KEY": process.env.PLATFORM_API_KEY }),
      "Content-Type": "application/json",
      ...extraHeaders,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok)
    throw new Error(
      `Staging ${method} ${path} returned HTTP ${response.status}. No success is inferred.`,
    );
  return response.status === 204 ? null : response.json();
}
const all = await api("/api/deployments");
if (!Array.isArray(all))
  throw new Error("Expected the normal deployment inventory.");
const matches = all.filter(
  (d) =>
    d.name === name && d.binding?.customerId === process.env.VEGA_CUSTOMER_ID,
);
if (matches.length > 1)
  throw new Error(
    "Multiple matching deployments require explicit operator reconciliation.",
  );
let deployment = matches[0];
if (useConversationTeam && deployment && !state.deploymentId) {
  throw new Error("A team pilot already exists. Review its owner and use Console to resume it.");
}
if (state.deploymentId && deployment?.id !== state.deploymentId)
  throw new Error("The saved deployment and live inventory disagree.");
if (
  deployment &&
  !["staging", "STAGING"].includes(
    deployment.environment || deployment.environmentName,
  )
)
  throw new Error("The matching deployment is not staging.");
if (!deployment) {
  save({
    creationRequested: true,
    name,
    customerId: process.env.VEGA_CUSTOMER_ID,
  });
  deployment = await api("/api/deployments", "POST", {
    name,
    environment: "staging",
    templateId: process.env.VEGA_TEMPLATE_ID,
    curatedModuleId: "default",
    vectorProvisioningMode: "LOCAL_MANAGED",
    customerId: process.env.VEGA_CUSTOMER_ID,
    behaviorType: "CONVERSATIONAL",
  });
  save({ deploymentId: deployment.id });
}
const id = deployment.id;
if (!/^dep-[a-zA-Z0-9-]+$/.test(id))
  throw new Error("Expected a normal deployment ID.");
if (deployment.binding?.customerId !== process.env.VEGA_CUSTOMER_ID)
  throw new Error(
    "The deployment response does not confirm the requested customer ownership.",
  );
save({ deploymentId: id });
if (!state.versionId) {
  const draft = await api(`/api/deployments/${id}/draft`);
  if (!draft.id || draft.deploymentId !== id)
    throw new Error("The draft does not belong to the expected Brain.");
  const config = brainDraft({
    useConversationTeam,
    existing: draft,
    upstreamUrl: process.env.VEGA_UPSTREAM_URL,
    deploymentId: id,
    serviceSecretRef: process.env.VEGA_SERVICE_SECRET_REF,
  });
  await api(`/api/deployment-drafts/${draft.id}`, "PUT", config);
  const validation = await api(
    `/api/deployment-drafts/${draft.id}/validate`,
    "POST",
    {},
  );
  save({ draftId: draft.id, validation });
  if (validation.publishReady !== true)
    throw new Error(
      "Draft created, but live validation is not publish-ready. Inspect the private validation receipt.",
    );
  console.log(
    JSON.stringify({
      deploymentId: id,
      draftId: draft.id,
      validation: "PASS",
      published: false,
      next: "Bind deployment secrets, then explicitly publish/apply and run live acceptance.",
    }),
  );
  if (args.has("--publish")) {
    if (!state.versionId) {
      const version = await api(
        `/api/deployment-drafts/${draft.id}/publish`,
        "POST",
        {},
      );
      save({ versionId: version.id });
    }
    console.log(
      JSON.stringify({
        deploymentId: id,
        versionId: state.versionId,
        published: true,
        applied: false,
      }),
    );
  }
} else if (!args.has("--apply")) {
  throw new Error(
    "This Brain already has a published version. Use the normal Console to edit it, or resume --publish --apply without rewriting its draft.",
  );
}
if (args.has("--apply")) {
  if (!args.has("--publish") || !state.versionId)
    throw new Error("--apply requires --publish.");
  const target = process.env.VEGA_TARGET_PROFILE_ID;
  if (!target || !target.toLowerCase().includes("staging"))
    throw new Error("An explicit staging target profile is required.");
  if (!process.env.VEGA_SOURCE_ARTIFACT_ID)
    throw new Error("An explicit compatible runtime artifact is required.");
  const compatible = await api(
    `/api/deployments/${id}/versions/${state.versionId}/compatible-source-artifacts`,
  );
  const artifact = compatible.find(
    (a) => a.id === process.env.VEGA_SOURCE_ARTIFACT_ID,
  );
  if (useConversationTeam && !artifact?.capabilityManifest?.capabilities?.includes("conversation-delegation-v1"))
    throw new Error("The selected runtime does not support the published conversation team.");
  if (
    !artifact?.capabilityManifest?.capabilities?.includes(
      "conversational-autonomy-v1",
    )
  )
    throw new Error(
      "The selected runtime has not advertised conversational autonomy.",
    );
  if (state.releaseId)
    throw new Error(
      "A release was already requested. Observe/reconcile it instead of creating a duplicate.",
    );
  const release = await api(
    `/api/deployments/${id}/apply/${state.versionId}?targetProfileId=${encodeURIComponent(target)}&sourceArtifactId=${encodeURIComponent(artifact.id)}`,
    "POST",
    {},
    { "Idempotency-Key": `vega-staging-${state.versionId}` },
  );
  save({ releaseId: release.id, releaseStatus: release.status });
  console.log(
    JSON.stringify({
      deploymentId: id,
      releaseId: release.id,
      status: release.status,
      verified: false,
    }),
  );
}
