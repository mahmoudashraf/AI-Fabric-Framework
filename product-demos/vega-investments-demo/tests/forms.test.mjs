import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fixture, completeValues, testEnv } from "./helpers.mjs";
import { fields, validatePatch } from "../shared/application.mjs";
import { extractDocument } from "../server/extract-document.mjs";

test("application starts genuinely empty; uploaded text is available only to its owner and does not prefill fields", async () => {
  const f = await fixture();
  try {
    const a = await f.session(),
      b = await f.session();
    assert.equal(a.readiness.fields.completed, 0);
    const body = readFileSync(
      new URL(
        "../public/examples/northfield-company-record.txt",
        import.meta.url,
      ),
    );
    const received = await f.request("/api/uploads/registry", {
      method: "POST",
      headers: {
        ...a.headers,
        "Content-Type": "text/plain",
        "X-File-Name": "company.txt",
      },
      body,
      raw: true,
    });
    assert.equal(received.status, 201);
    assert.equal(received.data.readiness.fields.completed, 0);
    const owned = await f.action(a, "vega_read_documents");
    assert.equal(owned.data.data.documents.length, 1);
    assert.ok(
      owned.data.data.documents[0].text.includes(
        "Northfield Family Office Ltd",
      ),
    );
    assert.equal(owned.data.data.documentVerification, "UNVERIFIED");
    assert.deepEqual(
      (await f.action(b, "vega_read_documents")).data.data.documents,
      [],
    );
    const injectedOwner = await f.action(b, "vega_read_documents", {
      applicationId: a.application.id,
    });
    assert.notEqual(a.application.id, b.application.id);
    assert.equal(injectedOwner.status, 403);
  } finally {
    await f.close();
  }
});

test("AI partial writes and manual section writes use the same persisted fields and real replay receipts", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    const first = await f.action(
      s,
      "vega_update_application",
      { entity: "Northfield Family Office Ltd", registration: "DEMO-4821" },
      { key: "ai-fields-1" },
    );
    const replay = await f.action(
      s,
      "vega_update_application",
      { entity: "Northfield Family Office Ltd", registration: "DEMO-4821" },
      { key: "ai-fields-1" },
    );
    assert.equal(first.status, 200);
    assert.equal(first.data.data.receiptId, replay.data.data.receiptId);
    assert.equal(replay.data.data.application.revision, 2);
    assert.equal(first.data.data.application.fieldOrigins.entity.actor, "AI");
    const manual = await f.request("/api/application/sections/company", {
      method: "PATCH",
      headers: s.headers,
      body: { entity: "Name reviewed by user" },
    });
    assert.equal(manual.data.application.entity, "Name reviewed by user");
    assert.equal(manual.data.application.registration, "DEMO-4821");
    assert.equal(manual.data.application.fieldOrigins.entity.actor, "YOU");
    const after = await f.action(s, "vega_read_application");
    assert.equal(after.data.data.application.entity, "Name reviewed by user");
    assert.equal(after.data.data.fieldSchema.length, fields.length);
    assert.equal(
      (await f.request("/api/workspace", { headers: s.headers })).data
        .application.entity,
      "Name reviewed by user",
    );
  } finally {
    await f.close();
  }
});

test("draft tool ignores optional nulls but never clears saved values implicitly", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    const update = params => f.action(s, "vega_update_application", params, { key: crypto.randomUUID() });
    assert.equal((await update({ registration: "DEMO-123" })).status, 200);
    const saved = await update({ entity: "Pilot Ltd", registration: null });
    assert.equal(saved.status, 200);
    assert.deepEqual(saved.data.data.savedFields, ["entity"]);
    assert.equal(saved.data.data.application.registration, "DEMO-123");
    assert.equal((await update({ registration: "" })).data.data.application.registration, "");
  } finally {
    await f.close();
  }
});

test("draft tool rejects privilege fields, foreign ownership, missing write scope and unexecutable values atomically", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    for (const params of [
      { declarationsConfirmed: "true" },
      { entity: "valid", declarationsConfirmed: null },
      { entity: null },
      { status: "APPROVED" },
      { customerId: "foreign" },
      { entity: "valid", signatoryEmail: "invalid" },
      { ownershipPercent: "101" },
      { incorporationDate: "2026-99-99" },
      { currency: "invented" },
      { commitmentAmount: "250,000 GBP" },
      {},
    ]) {
      assert.equal(
        (
          await f.action(s, "vega_update_application", params, {
            key: crypto.randomUUID(),
          })
        ).status,
        400,
      );
      assert.equal(f.store.session(s.id).application.revision, 1);
    }
    for (const context of [
      { customerId: "foreign" },
      { tenantId: "foreign" },
      { deploymentId: "foreign" },
      { grantedScopes: ["vega:read"] },
    ])
      assert.equal(
        (
          await f.action(
            s,
            "vega_update_application",
            { entity: "No" },
            { context, key: crypto.randomUUID() },
          )
        ).status,
        403,
      );
    assert.equal(
      (
        await f.request("/api/application/sections/company", {
          method: "PATCH",
          headers: s.headers,
          body: { email: "x@example.test" },
        })
      ).status,
      400,
    );
    assert.equal(
      (
        await f.request("/api/application/sections/company", {
          method: "PATCH",
          cookie: s.cookie,
          body: { entity: "No" },
        })
      ).status,
      403,
    );
    assert.equal(
      (await f.action(s, "vega_update_application", completeValues)).status,
      200,
    );
    assert.equal(
      f.store.session(s.id).application.declarationsConfirmed,
      false,
    );
  } finally {
    await f.close();
  }
});

