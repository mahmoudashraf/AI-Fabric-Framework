import { chromium } from "playwright";
import assert from "node:assert/strict";
import { generateKeyPairSync } from "node:crypto";
import { decodeJwt } from "jose";
import { mkdirSync, writeFileSync } from "node:fs";
import { fixture, completeValues, testEnv } from "./helpers.mjs";
import { startRequest } from "../src/demoStarter.mjs";
import { fields } from "../shared/application.mjs";
// Controlled provider transport tests UI/state integration, not model reasoning or live autonomy quality.
let f;
const writes = [];
const pythonWrites = [];
const { privateKey } = generateKeyPairSync("ed25519");
const env = { ...testEnv, VEGA_PYTHON_URL: "https://python.example.test", VEGA_PYTHON_SERVICE_KEY: "python-service-" + "x".repeat(32),
  VEGA_PYTHON_SIGNING_KEY_BASE64: Buffer.from(privateKey.export({ type: "pkcs8", format: "pem" })).toString("base64") };
const samples = ["northfield-company-record.pdf", "northfield-tax-ownership.pdf"];
const existingFile = "existing-company-record.txt";
const expectedDocuments = new Map();
f = await fixture({
  env,
  transport: async (url, options) => {
    assert.equal(JSON.parse(options.body).query, startRequest);
    if (url === "https://python.example.test/v1/runs") {
      const { sid } = decodeJwt(options.headers.Authorization.slice(7));
      assert.deepEqual(f.store.uploads(sid).map(file => file.name).sort(), samples);
      const saved = await f.request("/api/internal/python/actions/execute", {
        method: "POST", headers: options.headers,
        body: { actionId: "vega_update_application", params: { currency: "GBP" }, idempotencyKey: "test-python-starter" },
      });
      assert.equal(saved.status, 200);
      pythonWrites.push(saved.data.data.receiptId);
      return Response.json({ success: true, answer: "Draft saved.", execution: { steps: 1, modelCalls: 1 }, effects: [] });
    }
    const claims = JSON.parse(
      Buffer.from(
        options.headers["X-AIFABRIC-RUNTIME-AUTHORIZATION"].split(".")[1],
        "base64url",
      ),
    );
    const session = f.store.session(claims.sessionId);
    assert.deepEqual(f.store.uploads(session.id).map((file) => file.name).sort(), expectedDocuments.get(session.id) || samples);
    await new Promise((resolve) => setTimeout(resolve, 350));
    const result = await f.action(
      session,
      "vega_update_application",
      completeValues,
      { key: crypto.randomUUID() },
    );
    assert.equal(result.status, 200);
    writes.push(result.data.data.receiptId);
    return Response.json({
      success: true,
      type: "ACTION_EXECUTED",
      conversationId: JSON.parse(options.body).conversationId,
      answer:
        "The draft fields are saved. Please review them in your forms and confirm your own declarations. <script>window.untrustedExecuted=true</script>",
    });
  },
});
const browser = await chromium.launch();
const root = "verification/forms-controlled";
mkdirSync(root, { recursive: true });
const report = { realModelCalls: 0, controlledTransport: true, cases: [] };
try {
  for (const [width, height] of [
    [1600, 1000],
    [390, 844],
  ]) {
    const context = await browser.newContext({
      viewport: { width, height },
      reducedMotion: "reduce",
    });
    const page = await context.newPage();
    await page.goto(f.base);
    await page
      .getByRole("heading", { name: "Corporate investor application" })
      .waitFor();
    const starter = page.getByRole("button", { name: "Use example documents", exact: true });
    await starter.waitFor();
    assert.equal(await page.getByRole("button", { name: "Upload documents", exact: true }).count(), 0);
    const snapshot = async () => (await context.request.get(f.base + "/api/workspace")).json();
    assert.equal((await snapshot()).uploads.length, 0);
    assert.equal(writes.length, report.cases.length);
    assert.equal(await page.locator(".conversation[aria-label='AI application assistant']").count(), 0);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1), false);
    await page.screenshot({ path: `${root}/starter-${width}.png` });
    if (width === 1600) {
      await page.locator('[name="entity"]').fill("Unsaved example");
      page.once("dialog", dialog => dialog.dismiss());
      await starter.click();
      assert.equal(await page.locator('[name="entity"]').inputValue(), "Unsaved example");
      assert.equal((await snapshot()).uploads.length, 0);
      await page.locator('[name="entity"]').fill("");
      await page.route("**/examples/northfield-tax-ownership.pdf", route => route.fulfill({ status: 503 }), { times: 1 });
      await starter.click();
      await page.getByRole("alert").getByText("A sample record is unavailable. Try again.").waitFor();
      assert.equal((await snapshot()).uploads.length, 1);
      assert.equal(writes.length, 0);
    }
    await starter.click();
    await page.locator(".message.assistant").waitFor();
    assert.equal((await snapshot()).uploads.length, 2);
    assert.equal(
      await page.evaluate(() => window.untrustedExecuted),
      undefined,
    );
    await page.evaluate(() => scrollTo(0, 0));
    await page.screenshot({
      path: `${root}/saved-ai-${width}.png`,
      fullPage: true,
    });
    await page.getByRole("button", { name: /Return to forms/ }).click();
    for (const section of [
      "company",
      "contact",
      "tax",
      "ownership",
      "investment",
    ]) {
      await page
        .locator(".form-tabs button")
        .nth(
          ["company", "contact", "tax", "ownership", "investment"].indexOf(
            section,
          ),
        )
        .click();
      for (const field of fields.filter((f) => f.section === section))
        assert.equal(
          await page.locator(`[name="${field.name}"]`).inputValue(),
          completeValues[field.name],
          field.name,
        );
    }
    await page.locator(".form-tabs button").last().click();
    assert.equal(await page.getByRole("checkbox").isChecked(), false);
    await page.getByRole("checkbox").check();
    await page
      .getByRole("button", { name: "Request demo review", exact: true })
      .click();
    await page
      .getByRole("dialog")
      .getByRole("button", { name: "Confirm request" })
      .click();
    await page
      .getByRole("button", { name: "Review requested", exact: true })
      .waitFor();
    await page.reload();
    await page.locator('[name="entity"]').waitFor();
    assert.equal(
      await page.locator('[name="entity"]').inputValue(),
      completeValues.entity,
    );
    report.cases.push({
      width,
      allFieldsInForms: fields.length,
      actualReceiverReceipt: true,
      oneClickWithNoManualUpload: true,
      declarationStayedManual: true,
      refreshPersistence: true,
      escapedAnswer: true,
    });
    await context.close();
  }
  assert.equal(writes.length, 2);
  const pythonContext = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const pythonPage = await pythonContext.newPage();
  await pythonPage.goto(f.base);
  await pythonPage.getByRole("button", { name: "Try Python AI", exact: true }).click();
  const pythonDialog = pythonPage.getByRole("dialog", { name: "Your Python AI experience" });
  const pythonState = async () => (await pythonContext.request.get(f.base + "/api/workspace")).json();
  assert.equal((await pythonState()).uploads.length, 0);
  assert.equal(pythonWrites.length, 0);
  await pythonPage.screenshot({ path: `${root}/starter-python-390.png` });
  await pythonDialog.getByRole("button", { name: "Use example documents", exact: true }).click();
  await pythonDialog.getByText("Draft saved.", { exact: true }).waitFor();
  const python = await pythonState();
  assert.equal(pythonWrites.length, 1);
  assert.equal(python.application.currency, "GBP");
  assert.equal(python.application.declarationsConfirmed, false);
  assert.equal(python.messages.length, 0);
  assert.equal(python.python.messages.length, 1);
  report.pythonOneClick = true;
  await pythonContext.close();

  const existingContext = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const existingPage = await existingContext.newPage();
  await existingPage.goto(f.base);
  await existingPage.locator(".form-tabs button").last().click();
  const existingSnapshot = async () => (await existingContext.request.get(f.base + "/api/workspace")).json();
  await existingPage.locator(".document-vault input[type='file']").setInputFiles({
    name: existingFile, mimeType: "text/plain", buffer: Buffer.from("Fictional company record for the existing-document path."),
  });
  const existingStarter = existingPage.getByRole("button", { name: "Use existing documents", exact: true });
  await existingStarter.waitFor();
  const existing = await existingSnapshot();
  assert.equal(existing.uploads.length, 1);
  const cookie = (await existingContext.cookies()).find(entry => entry.name === "vega_session_v2");
  assert.ok(cookie);
  expectedDocuments.set(cookie.value, [existingFile]);
  let exampleRequests = 0;
  await existingPage.route("**/examples/**", route => { exampleRequests++; return route.abort(); });
  await existingStarter.click();
  await existingPage.locator(".message.assistant").waitFor();
  assert.deepEqual((await existingSnapshot()).uploads, existing.uploads);
  assert.equal(exampleRequests, 0);
  assert.equal(writes.length, 3);
  report.usedExistingDocumentWithoutUploadingExamples = true;
  await existingContext.close();
  writeFileSync(`${root}/report.json`, JSON.stringify(report, null, 2));
  console.log(JSON.stringify(report));
} finally {
  await browser.close();
  await f.close();
}
