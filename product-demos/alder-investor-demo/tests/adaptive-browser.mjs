import assert from "node:assert/strict";
import { resolve } from "node:path";
import { mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";
import { fixture, testEnv } from "./helpers.mjs";

let calls = 0,
  base;
const f = await fixture({
  staticRoot: resolve("dist"),
  transport: async (_url, options) => {
    const request = JSON.parse(options.body);
    const claims = JSON.parse(
      Buffer.from(
        options.headers["X-AIFABRIC-RUNTIME-AUTHORIZATION"].split(".")[1],
        "base64url",
      ),
    );
    const steps = [
      {
        action: "alder_prepare_application",
        params: {},
        answer:
          "Your application draft is prepared. A current extract and your declaration confirmation remain.",
      },
      {
        action: "alder_update_contact",
        params: { email: "team@example.test" },
        answer: "The requested contact email is saved to your draft.",
      },
      {
        action: "alder_compare_funds",
        params: {},
        answer:
          "The two approved synthetic guides are now compared. Open either source to inspect it.",
      },
    ];
    const step = steps[calls++];
    assert.ok(step, "Only three scripted transport responses are available.");
    const receiver = await fetch(`${base}/api/internal/actions/execute`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-ALDER-INTERNAL-KEY": testEnv.ALDER_INTERNAL_KEY,
      },
      body: JSON.stringify({
        actionId: step.action,
        params: step.params,
        idempotencyKey: options.headers["Idempotency-Key"],
        trace: {
          authContext: {
            subjectId: claims.sub,
            sessionId: claims.sessionId,
            subjectType: claims.subjectType,
            authMode: claims.authMode,
            callerType: claims.callerType,
            deploymentId: claims.deploymentId,
            customerId: claims.customerId,
            tenantId: claims.tenantId,
            issuer: claims.iss,
            expiresAt: claims.exp,
            grantedScopes: claims.scopes,
          },
        },
      }),
    });
    assert.equal(receiver.status, 200);
    const result = await receiver.json();
    return Response.json({
      success: true,
      type: "ACTION_EXECUTED",
      conversationId: request.conversationId,
      answer: step.answer,
      actions: [{ action: step.action, actionResult: result }],
    });
  },
});
base = f.base;
const browser = await chromium.launch({ headless: true });
const report = {
  kind: "MOCK_RUNTIME_TRANSPORT_REAL_HTTP_RECEIVER_AND_UI",
  realModelTest: false,
  scenarios: [],
};
mkdirSync("verification", { recursive: true });
try {
  const page = await browser.newPage({
    viewport: { width: 1600, height: 1050 },
  });
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto(base);
  await page
    .getByRole("heading", { name: "Prepare our investor application" })
    .waitFor();
  await page
    .getByRole("button", { name: "Prepare my application", exact: true })
    .click();
  await page
    .getByText("Your application draft is prepared.", { exact: false })
    .waitFor();
  assert.equal(
    await page.getByRole("dialog").count(),
    0,
    "AI completion must not obscure the newly composed workspace",
  );
  await page.getByRole("button", { name: "Review saved activity" }).click();
  await page
    .getByText("Application draft prepared by AI from existing records", {
      exact: true,
    })
    .waitFor();
  await page.getByRole("button", { name: "Close panel" }).click();
  report.scenarios.push(
    "Authorised tool execution -> real draft receipt -> main workspace stays visible",
  );
  await page
    .getByRole("textbox", { name: "Ask your Smart Brain" })
    .fill("Change the contact email to team@example.test");
  await page
    .getByRole("button", { name: "Send request to Smart Brain" })
    .click();
  await page.getByText("team@example.test", { exact: true }).waitFor();
  report.scenarios.push(
    "Requested draft change reflected from actual application backend",
  );
  await page
    .getByRole("textbox", { name: "Ask your Smart Brain" })
    .fill("Compare the two guides");
  await page
    .getByRole("button", { name: "Send request to Smart Brain" })
    .click();
  await page
    .getByRole("heading", { name: "Compare the details that matter" })
    .waitFor();
  assert.equal(await page.getByRole("dialog").count(), 0);
  report.scenarios.push(
    "Successful typed workspace descriptor changes application into comparison",
  );
  await page.reload();
  await page
    .getByRole("heading", { name: "Compare the details that matter" })
    .waitFor();
  await page.getByRole("button", { name: "3 conversation turns" }).click();
  await page
    .getByText("The requested contact email is saved to your draft.", {
      exact: true,
    })
    .waitFor();
  report.scenarios.push(
    "Conversation history retained on reload in the same owned session",
  );
  assert.deepEqual(errors, []);
  assert.equal(calls, 3);
  await page.getByRole("button", { name: "Close panel" }).click();
  await page.screenshot({
    path: "verification/adaptive-receiver-comparison.png",
  });
  report.passed = true;
  console.log(JSON.stringify(report, null, 2));
} catch (error) {
  report.passed = false;
  report.error = error.stack;
  throw error;
} finally {
  writeFileSync(
    "verification/adaptive-browser-report.json",
    JSON.stringify(report, null, 2),
  );
  await browser.close();
  await f.close();
}
