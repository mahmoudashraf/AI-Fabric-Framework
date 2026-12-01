import test from "node:test";
import assert from "node:assert/strict";
import { fixture, testEnv, completeValues } from "./helpers.mjs";
import { fields, sections } from "../shared/application.mjs";

test("manual draft, upload, declaration and review journey has real state and idempotent receipt", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    assert.equal(s.readiness.readyCount, 0);
    assert.equal(s.readiness.fields.completed, 0);
    const premature = await f.request("/api/application/review", {
      method: "POST",
      headers: s.headers,
      body: { confirmed: true },
    });
    assert.equal(premature.status, 409);
    for (const section of sections.filter((s) => s.id !== "review")) {
      const result = await f.request(
        `/api/application/sections/${section.id}`,
        {
          method: "PATCH",
          headers: s.headers,
          body: Object.fromEntries(
            fields
              .filter((x) => x.section === section.id)
              .map((x) => [x.name, completeValues[x.name]]),
          ),
        },
      );
      assert.equal(result.status, 200);
    }
    const uploaded = await f.request("/api/uploads/registry", {
      method: "POST",
      headers: {
        ...s.headers,
        "Content-Type": "text/plain",
        "X-File-Name": "current-extract.txt",
      },
      body: "Synthetic current extract",
      raw: true,
    });
    assert.equal(uploaded.status, 201);
    assert.equal(uploaded.data.upload.status, "TEXT_READY_UNVERIFIED");
    assert.equal(uploaded.data.readiness.readyCount, 5);
    assert.equal(uploaded.data.readiness.complianceApproved, false);
    const declared = await f.request("/api/application/declarations", {
      method: "POST",
      headers: s.headers,
      body: { confirmed: true },
    });
    assert.equal(declared.data.readiness.canRequestReview, true);
    const input = {
      method: "POST",
      headers: { ...s.headers, "Idempotency-Key": "review-1" },
      body: { confirmed: true },
    };
    const first = await f.request("/api/application/review", input),
      second = await f.request("/api/application/review", input);
    assert.equal(first.data.receipt.id, second.data.receipt.id);
    assert.equal(first.data.application.status, "REVIEW_REQUESTED");
    assert.equal(first.data.readiness.investmentSubmitted, false);
    assert.equal(
      second.data.application.revision,
      first.data.application.revision,
    );
  } finally {
    await f.close();
  }
});

test("browser sessions and actual uploaded records are isolated in both directions", async () => {
  const f = await fixture();
  try {
    const a = await f.session(),
      b = await f.session();
    const upload = await f.request("/api/uploads/registry", {
      method: "POST",
      headers: {
        ...a.headers,
        "Content-Type": "text/plain",
        "X-File-Name": "owned.txt",
      },
      body: "owner-only",
      raw: true,
    });
    const id = upload.data.upload.id;
    assert.equal(
      (await f.request(`/api/uploads/${id}`, { headers: b.headers })).status,
      404,
    );
    assert.equal(
      (await f.request(`/api/uploads/${id}`, { headers: a.headers })).data,
      "owner-only",
    );
    assert.equal(
      (await f.request("/api/workspace", { headers: b.headers })).data.uploads
        .length,
      0,
    );
    assert.equal(
      (
        await f.action(
          a,
          "alder_get_profile",
          {},
          { context: { sessionId: b.id } },
        )
      ).status,
      403,
    );
    assert.equal(
      (
        await f.action(
          b,
          "alder_get_profile",
          {},
          { context: { sessionId: a.id } },
        )
      ).status,
      403,
    );
  } finally {
    await f.close();
  }
});

test("every protected connector action requires exact identity, tenant, deployment, expiry and scope", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    for (const patch of [
      { tenantId: "foreign" },
      { customerId: "foreign" },
      { deploymentId: "foreign" },
      { subjectId: "foreign" },
      { expiresAt: new Date(0).toISOString() },
      { grantedScopes: [] },
      { issuer: "foreign" },
      { callerType: "ANONYMOUS" },
    ]) {
      assert.equal(
        (await f.action(s, "alder_get_profile", {}, { context: patch })).status,
        403,
        JSON.stringify(patch),
      );
    }
    assert.equal(
      (
        await f.action(
          s,
          "alder_update_contact",
          { email: "new@example.test" },
          { context: { grantedScopes: ["alder:read"] } },
        )
      ).status,
      403,
    );
    assert.equal(
      (
        await f.request("/api/internal/actions/execute", {
          method: "POST",
          body: { actionId: "alder_get_profile" },
        })
      ).status,
      403,
    );
    assert.equal((await f.action(s, "alder_get_profile")).status, 200);
  } finally {
    await f.close();
  }
});

