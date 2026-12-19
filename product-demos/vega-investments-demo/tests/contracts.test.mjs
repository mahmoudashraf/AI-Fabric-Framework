import test from "node:test";
import assert from "node:assert/strict";
import {
  brainDraft,
  actions,
  assistantPrompts,
  assistantGoalInstructions,
} from "../brain/configuration.mjs";
import { fields } from "../shared/application.mjs";
import {
  runtimeConfiguration,
  runtimeHeaders,
  workspaceFromResult,
} from "../server/runtime.mjs";
import { createStore } from "../server/store.mjs";

test("only the opt-in application specialist can save a draft", () => {
  const options = { deploymentId: "dep-vega", upstreamUrl: "https://example.test" };
  assert.equal(brainDraft(options).behaviorConfig?.workflowAssistance, undefined);
  const { profiles } = brainDraft({ ...options, useConversationTeam: true }).behaviorConfig.workflowAssistance;
  const [manager, application, questions] = profiles;
  assert.deepEqual(manager.delegatedProfiles, [application.id, questions.id]);
  assert.deepEqual([...manager.readActions, ...manager.writeActions, ...questions.writeActions], []);
  assert.deepEqual(application.writeActions, ["vega_update_application"]);
  assert.deepEqual(application.readActions, questions.readActions);
  assert.deepEqual(new Set([...application.readActions, ...application.writeActions]), new Set(actions.map(a => a.name)));
});

test("Brain package uses supported READs and one scoped partial-draft WRITE", () => {
  const existing = {
    providerConfig: {
      generationModel: "existing-qualified-model",
      unrelatedSetting: { keep: true },
    },
    behaviorConfig: { type: "CONVERSATIONAL" },
  };
  const draft = brainDraft({
    existing,
    deploymentId: "dep-vega",
    upstreamUrl: "https://vega-staging.example.test",
  });
  assert.equal(draft.actionsConfig.actions.length, 5);
  assert.deepEqual(
    actions.filter((a) => a.accessMode === "WRITE_ONLY").map((a) => a.name),
    ["vega_update_application"],
  );
  assert.equal(
    draft.providerConfig.generationModel,
    "existing-qualified-model",
  );
  assert.deepEqual(draft.providerConfig.unrelatedSetting, { keep: true });
  assert.equal(draft.providerConfig.conversationalAutonomy.enabled, true);
  assert.equal(
    draft.providerConfig.conversationalAutonomy.maxCorrectionsPerSegment,
    6,
  );
  assert.equal(
    draft.providerConfig.conversationalAutonomy.maxConsecutiveNoProgress,
    8,
  );
  assert.equal(draft.securityConfig.publicRuntimeBootstrapEnabled, false);
  assert.equal(
    draft.securityConfig.privateRuntimeAcceptedAudiences,
    "dep-vega",
  );
  assert.ok(
    actions.every((a) => !a.anonymousAllowed && a.requiredScopes.length === 1),
  );
  assert.ok(
    Object.values(draft.routingConfig.actions).every(
      (r) =>
        r.authz.enabled &&
        r.request.body.trace.authContext === "{{trace.authContext}}",
    ),
  );
  assert.ok(JSON.stringify(draft).includes("${VEGA_DEMO_INTERNAL_KEY}"));
});

test("generic goal guidance keeps requirements in capability schemas and preserves unrelated configuration", () => {
  const draft = brainDraft({
    existing: {
      promptConfig: { unrelatedPrompt: "Keep existing configuration" },
      providerConfig: { unrelatedSetting: { keep: true } },
    },
    deploymentId: "dep-test",
    upstreamUrl: "https://vega.example.test",
  });
  assert.deepEqual(draft.promptConfig, {
    unrelatedPrompt: "Keep existing configuration",
    ...assistantPrompts,
    systemPrompt: assistantGoalInstructions + "\n\n" + assistantPrompts.systemPrompt,
  });
  assert.equal(
    draft.providerConfig.conversationalAutonomy.instructions,
    "",
  );
  assert.deepEqual(draft.providerConfig.unrelatedSetting, { keep: true });
  assert.deepEqual(
    actions
      .find((a) => a.name === "vega_update_application")
      .params.map((p) => p.name),
    fields.map((f) => f.name),
  );
  const guidance = JSON.stringify([
    assistantPrompts,
    assistantGoalInstructions,
  ]);
  for (const action of actions)
    assert.equal(guidance.includes(action.name), false);
  for (const name of [
    "Northfield",
    "275000",
    "commitmentAmount",
    "distributionPreference",
    "taxId",
    "signatoryEmail",
  ])
    assert.equal(guidance.includes(name), false);
});

