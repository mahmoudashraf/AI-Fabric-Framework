import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { chromium } from "playwright";
import { assertDocumentedFields } from "../tests/sample-document-expectations.mjs";

const base = "https://alder-investor-demo.46.224.145.148.sslip.io";
if (process.env.ALDER_RECORD_LIVE !== "approved-staging-two-goals")
  throw new Error(
    "Explicitly acknowledge two real staging goals. This script never retries inference automatically.",
  );
const { accessCode } = JSON.parse(
  readFileSync(process.env.ALDER_ACCESS_CODE_FILE, "utf8"),
);
const output = resolve(
  process.env.ALDER_RECORD_OUTPUT || "verification/forms-live-video",
);
mkdirSync(output, { recursive: true });
const browser = await chromium.launch();
const context = await browser.newContext({
  viewport: { width: 1600, height: 1000 },
  recordVideo: { dir: output, size: { width: 1600, height: 1000 } },
});
const page = await context.newPage();
page.setDefaultTimeout(20000);
const started = Date.now(),
  report = {
    base,
    at: new Date().toISOString(),
    realModel: true,
    chapters: [],
    goals: [],
    errors: [],
  };
page.on("pageerror", (e) => report.errors.push(e.message));
const pause = (ms) => page.waitForTimeout(ms);
const snapshot = () =>
  page.evaluate(async () => (await fetch("/api/workspace")).json());