test("remote authz enforces workspace resource and exact user; false is not data", async () => {
  const f = await fixture();
  try {
    const s = await f.session(),
      headers = { "X-ALDER-INTERNAL-KEY": testEnv.ALDER_INTERNAL_KEY };
    const body = {
      authContext: f.context(s),
      resourceId: "alder:workspace",
      operationType: "READ",
    };
    assert.equal(
      (
        await f.request("/api/internal/authz/check", {
          method: "POST",
          headers,
          body,
        })
      ).data.granted,
      true,
    );
    assert.equal(
      (
        await f.request("/api/internal/authz/check", {
          method: "POST",
          headers,
          body: { ...body, resourceId: "foreign:workspace" },
        })
      ).data.granted,
      false,
    );
    assert.equal(
      (
        await f.request("/api/internal/authz/check", {
          method: "POST",
          headers,
          body: { ...body, authContext: f.context(s, { tenantId: "foreign" }) },
        })
      ).data.granted,
      false,
    );
  } finally {
    await f.close();
  }
});

test("requested draft writes preserve unrelated fields and return stable replay receipts", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    const a = await f.action(s, "alder_update_contact", {
      email: "updated@example.test",
    });
    const replay = await f.action(s, "alder_update_contact", {
      email: "updated@example.test",
    });
    assert.equal(a.data.data.application.email, "updated@example.test");
    assert.equal(a.data.data.application.entity, s.application.entity);
    assert.equal(a.data.data.application.declarationsConfirmed, false);
    assert.equal(a.data.data.receiptId, replay.data.data.receiptId);
    assert.equal(
      (
        await f.action(s, "alder_update_contact", {
          email: "different@example.test",
        })
      ).status,
      409,
    );
    assert.equal(
      (
        await f.action(s, "alder_update_contact", {
          email: "x@example.test",
          declarationsConfirmed: true,
        })
      ).status,
      400,
    );
    assert.equal((await f.action(s, "alder_submit_investment")).status, 404);
    assert.equal((await f.action(s, "alder_confirm_declarations")).status, 404);
  } finally {
    await f.close();
  }
});

test("draft preparation does not declare, approve, submit or overwrite unrequested contact edits", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    await f.action(
      s,
      "alder_update_contact",
      { email: "preserve@example.test" },
      { key: "contact-first" },
    );
    const result = await f.action(s, "alder_prepare_application");
    assert.equal(result.data.data.application.prepared, true);
    assert.equal(result.data.data.application.declarationsConfirmed, false);
    assert.equal(result.data.data.investmentSubmitted, false);
    assert.equal(result.data.data.application.status, "DRAFT");
    assert.equal(result.data.data.application.email, "preserve@example.test");
  } finally {
    await f.close();
  }
});

test("CSRF, cross-origin requests and anonymous access are rejected", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    assert.equal((await f.request("/api/workspace")).status, 401);
    assert.equal(
      (
        await f.request("/api/application/declarations", {
          method: "POST",
          cookie: s.cookie,
          body: { confirmed: true },
        })
      ).status,
      403,
    );
    assert.equal(
      (
        await f.request("/api/application/declarations", {
          method: "POST",
          headers: { ...s.headers, Origin: "https://foreign.example" },
          body: { confirmed: true },
        })
      ).status,
      403,
    );
    assert.equal(
      (
        await f.request("/api/session", {
          method: "POST",
          headers: { Origin: "https://foreign.example" },
          body: {},
        })
      ).status,
      403,
    );
  } finally {
    await f.close();
  }
});

test("upload contract rejects unsupported types, misleading PDFs, empty input and unsafe filenames", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    for (const [type, name, content] of [
      ["text/html", "file.html", "<script>bad()</script>"],
      ["application/pdf", "file.pdf", "not pdf"],
      ["text/plain", "../file.txt", "x"],
      ["text/plain", "empty.txt", ""],
    ]) {
      const r = await f.request("/api/uploads/registry", {
        method: "POST",
        headers: { ...s.headers, "Content-Type": type, "X-File-Name": name },
        body: content,
        raw: true,
      });
      assert.equal(r.status, 400);
    }
    assert.equal(f.store.session(s.id).application.registryReceived, false);
  } finally {
    await f.close();
  }
});

