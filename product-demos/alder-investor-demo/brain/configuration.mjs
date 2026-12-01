const param = (name, description, required = false, allowedValues) => ({
  name,
  description,
  type: "STRING",
  required,
  ...(allowedValues ? { allowedValues } : {}),
});
const action = (name, description, params = [], write = false) => ({
  name,
  description,
  category: "alder-investor-workspace",
  accessMode: write ? "WRITE_ONLY" : "READ",
  anonymousAllowed: false,
  requiresConfirmation: false,
  groundingEligible: !write,
  readActionResolutionEligible: !write,
  requiredScopes: [write ? "alder:draft:write" : "alder:read"],
  params,
});

export const actions = [
  action(
    "alder_get_profile",
    "Read the signed-in investor company profile, current application, saved contact details and actual readiness. No investor or account ID is needed; identity comes from the verified backend context.",
  ),
  action(
    "alder_read_guidance",
    "Read the actual approved synthetic onboarding and fund guides. Use for requirements, policy, liquidity and comparison questions. These document excerpts are available through this READ tool without a vector search.",
    [
      param(
        "documentId",
        "Omit to read all approved guides, or choose the exact guide.",
        false,
        ["onboarding-guide", "credit-guide", "infrastructure-guide"],
      ),
    ],
  ),
  action(
    "alder_open_workspace",
    "Compose the user interface by returning a trusted workspace descriptor. Use when the user asks to see, inspect, compare or work on something. This changes presentation only, never financial or application state. The client renders only its registered components.",
    [
      param(
        "layout",
        "Choose the view that serves the user goal: application for onboarding, comparison for fund-guide comparison, documents for source browsing, canvas for connected progress, overview for home.",
        true,
        ["overview", "application", "comparison", "documents", "canvas"],
      ),
      param(
        "focus",
        "Optional element to bring into focus. This is presentation, not an execution permission.",
        false,
        ["registry", "declarations", "contact", "liquidity", "overview"],
      ),
    ],
  ),
  action(
    "alder_compare_funds",
    "Read a neutral comparison of the two approved fictional fund guides and show the interactive comparison workspace. Returns sources and liquidity wording, not investment advice, eligibility or a recommendation.",
  ),
  action(
    "alder_validate_application",
    "Read current saved application readiness and exact remaining requirements. Received documents are not verified documents. This operation cannot approve compliance, sign or submit an investment.",
  ),
  action(
    "alder_prepare_application",
    "When the user asks to prepare the application, save the known company profile into the application draft and open the application workspace. This authorized draft-only write requires no extra confirmation. It cannot confirm declarations, approve a document or submit an investment.",
    [],
    true,
  ),
  action(
    "alder_update_contact",
    "Save a user-requested change to the current application contact name and/or email, preserving other fields. Use exactly the supplied values. No declaration, signature, investment or financial write is available.",
    [
      param(
        "contactName",
        "New contact name explicitly requested by the user. Omit to preserve it.",
      ),
      param(
        "email",
        "New contact email explicitly requested by the user. Omit to preserve it.",
      ),
    ],
    true,
  ),
];