async function click(locator) {
  await locator.scrollIntoViewIfNeeded();
  const box = await locator.boundingBox();
  assert.ok(box);
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2, {
    steps: 20,
  });
  await pause(300);
  await locator.click();
  await pause(500);
}
async function caption(title) {
  report.chapters.push({ seconds: (Date.now() - started) / 1000, title });
  await page.evaluate(
    (text) => (document.getElementById("record-chapter").textContent = text),
    title,
  );
}
async function observeGoal(trigger) {
  const awaited = page.waitForResponse(
    (r) =>
      r.url() === base + "/api/assistant/messages" &&
      r.request().method() === "POST",
    { timeout: 190000 },
  );
  const at = Date.now();
  await trigger();
  const response = await awaited,
    data = await response.json();
  report.goals.push({
    http: response.status(),
    elapsed: (Date.now() - at) / 1000,
    message: data.message,
    application: data.application,
    readiness: data.readiness,
  });
  if (process.env.ALDER_RECORD_SESSION_FILE) {
    const cookie = (await context.cookies()).find(
      (c) => c.name === "alder_session_v2",
    );
    if (
      !cookie ||
      !process.env.ALDER_RECORD_SESSION_FILE.includes("/.codex/private/")
    )
      throw new Error("Private owned-session output required");
    writeFileSync(
      process.env.ALDER_RECORD_SESSION_FILE,
      JSON.stringify({
        sessionId: cookie.value,
        cookie: `${cookie.name}=${cookie.value}`,
        applicationId: data.application.id,
        conversationId: data.message.conversationId,
      }),
      { mode: 0o600 },
    );
  }
  writeFileSync(
    resolve(output, "live-report.json"),
    JSON.stringify(report, null, 2),
  );
  assert.equal(response.status(), 200, data.error || "Brain request failed");
  assert.equal(
    data.message.execution?.mode,
    "AUTONOMOUS",
    "Actual response must confirm Framework autonomy",
  );
  assert.notEqual(
    data.message.type,
    "ERROR",
    data.message.answer || "The workflow returned an error",
  );
  await pause(6500);
  return data;
}
try {
  await page.goto(base);
  await page.getByLabel("Demo access code").fill(accessCode);
  await page
    .getByRole("button", { name: "Open application", exact: true })
    .click();
  await page
    .getByRole("heading", { name: "Corporate investor application" })
    .waitFor();
  await page.evaluate(() => document.fonts.ready);
  report.trimStartSeconds = (Date.now() - started) / 1000;
  const installRecordingOverlay = function installRecordingOverlay() {
    if (!document.body) {
      document.addEventListener("DOMContentLoaded", installRecordingOverlay, {
        once: true,
      });
      return;
    }
    const style = document.createElement("style");
    style.textContent =
      "#record-cursor{position:fixed;width:30px;height:30px;border:2px solid #119d85;background:#119d8522;border-radius:50%;pointer-events:none;z-index:10000;transform:translate(-50%,-50%);transition:width .12s,height .12s}#record-chapter{position:fixed;top:15px;left:50%;transform:translateX(-50%);max-width:690px;padding:10px 18px;background:#173e32;color:#fff;border-radius:5px;font:550 14px Inter,sans-serif;z-index:9999;pointer-events:none;box-shadow:0 3px 12px #0002}";
    document.head.append(style);
    style.textContent += "#record-chapter:empty{display:none}";
    const cursor = document.createElement("div");
    cursor.id = "record-cursor";
    document.body.append(cursor);
    const title = document.createElement("div");
    title.id = "record-chapter";
    document.body.append(title);
    document.addEventListener("mousemove", (e) => {
      cursor.style.left = e.clientX + "px";
      cursor.style.top = e.clientY + "px";
    });
    document.addEventListener("mousedown", () => {
      cursor.style.width = "44px";
      cursor.style.height = "44px";
    });
    document.addEventListener("mouseup", () => {
      cursor.style.width = "30px";
      cursor.style.height = "30px";
    });
  };
  await context.addInitScript(installRecordingOverlay);
  await page.evaluate(installRecordingOverlay);
  assert.equal((await snapshot()).readiness.fields.completed, 0);
  await caption(
    "1. A familiar portal: six tabs and an empty corporate application",
  );
  await pause(4500);
  for (const index of [1, 2, 3, 4, 0]) {
    await click(page.locator(".form-tabs button").nth(index));
    await pause(2200);
  }
  await page.screenshot({
    path: resolve(output, "01-empty-forms.png"),
    fullPage: true,
  });
  await caption(
    "2. Activate the AI experience, without losing the original forms",
  );
  await click(
    page.getByRole("button", { name: "Activate AI experience", exact: true }),
  );
  await pause(3000);
  await caption(
    "3. Upload real sample PDFs; preparation alone does not fill fields",
  );
  await click(page.getByRole("button", { name: "Add sample documents" }));
  await page.locator(".document-row").nth(1).waitFor();
  await pause(4000);
  assert.equal((await snapshot()).readiness.fields.completed, 0);
  await page.screenshot({
    path: resolve(output, "02-documents.png"),
    fullPage: true,
  });
  await caption(
    "4. The configured Smart Brain reads, saves and checks the draft",
  );
  const first = await observeGoal(() =>
    click(
      page.getByRole("button", {
        name: "Complete my application from these documents",
      }),
    ),
  );
  assert.equal(
    first.readiness.fields.completed,
    29,
    "Known fields must really be saved; missing decisions must not be invented",
  );
  assert.equal(first.application.commitmentAmount, "");
  assert.equal(first.application.distributionPreference, "");
  assert.equal(first.application.declarationsConfirmed, false);
  assertDocumentedFields(first.application);
  await page.screenshot({
    path: resolve(output, "03-real-missing-question.png"),
    fullPage: true,
  });
  await caption("5. Answer the missing decisions in ordinary language");
  const input = page.getByRole("textbox", {
    name: "Message your application assistant",
  });
  await click(input);
  await input.pressSequentially("Use GBP 250,000 and reinvest the income.", {
    delay: 45,
  });
  await pause(800);
  const completed = await observeGoal(() =>
    click(page.getByRole("button", { name: "Send message", exact: true })),
  );
  assert.equal(completed.readiness.fields.completed, 31);
  assert.equal(Number(completed.application.commitmentAmount), 250000);
  assert.equal(completed.application.distributionPreference, "Reinvest income");
  assert.equal(completed.application.declarationsConfirmed, false);
  assert.equal(completed.readiness.investmentSubmitted, false);
  assertDocumentedFields(completed.application);
  await page.screenshot({
    path: resolve(output, "04-real-completed-draft.png"),
    fullPage: true,
  });
  await caption("6. Return to the same forms: the actual fields are saved");
  await click(page.getByRole("button", { name: /Return to forms/ }));
  for (const index of [0, 1, 2, 3, 4]) {
    await click(page.locator(".form-tabs button").nth(index));
    await pause(3000);
  }
  await page.screenshot({
    path: resolve(output, "05-populated-forms.png"),
    fullPage: true,
  });
  await caption("7. Review and edit normally; your changes survive a refresh");
  await click(page.locator(".form-tabs button").nth(1));
  await page.locator('[name="email"]').fill("operations@example.test");
  await click(page.getByRole("button", { name: "Save section", exact: true }));
  await page.waitForFunction(
    async () =>
      (await (await fetch("/api/workspace")).json()).application.email ===
      "operations@example.test",
  );
  await pause(3000);
  await page.reload();
  await page.locator('[name="entity"]').waitFor();
  await click(page.locator(".form-tabs button").nth(1));
  assert.equal(
    await page.locator('[name="email"]').inputValue(),
    "operations@example.test",
  );
  await pause(3500);
  await caption("8. Final declarations stay with the user, not the AI");
  await click(page.locator(".form-tabs button").last());
  assert.equal(await page.getByRole("checkbox").isChecked(), false);
  await click(page.getByRole("checkbox"));
  await click(
    page.getByRole("button", { name: "Request demo review", exact: true }),
  );
  await pause(4000);
  await click(
    page.getByRole("dialog").getByRole("button", { name: "Confirm request" }),
  );
  await page
    .getByRole("button", { name: "Review requested", exact: true })
    .waitFor();
  const final = await snapshot();
  assert.equal(final.application.status, "REVIEW_REQUESTED");
  assert.equal(final.readiness.investmentSubmitted, false);
  assert.equal(final.readiness.complianceApproved, false);
  await page.screenshot({
    path: resolve(output, "06-manual-final-check.png"),
    fullPage: true,
  });
  await pause(6500);
  assert.deepEqual(report.errors, []);
  report.passed = true;
} catch (error) {
  report.passed = false;
  report.error = error.message;
  await page
    .screenshot({ path: resolve(output, "failure.png"), fullPage: true })
    .catch(() => {});
  throw error;
} finally {
  report.durationSeconds = (Date.now() - started) / 1000;
  const video = page.video();
  await context.close();
  report.rawVideo = await video.path();
  writeFileSync(
    resolve(output, "live-report.json"),
    JSON.stringify(report, null, 2),
  );
  await browser.close();
  console.log(
    JSON.stringify({
      passed: report.passed,
      goals: report.goals.length,
      output,
      error: report.error,
    }),
  );
}