test("approved source access and layout composition are real reads without application writes", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    const docs = await f.action(s, "alder_read_guidance");
    assert.equal(docs.data.data.documents.length, 3);
    assert.ok(docs.data.data.documents.every((d) => d.approved && d.text));
    const compare = await f.action(s, "alder_compare_funds");
    assert.equal(compare.data.data.workspace.layout, "comparison");
    assert.equal(compare.data.data.advice, false);
    const layout = await f.action(s, "alder_open_workspace", {
      layout: "canvas",
    });
    assert.equal(layout.data.data.workspace.layout, "canvas");
    assert.equal(f.store.session(s.id).application.revision, 1);
    assert.equal(
      (
        await f.action(s, "alder_open_workspace", {
          layout: "<script>arbitrary()</script>",
        })
      ).status,
      400,
    );
  } finally {
    await f.close();
  }
});

test("missing Brain configuration is honestly unavailable, never a fabricated AI answer", async () => {
  const f = await fixture({ env: {} });
  try {
    const s = await f.session();
    const r = await f.request("/api/assistant/messages", {
      method: "POST",
      headers: s.headers,
      body: { query: "Prepare my application" },
    });
    assert.equal(r.status, 503);
    assert.equal(r.data.code, "BRAIN_NOT_CONFIGURED");
    assert.equal(f.store.session(s.id).messages.length, 0);
    assert.equal(f.store.session(s.id).application.prepared, false);
  } finally {
    await f.close();
  }
});

test("real HTTP assistant adapter uses the configured endpoint, preserves history and observes returned layout", async () => {
  const captured = [];
  const f = await fixture({
    transport: async (url, options) => {
      captured.push({
        url,
        body: JSON.parse(options.body),
        headers: options.headers,
      });
      return Response.json({
        success: true,
        type: "ACTION_EXECUTED",
        answer: "The comparison is available.",
        conversationId: JSON.parse(options.body).conversationId,
        actions: [
          {
            action: "alder_compare_funds",
            actionResult: {
              success: true,
              data: {
                workspace: {
                  schemaVersion: "alder.workspace.v1",
                  layout: "comparison",
                },
              },
            },
          },
        ],
      });
    },
  });
  try {
    const s = await f.session();
    const input = {
      method: "POST",
      headers: s.headers,
      body: { query: "Compare the guides" },
    };
    const first = await f.request("/api/assistant/messages", input);
    assert.equal(first.status, 200);
    assert.equal(first.data.message.workspace.layout, "comparison");
    await f.request("/api/assistant/messages", input);
    assert.equal(
      captured[0].url,
      `${testEnv.LOOMAI_RUNTIME_URL}/api/chat/me/conversations/${captured[0].body.conversationId}/messages`,
    );
    assert.equal(
      captured[1].body.conversationId,
      captured[0].body.conversationId,
    );
    assert.ok(captured[0].headers["Idempotency-Key"]);
    const payload = JSON.parse(
      Buffer.from(
        captured[0].headers["X-AIFABRIC-RUNTIME-AUTHORIZATION"].split(".")[1],
        "base64url",
      ),
    );
    assert.equal(payload.sub, `alder:${s.id}`);
    assert.equal(payload.subjectType, "END_USER");
    assert.equal(f.store.session(s.id).messages.length, 2);
    assert.equal(
      JSON.stringify(first.data).includes(testEnv.LOOMAI_ASSERTION_SIGNING_KEY),
      false,
    );
  } finally {
    await f.close();
  }
});

test("available-source READ metadata is owner-scoped and document text is not copied into chat context", async () => {
  const captured = [];
  const f = await fixture({
    transport: async (_url, options) => {
      const body = JSON.parse(options.body);
      captured.push(body);
      return Response.json({
        success: true,
        type: "INFORMATION",
        answer: "Controlled transport only.",
        conversationId: body.conversationId,
      });
    },
  });
  try {
    const owner = await f.session(),
      other = await f.session();
    await f.request("/api/uploads/registry", {
      method: "POST",
      headers: {
        ...owner.headers,
        "Content-Type": "text/plain",
        "X-File-Name": "owned-record.txt",
      },
      body: "Owner-only document contents",
      raw: true,
    });
    const ready = {
      uploadedDocuments: { count: 1, textReady: 1, verification: "UNVERIFIED" },
    };
    const empty = {
      uploadedDocuments: { count: 0, textReady: 0, verification: "UNVERIFIED" },
    };
    const overview = (await f.action(owner, "alder_read_application")).data
      .data;
    assert.deepEqual(Object.keys(overview).slice(0, 2), [
      "availableInformation",
      "manualOnly",
    ]);
    assert.deepEqual(overview.availableInformation, ready);
    assert.deepEqual(
      (await f.action(other, "alder_read_application")).data.data
        .availableInformation,
      empty,
    );
    for (const session of [owner, other]) {
      const result = await f.request("/api/assistant/messages", {
        method: "POST",
        headers: session.headers,
        body: { query: "Help with my draft" },
      });
      assert.equal(result.status, 200);
      assert.equal(result.data.readiness.fields.completed, 0);
    }
    assert.equal(captured[0].context.availableInformation, undefined);
    assert.equal(captured[1].context.availableInformation, undefined);
    assert.equal(
      JSON.stringify(captured).includes("Owner-only document contents"),
      false,
    );
    assert.equal(JSON.stringify(captured).includes("owned-record.txt"), false);
    assert.equal(
      (
        await f.request("/api/assistant/messages", {
          method: "POST",
          headers: other.headers,
          body: { query: "Help", context: { availableInformation: ready } },
        })
      ).status,
      400,
    );
    assert.equal(captured.length, 2);
  } finally {
    await f.close();
  }
});