export function brainDraft({ existing = {}, upstreamUrl, deploymentId, serviceSecretRef = "ALDER_DEMO_INTERNAL_KEY" }) {
  if (!/^[A-Z][A-Z0-9_]{0,254}$/.test(serviceSecretRef))
    throw new Error("Use an owned deployment-secret reference, not a raw credential.");
  const upstream = new URL(upstreamUrl);
  if (
    upstream.protocol !== "https:" ||
    upstream.username ||
    upstream.password ||
    upstream.search ||
    upstream.hash ||
    upstream.pathname !== "/"
  )
    throw new Error("Provide an HTTPS demo-backend origin.");
  const internalAuth = {
    type: "API_KEY",
    header: "X-ALDER-INTERNAL-KEY",
    value: "${" + serviceSecretRef + "}",
  };
  return {
    actionsConfig: { actions },
    entityConfig: existing.entityConfig || {
      "ai-config": { "vector-dimensions": 1536 },
      "ai-entities": {},
    },
    routingConfig: {
      connector: {
        "inbound-auth": {
          "allow-unauthenticated": false,
          "api-key": {
            enabled: true,
            header: "X-AIFABRIC-API-KEY",
            value: "${CONNECTOR_API_KEY}",
          },
        },
        upstream: { "base-url": upstream.origin, auth: internalAuth },
        http: {
          "connect-timeout-ms": 3000,
          "timeout-ms": 15000,
          retry: { enabled: false },
        },
        idempotency: { enabled: true, "ttl-seconds": 86400 },
      },
      authz: {
        enabled: true,
        path: "/api/internal/authz/check",
        upstream: { "base-url": upstream.origin, auth: internalAuth },
      },
      actions: Object.fromEntries(
        actions.map((a) => [
          a.name,
          {
            method: "POST",
            path: "/api/internal/actions/execute",
            "idempotency-header": "Idempotency-Key",
            request: {
              body: {
                actionId: "{{actionId}}",
                params: "{{params}}",
                idempotencyKey: "{{idempotencyKey}}",
                trace: {
                  requestId: "{{trace.requestId}}",
                  conversationId: "{{trace.conversationId}}",
                  authContext: "{{trace.authContext}}",
                },
              },
            },
            response: { "success-http-status": [200], result: "{{body.data}}" },
            authz: {
              enabled: true,
              "resource-id": "alder:workspace",
              "operation-type":
                a.accessMode === "WRITE_ONLY" ? "UPDATE_DRAFT" : "READ",
            },
          },
        ]),
      ),
    },
    providerConfig: {
      ...existing.providerConfig,
      vectorStrategy: "memory",
      vectorProvisioningMode: "LOCAL_MANAGED",
      runtimeProfile: "runtime-managed",
      connectorProfile: "connector-hosted",
      curatedModuleId: "default",
      canonicalConversationsEnabled: true,
      conversationalAutonomy: {
        enabled: true,
        defaultEnabled: true,
        maxElapsedSeconds: 120,
        segmentSeconds: 30,
        maxActionsPerSegment: 8,
        maxWritesPerSegment: 2,
        maxModelCallsPerSegment: 12,
        maxCorrectionsPerSegment: 3,
        maxConsecutiveNoProgress: 4,
        maxConsecutivePlannerFailures: 3,
        instructions:
          "Own the current investor goal. Read the application or guides when needed, make only requested draft writes, observe actual receipts, validate saved state and choose the appropriate workspace. Stop when complete, when genuine investor input is needed, or when a real failure prevents progress. Do not ask for internal routing values. A document upload, declaration confirmation and review submission are explicit UI-only user actions, not tools you can execute.",
      },
    },
    securityConfig: {
      ...existing.securityConfig,
      authzMode: "REMOTE_HTTP",
      adminApiKeyEnabled: true,
      connectorApiKeyEnabled: true,
      publicRuntimeBootstrapEnabled: false,
      privateRuntimeAcceptedIssuers: "alder-demo-backend",
      privateRuntimeAcceptedAudiences: deploymentId,
    },
    promptConfig: {
      ...existing.promptConfig,
      systemPrompt:
        "You are the ALDER investor-workspace assistant in an independent LoomAI demonstration. All company, investor, funds and documents are synthetic. Help the authenticated investor understand and prepare their own application. Use the configured READ tools for current state and approved guidance. Use authorized draft WRITE tools only for the requested goal. Never give personal investment advice or infer suitability, eligibility, compliance approval, signature, submission or money movement. Never access another investor. A document received is unverified. Only the UI user can upload, confirm declarations or request review. An unavailable action is not permission to invent success. Be concise, helpful and specific about remaining user decisions.",
      intentExtractionPrompt:
        "Determine the investor goal from the current request and authorised conversation history. Use configured READ tools for company profile, application readiness and approved document facts. Do not require vector search when a READ tool provides the needed guidance. A follow-up about known results may use authorised history. Never ask the investor for a domain, namespace, internal account ID or API tool name. Requested preparation or contact changes are draft writes, not investment execution.",
      actionSelectionPrompt:
        "Use alder_get_profile for current application context; alder_read_guidance for approved documents; alder_compare_funds for neutral cited comparisons; alder_validate_application for remaining items. Use alder_prepare_application when asked to prepare a draft, and alder_update_contact only for requested contact changes. Use alder_open_workspace to bring the relevant interface into view without a business write. These are all the available capabilities. Declaration confirmation, compliance approval, signatures, review submission and money movement are not AI tools.",
      answerGenerationPrompt:
        "Explain the actual result in plain British English. Lead with the useful answer. Only report a save when a successful write receipt exists. Distinguish draft prepared, document received, document verified, declaration confirmed, review requested and investment submitted. Only the first two are available AI outcomes here, and a document receipt never implies verification. Quote liquidity limits only from the approved fictional guides, with readable guide/section citations. Do not recommend a fund or invent returns. When the UI has been composed, mention the relevant next control briefly rather than repeating its entire contents.",
      clarificationPrompt:
        "Ask only for genuinely missing business input. Read the known company and contact data before asking the user to repeat it. Explain that a current extract or the investor declaration requires the user UI, not clarification of an internal parameter.",
      assistantUiPrompt:
        "Be warm, precise and concise. No implementation terminology in investor-facing answers. The client controls visual rendering; do not output HTML, JavaScript, UI JSON or a pretend tool call in prose.",
    },
    knowledgeSourceConfig: {
      contractVersion: "KNOWLEDGE_SOURCE_CONFIG_V1",
      sources: [],
    },
    marketplaceDatasetConfig: {
      contractVersion: "MARKETPLACE_DATASET_CONFIG_V1",
      datasets: [],
    },
    shellConfig: {
      contractVersion: "SHELL_CONFIG_V1",
      modules: [],
      cards: [],
      starterPrompts: [],
      defaultConversationMode: "executor",
      greeting: {
        title: "Your ALDER workspace",
        message:
          "Prepare, inspect or compare using your synthetic application records.",
      },
    },
    ...(existing.behaviorConfig
      ? { behaviorConfig: existing.behaviorConfig }
      : {}),
  };
}