test("unsafe upstream and runtime origins cannot inject credentials or request paths", () => {
  for (const upstreamUrl of [
    "http://insecure.test",
    "https://u:p@safe.test",
    "https://safe.test/admin",
    "https://safe.test?x=1",
  ])
    assert.throws(() => brainDraft({ deploymentId: "dep-test", upstreamUrl }));
  assert.throws(() =>
    runtimeConfiguration({
      NODE_ENV: "production",
      LOOMAI_RUNTIME_URL: "http://insecure.test",
    }),
  );
  assert.throws(() =>
    runtimeConfiguration({ LOOMAI_RUNTIME_URL: "https://user:pass@safe.test" }),
  );
});

test("UI contract ignores answer text, unknown schemas, failed tools and executable payloads", () => {
  const workspace = {
    schemaVersion: "vega.workspace.v1",
    layout: "comparison",
  };
  assert.equal(
    workspaceFromResult({ answer: JSON.stringify({ workspace }) }),
    null,
  );
  assert.equal(
    workspaceFromResult({
      actions: [{ actionResult: { success: false, data: { workspace } } }],
    }),
    null,
  );
  assert.equal(
    workspaceFromResult({
      actions: [
        {
          actionResult: {
            success: true,
            data: { workspace: { ...workspace, layout: "javascript:bad()" } },
          },
        },
      ],
    }),
    null,
  );
  assert.equal(
    workspaceFromResult({
      actions: [
        {
          actionResult: {
            success: true,
            data: { workspace: { ...workspace, schemaVersion: "unknown" } },
          },
        },
      ],
    }),
    null,
  );
  assert.deepEqual(
    workspaceFromResult({
      actions: [
        {
          actionResult: {
            success: true,
            data: {
              workspace: { ...workspace, html: "<script/>", focus: "unknown" },
            },
          },
        },
      ],
    }),
    { ...workspace, focus: "overview" },
  );
});

test("signed assertion binds the actual session with no credentials in context", () => {
  const config = {
    key: "secret-runtime",
    signingKey: "secret-signing",
    deploymentId: "dep-vega",
    tenantId: "ten-vega",
    customerId: "cus-vega",
    issuer: "vega-demo-backend",
    audience: "dep-vega",
  };
  const h = runtimeHeaders(config, { id: "session-one" });
  const jwt = h["X-AIFABRIC-RUNTIME-AUTHORIZATION"].slice(7).split(".");
  const claims = JSON.parse(Buffer.from(jwt[1], "base64url"));
  assert.equal(claims.sub, "vega:session-one");
  assert.equal(claims.sessionId, "session-one");
  assert.equal(claims.customerId, "cus-vega");
  assert.ok(Date.parse(claims.exp) > Date.now());
  assert.equal(JSON.stringify(claims).includes("secret-"), false);
});

test("operation exceptions roll back both state and idempotency receipt", () => {
  const store = createStore();
  try {
    const s = store.createSession();
    assert.throws(() =>
      store.once(s.id, "atomic-test", { one: 1 }, () => {
        store.saveApplication(
          s.id,
          { ...s.application, email: "lost@example.test" },
          "Should roll back",
        );
        throw new Error("failure");
      }),
    );
    assert.equal(store.session(s.id).application.email, "");
    assert.equal(
      store.once(s.id, "atomic-test", { one: 1 }, () => ({ worked: true }))
        .worked,
      true,
    );
  } finally {
    store.close();
  }
});