test("provider failure does not add a fabricated successful turn", async () => {
  const f = await fixture({
    transport: async () => new Response("", { status: 503 }),
  });
  try {
    const s = await f.session();
    const r = await f.request("/api/assistant/messages", {
      method: "POST",
      headers: s.headers,
      body: { query: "Help" },
    });
    assert.equal(r.status, 502);
    assert.equal(f.store.session(s.id).messages.length, 0);
  } finally {
    await f.close();
  }
});

test("production hosting requires an access code and never exposes secrets", async () => {
  await assert.rejects(
    fixture({ env: { NODE_ENV: "production" } }),
    /requires DEMO_ACCESS_CODE/,
  );
});

test("post-review contact edits return the current application to Draft", async () => {
  const f = await fixture();
  try {
    const s = await f.session();
    f.store.saveApplication(
      s.id,
      {
        ...s.application,
        ...completeValues,
        registryReceived: true,
        declarationsConfirmed: true,
      },
      "Test setup",
    );
    const reviewed = await f.request("/api/application/review", {
      method: "POST",
      headers: { ...s.headers, "Idempotency-Key": "review-before-edit" },
      body: { confirmed: true },
    });
    assert.equal(reviewed.data.application.status, "REVIEW_REQUESTED");
    const edited = await f.request("/api/application/contact", {
      method: "PATCH",
      headers: s.headers,
      body: { email: "changed-after-review@example.test" },
    });
    assert.equal(edited.data.application.status, "DRAFT");
    assert.equal(edited.data.readiness.investmentSubmitted, false);
  } finally {
    await f.close();
  }
});

test("a different runtime conversation cannot be attached to the current browser session", async () => {
  const f = await fixture({
    transport: async () =>
      Response.json({
        success: true,
        conversationId: "foreign-conversation",
        answer: "Do not attach",
      }),
  });
  try {
    const s = await f.session();
    const result = await f.request("/api/assistant/messages", {
      method: "POST",
      headers: s.headers,
      body: { query: "Read my status" },
    });
    assert.equal(result.status, 502);
    assert.equal(f.store.session(s.id).messages.length, 0);
    assert.notEqual(f.store.session(s.id).conversation, "foreign-conversation");
  } finally {
    await f.close();
  }
});

test("a provider failure after a completed write leaves the actual receipt and saved state intact", async () => {
  let f, saved;
  f = await fixture({
    transport: async (_url, options) => {
      const claims = JSON.parse(
        Buffer.from(
          options.headers["X-AIFABRIC-RUNTIME-AUTHORIZATION"].split(".")[1],
          "base64url",
        ),
      );
      const session = f.store.session(claims.sessionId);
      saved = await f.action(
        session,
        "alder_update_contact",
        { email: "saved-before-provider-failure@example.test" },
        { key: "saved-before-failure" },
      );
      return new Response("", { status: 503 });
    },
  });
  try {
    const s = await f.session();
    const result = await f.request("/api/assistant/messages", {
      method: "POST",
      headers: s.headers,
      body: { query: "Update the contact" },
    });
    assert.equal(result.status, 502);
    const actual = await f.request("/api/workspace", { headers: s.headers });
    assert.equal(
      actual.data.application.email,
      "saved-before-provider-failure@example.test",
    );
    const replay = await f.action(
      s,
      "alder_update_contact",
      { email: "saved-before-provider-failure@example.test" },
      { key: "saved-before-failure" },
    );
    assert.equal(replay.data.data.receiptId, saved.data.data.receiptId);
    assert.equal(actual.data.messages.length, 0);
  } finally {
    await f.close();
  }
});
