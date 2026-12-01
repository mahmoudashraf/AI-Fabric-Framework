import assert from "node:assert/strict";
import { mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";

const base = process.env.ALDER_BROWSER_BASE || "http://127.0.0.1:4380";
mkdirSync("verification", { recursive: true });
const browser = await chromium.launch({ headless: true });
const report = {
  base,
  kind: "LOCAL_UI_AND_BACKEND_NOT_LIVE_MODEL_QUALITY",
  scenarios: [],
  screenshots: [],
};
async function check(name, work) {
  await work();
  report.scenarios.push({ name, passed: true });
  console.log(`PASS ${name}`);
}
try {
  const context = await browser.newContext({
    viewport: { width: 1600, height: 1050 },
  });
  const page = await context.newPage(),
    errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto(base);
  await page
    .getByRole("heading", { name: "Prepare our investor application" })
    .waitFor();
  await page.evaluate(() => document.fonts.ready);
  await check(
    "initial draft has 4 of 6 prepared; review disabled; honest disconnected status",
    async () => {
      assert.equal(
        await page.locator(".ready-count").innerText(),
        "4 of 6\nsections prepared",
      );
      assert.equal(
        await page
          .getByRole("button", { name: "Request review", exact: true })
          .isDisabled(),
        true,
      );
      await page
        .getByText("Staging Brain connection pending.", { exact: false })
        .waitFor();
    },
  );
  await check(
    "source guide opens, keyboard focus is contained, Escape restores workspace",
    async () => {
      await page
        .getByRole("button", { name: "Read the declaration guidance" })
        .click();
      await page.getByRole("dialog").waitFor();
      await page.getByRole("heading", { name: "Onboarding guide" }).waitFor();
      await page.keyboard.press("Tab");
      assert.equal(
        await page.evaluate(() =>
          Boolean(document.activeElement?.closest('[role="dialog"]')),
        ),
        true,
      );
      await page.keyboard.press("Escape");
      assert.equal(await page.getByRole("dialog").count(), 0);
    },
  );
  await check(
    "contact edit writes actual backend state and is retained after reload",
    async () => {
      await page.getByRole("button", { name: "Edit contact details" }).click();
      await page
        .getByRole("dialog")
        .getByLabel("Email", { exact: true })
        .fill("browser-test@example.test");
      await page
        .getByRole("button", { name: "Save contact", exact: true })
        .click();
      await page
        .getByText("browser-test@example.test", { exact: true })
        .waitFor();
      await page.reload();
      await page
        .getByText("browser-test@example.test", { exact: true })
        .waitFor();
    },
  );
  await check(
    "upload and manual declaration unlock review, with explicit confirmation and receipt",
    async () => {
      await page
        .getByLabel("Upload registry extract", { exact: true })
        .setInputFiles({
          name: "current-registry.txt",
          mimeType: "text/plain",
          buffer: Buffer.from(
            "Synthetic company registry extract\nCurrent for demonstration only.",
          ),
        });
      await page
        .getByText("Current extract received for review.", { exact: false })
        .waitFor();
      await page
        .getByLabel("I confirm the declarations are accurate", { exact: false })
        .click();
      await page.waitForFunction(
        () => document.querySelector(".declaration input")?.checked === true,
      );
      await page
        .getByRole("button", { name: "Request review", exact: true })
        .waitFor();
      await page.waitForFunction(
        () => !document.querySelector(".review-button")?.disabled,
      );
      await page
        .getByRole("button", { name: "Request review", exact: true })
        .click();
      await page
        .getByRole("heading", { name: "Request application review?" })
        .waitFor();
      await page
        .getByRole("button", { name: "Confirm review request", exact: true })
        .click();
      await page
        .getByText("Review request recorded in this demo.", { exact: false })
        .waitFor();
      assert.equal(
        await page
          .getByRole("button", { name: "Review requested", exact: true })
          .isDisabled(),
        true,
      );
    },
  );
  await check(
    "activity reflects actual user saves, not invented agent operations",
    async () => {
      await page.getByRole("button", { name: "Review saved activity" }).click();
      await page
        .getByText("Review requested by you", { exact: true })
        .waitFor();
      await page
        .getByText("Contact details saved by you", { exact: true })
        .waitFor();
      await page.getByRole("button", { name: "Close panel" }).click();
    },
  );
  await check(
    "manual full-form mode preserves details and supports contact editing",
    async () => {
      await page
        .getByRole("button", { name: "Full form", exact: true })
        .click();
      await page
        .locator(".inline-contact")
        .getByLabel("Name", { exact: true })
        .fill("Alex Morgan Test");
      await page
        .locator(".inline-contact")
        .getByRole("button", { name: "Save contact" })
        .click();
      await page.getByText("Alex Morgan Test", { exact: true }).waitFor();
    },
  );
  await check(
    "comparison has inspectable approved guides and useful adviser-note review",
    async () => {
      await page
        .getByRole("navigation")
        .getByRole("button", { name: "Compare", exact: true })
        .click();
      await page
        .getByRole("heading", { name: "Compare the details that matter" })
        .waitFor();
      await page
        .getByRole("button", { name: "Open original guide" })
        .first()
        .click();
      await page
        .getByRole("heading", { name: "Alder Private Credit II guide" })
        .waitFor();
      await page.getByRole("button", { name: "Close panel" }).click();
      await page
        .getByRole("button", { name: "Review message", exact: true })
        .click();
      await page
        .getByText("No adviser has been contacted.", { exact: true })
        .waitFor();
    },
  );
  await check(
    "offline AI does not fabricate a conversation or change a workspace",
    async () => {
      await page
        .getByRole("textbox", { name: "Ask your Smart Brain" })
        .fill("Prepare our draft");
      await page
        .getByRole("button", { name: "Send request to Smart Brain" })
        .click();
      await page
        .getByRole("alert")
        .filter({ hasText: "The staging Brain is not connected yet." })
        .waitFor();
      assert.equal(
        await page
          .getByRole("heading", { name: "Compare the details that matter" })
          .count(),
        1,
      );
    },
  );
  for (const [width, height] of [
    [1600, 1050],
    [1280, 900],
    [768, 1024],
    [390, 844],
  ]) {
    await page.setViewportSize({ width, height });
    for (const [button, layout] of [
      ["Application", "application"],
      ["Compare", "comparison"],
      ["Documents", "documents"],
      ["Canvas", "canvas"],
    ]) {
      await page
        .getByRole("navigation")
        .getByRole("button", { name: button, exact: true })
        .click();
      await page.evaluate(() => {
        document.querySelector(".main").scrollTop = 0;
      });
      await page.evaluate(() => document.fonts.ready);
      await page.waitForFunction(() =>
        [...document.images].every(
          (image) => image.complete && image.naturalWidth > 0,
        ),
      );
      const metrics = await page.evaluate(() => {
        const main = document.querySelector(".main").getBoundingClientRect(),
          deck = document
            .querySelector(".command-deck")
            .getBoundingClientRect();
        return {
          width: innerWidth,
          bodyWidth: document.documentElement.scrollWidth,
          mainBottom: main.bottom,
          deckTop: deck.top,
          imageLoaded: [...document.images].every(
            (i) => i.complete && i.naturalWidth > 0,
          ),
        };
      });
      assert.ok(
        metrics.bodyWidth <= width + 1,
        `${layout} overflows at ${width}: ${JSON.stringify(metrics)}`,
      );
      assert.ok(
        metrics.mainBottom <= metrics.deckTop + 1,
        `${layout} overlaps command deck at ${width}: ${JSON.stringify(metrics)}`,
      );
      assert.equal(metrics.imageLoaded, true);
      const path = `verification/${layout}-${width}.png`;
      await page.screenshot({ path, fullPage: true });
      report.screenshots.push(path);
      report.scenarios.push({
        name: `${layout} fits ${width}x${height}, assets loaded, no deck overlap`,
        passed: true,
      });
    }
  }
  assert.deepEqual(errors, []);
  await context.close();
  report.passed = true;
} catch (error) {
  report.passed = false;
  report.error = error.stack;
  throw error;
} finally {
  writeFileSync(
    "verification/browser-report.json",
    JSON.stringify(report, null, 2),
  );
  await browser.close();
}