test("knowing another user's real application ID grants neither read nor write access", async () => {
  const f = await fixture();
  try {
    const attacker = await f.session(),
      victim = await f.session();
    const before = structuredClone(f.store.session(victim.id).application);
    for (const action of [
      "vega_read_application",
      "vega_update_application",
    ]) {
      const result = await f.action(
        attacker,
        action,
        {
          applicationId: victim.application.id,
          entity: "Malicious replacement",
        },
        { key: crypto.randomUUID() },
      );
      assert.equal(result.status, 403);
    }
    const forged = await f.action(
      attacker,
      "vega_update_application",
      { entity: "Malicious replacement" },
      { key: crypto.randomUUID(), context: { sessionId: victim.id } },
    );
    assert.equal(forged.status, 403);
    assert.deepEqual(f.store.session(victim.id).application, before);
    assert.equal(f.store.session(attacker.id).application.entity, "");
  } finally {
    await f.close();
  }
});

test("document preparation is bounded, rejects unreadable files and never silently truncates", async () => {
  const pdf = await extractDocument(
    readFileSync(
      new URL(
        "../public/examples/northfield-company-record.pdf",
        import.meta.url,
      ),
    ),
    "application/pdf",
  );
  assert.equal(pdf.pages, 1);
  assert.ok(pdf.text.includes("Northfield Family Office Ltd"));
  await assert.rejects(
    extractDocument(Buffer.from([255, 254, 250]), "text/plain"),
    /UTF-8/,
  );
  await assert.rejects(
    extractDocument(Buffer.from(" "), "text/plain"),
    /No readable text/,
  );
  await assert.rejects(
    extractDocument(Buffer.from("A".repeat(30001)), "text/plain"),
    /30,000/,
  );
  await assert.rejects(
    extractDocument(Buffer.from("%PDF-invalid"), "application/pdf"),
    /PDF/,
  );
  assert.equal(
    (await extractDocument(Buffer.from("Fictional company text"), "text/plain"))
      .text,
    "Fictional company text",
  );
});

test("field-level validation preserves optional unknown input by rejecting it rather than dropping it", () => {
  assert.throws(
    () => validatePatch({ entity: "Ok", unsupported: "hidden" }),
    /cannot be changed/,
  );
  assert.deepEqual(validatePatch({ entity: " Company ", vatNumber: "" }), {
    entity: "Company",
    vatNumber: "",
  });
});

test("the new journey never resumes an older synthetic demo cookie", async () => {
  const f = await fixture();
  try {
    const old = f.store.createSession();
    const result = await f.request("/api/session", {
      method: "POST",
      cookie: `vega_session=${old.id}`,
      body: {},
    });
    assert.equal(result.status, 200);
    assert.ok(result.headers.get("set-cookie").startsWith("vega_session_v2="));
    assert.notEqual(
      result.headers.get("set-cookie").split(";")[0],
      `vega_session_v2=${old.id}`,
    );
    assert.equal(result.data.readiness.fields.completed, 0);
    assert.ok(
      f.store.session(old.id),
      "Older synthetic data is not deleted or copied into the new journey",
    );
  } finally {
    await f.close();
  }
});

test("a new Brain binding cannot resume the old runtime conversation cookie", async () => {
  const f = await fixture({ env: { ...testEnv, VEGA_SESSION_COOKIE_NAME: "vega_session_production_v1" } });
  try {
    const old = f.store.createSession();
    f.store.saveConversation(old.id, "old-runtime-conversation", [{ answer: "Historical conversation" }]);
    const denied = await f.request("/api/workspace", { cookie: `vega_session_v2=${old.id}` });
    assert.equal(denied.status, 401);
    const admitted = await f.request("/api/session", { method: "POST", body: {}, cookie: `vega_session_v2=${old.id}` });
    assert.equal(admitted.status, 200);
    assert.ok(admitted.headers.get("set-cookie").startsWith("vega_session_production_v1="));
    assert.equal(admitted.data.readiness.fields.completed, 0);
    assert.deepEqual(admitted.data.messages, []);
    assert.equal(f.store.session(old.id).conversation, "old-runtime-conversation");
    const fresh = await f.session();
    assert.equal((await f.request("/api/workspace", { cookie: fresh.cookie })).status, 200);
  } finally { await f.close(); }
});

test("session cookie configuration cannot inject response headers", async () => {
  await assert.rejects(() => fixture({ env: { ...testEnv, VEGA_SESSION_COOKIE_NAME: "bad; Path=/" } }), /valid server-owned/);
});

test("safe execution presentation comes from actual runtime metadata, not a configured-mode claim", async () => {
  const f = await fixture({
    transport: async (_url, options) =>
      Response.json({
        success: true,
        type: "CLARIFICATION_REQUIRED",
        answer: "What commitment amount would you like?",
        providerRequestId: "rag-test-proof",
        conversationId: JSON.parse(options.body).conversationId,
        metadata: {
          conversationalAutonomy: { enabled: true },
          workflow: { state: "WAITING_FOR_USER", totalStepCount: 3 },
          privateToken: "must-not-return",
        },
      }),
  });
  try {
    const s = await f.session();
    const result = await f.request("/api/assistant/messages", {
      method: "POST",
      headers: s.headers,
      body: { query: "Complete my application" },
    });
    assert.deepEqual(result.data.message.execution, {
      mode: "AUTONOMOUS",
      state: "WAITING_FOR_USER",
      steps: 3,
    });
    assert.equal(result.data.message.providerRequestId, "rag-test-proof");
    assert.equal(
      JSON.stringify(result.data).includes("must-not-return"),
      false,
    );
  } finally {
    await f.close();
  }
});
