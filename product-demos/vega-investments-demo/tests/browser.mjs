import { chromium } from "playwright";
import assert from "node:assert/strict";
import { mkdirSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
const root = "verification/forms-local";
mkdirSync(root, { recursive: true });
const browser = await chromium.launch();
const report = { modelCalls: 0, cases: [] };
try {
  for (const [width, height] of [
    [1600, 1000],
    [1280, 900],
    [768, 1024],
    [390, 844],
  ]) {
    const context = await browser.newContext({
      viewport: { width, height },
      reducedMotion: "reduce",
    });
    const page = await context.newPage();
    const errors = [];
    let queries = 0;
    page.on("pageerror", (error) => errors.push(error.message));
    page.on("request", (request) => {
      if (request.url().endsWith("/api/assistant/messages")) queries++;
    });
    await page.goto("http://127.0.0.1:4380/");
    await page
      .getByRole("heading", { name: "Corporate investor application" })
      .waitFor();
    await assert.equal(await page.locator('[name="entity"]').inputValue(), "");
    await page.screenshot({
      path: `${root}/empty-forms-${width}.png`,
      fullPage: true,
    });
    await page.locator('[name="entity"]').fill("Northfield reviewed manually");
    const save = page.getByRole("button", {
      name: "Save section",
      exact: true,
    });
    if (await save.isVisible()) await save.click();
    else
      await page
        .getByRole("button", { name: "Save & continue", exact: true })
        .click();
    await page.getByRole("status").waitFor();
    await page
      .locator(".form-tabs button")
      .filter({ hasText: "Tax & classification" })
      .click();
    await page.locator('[name="fatcaStatus"]').waitFor();
    await page
      .locator(".form-tabs button")
      .filter({ hasText: "Ownership" })
      .click();
    await page.locator('[name="ownerName"]').waitFor();
    await page.screenshot({
      path: `${root}/ownership-${width}.png`,
      fullPage: true,
    });
    await page
      .getByRole("button", { name: "Activate AI experience", exact: true })
      .click();
    await page
      .getByRole("heading", { name: "Your application assistant" })
      .waitFor();
    const chooser = page.waitForEvent("filechooser");
    await page.getByRole("button", { name: "Attach document", exact: true }).click();
    await (await chooser).setFiles([resolve("public/examples/northfield-company-record.pdf"), resolve("public/examples/northfield-tax-ownership.pdf")]);
    await page.locator(".document-row").nth(1).waitFor();
    assert.equal(queries, 0, "Navigation and upload must not start inference");
    await page.screenshot({
      path: `${root}/ai-documents-${width}.png`,
      fullPage: true,
    });
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth > innerWidth + 1,
    );
    assert.equal(overflow, false, `Page overflow at ${width}`);
    const clippedButtons = await page
      .locator("button")
      .evaluateAll((nodes) =>
        nodes
          .filter(
            (n) =>
              n.getBoundingClientRect().width > 0 &&
              n.scrollWidth > n.clientWidth + 2,
          )
          .map((n) => n.textContent),
      );
    assert.deepEqual(clippedButtons, [], `Clipped buttons at ${width}`);
    await page.getByRole("button", { name: /Return to forms/ }).click();
    await page
      .locator(".form-tabs button")
      .filter({ hasText: "Company" })
      .click();
    assert.equal(
      await page.locator('[name="entity"]').inputValue(),
      "Northfield reviewed manually",
    );
    await page.reload();
    await page.locator('[name="entity"]').waitFor();
    assert.equal(
      await page.locator('[name="entity"]').inputValue(),
      "Northfield reviewed manually",
    );
    await page.getByRole("button", { name: "Reset demo", exact: true }).click();
    await page.getByRole("dialog").waitFor();
    await page.keyboard.press("Escape");
    await page.getByRole("dialog").waitFor({ state: "hidden" });
    await page
      .getByRole("button", { name: "Activate AI experience", exact: true })
      .click();
    await page
      .getByRole("textbox", { name: "Message your application assistant" })
      .fill("Complete my draft from these documents.");
    await page
      .getByRole("button", { name: "Send message", exact: true })
      .click();
    await page.getByRole("alert").waitFor();
    assert.ok(
      (await page.getByRole("alert").innerText()).includes("not connected"),
    );
    assert.equal(await page.locator(".message.assistant").count(), 0);
    assert.equal(queries, 1);
    assert.deepEqual(errors, []);
    report.cases.push({
      viewport: `${width}x${height}`,
      emptyForm: true,
      manualSave: true,
      tabs: true,
      uploads: true,
      noAutomaticInference: true,
      returnAndRefresh: true,
      unavailableHonest: true,
      noOverflow: true,
      errors,
    });
    await context.close();
  }
  writeFileSync(`${root}/report.json`, JSON.stringify(report, null, 2));
  console.log(JSON.stringify(report));
} finally {
  await browser.close();
}
