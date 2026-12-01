import { chromium } from "playwright";
import assert from "node:assert/strict";
import { mkdirSync, writeFileSync } from "node:fs";
import { fixture, completeValues } from "./helpers.mjs";
import { fields } from "../shared/application.mjs";
// Controlled provider transport tests UI/state integration, not model reasoning or live autonomy quality.
let f;
const writes = [];
f = await fixture({
  transport: async (_url, options) => {
    const claims = JSON.parse(
      Buffer.from(
        options.headers["X-AIFABRIC-RUNTIME-AUTHORIZATION"].split(".")[1],
        "base64url",
      ),
    );
    const session = f.store.session(claims.sessionId);
    await new Promise((resolve) => setTimeout(resolve, 350));
    const result = await f.action(
      session,
      "alder_update_application",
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
    await page
      .getByRole("button", { name: "Activate AI experience", exact: true })
      .click();
    await page.getByRole("button", { name: "Add sample documents" }).click();
    await page.locator(".document-row").nth(1).waitFor();
    await page
      .getByRole("button", {
        name: "Complete my application from these documents",
      })
      .click();
    await page.locator(".message.assistant").waitFor();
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
      declarationStayedManual: true,
      refreshPersistence: true,
      escapedAnswer: true,
    });
    await context.close();
  }
  assert.equal(writes.length, 2);
  writeFileSync(`${root}/report.json`, JSON.stringify(report, null, 2));
  console.log(JSON.stringify(report));
} finally {
  await browser.close();
  await f.close();
}
