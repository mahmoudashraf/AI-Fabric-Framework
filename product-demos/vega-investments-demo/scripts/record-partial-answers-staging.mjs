import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { chromium } from "playwright";
import { fields } from "../shared/application.mjs";
import { demoName } from "../shared/branding.mjs";
import { assertDocumentedFields } from "../tests/sample-document-expectations.mjs";

if (process.env.VEGA_RECORD_LIVE !== "approved-staging-three-goals")
  throw new Error("Three finite live goals must be explicitly enabled; no automatic inference retries.");
const base = "https://vega-investments-demo.46.224.145.148.sslip.io";
const { accessCode } = JSON.parse(readFileSync(process.env.VEGA_ACCESS_CODE_FILE, "utf8"));
const output = resolve(process.env.VEGA_RECORD_OUTPUT || "verification/partial-answers-video");
mkdirSync(output, { recursive: true });
const browser = await chromium.launch();
const context = await browser.newContext({
  viewport: { width: 430, height: 960 },
  recordVideo: { dir: output, size: { width: 430, height: 960 } },
});
const admission = await context.request.post(base + "/api/session", {
  headers: { Origin: base }, data: { code: accessCode },
});
assert.equal(admission.status(), 200);
assert.equal((await admission.json()).readiness.fields.completed, 0);
const ownCookie = (await context.cookies(base)).find(c => c.name === (process.env.VEGA_SESSION_COOKIE_NAME || "vega_session_v2"));
assert.ok(ownCookie);
const started = Date.now();
const report = { at: new Date().toISOString(), base, brand: demoName, realModel: true, viewport: { width: 430, height: 960 }, chapters: [], goals: [], formSections: [], errors: [] };
await context.addInitScript(() => {
  document.addEventListener("DOMContentLoaded", () => {
    const style = document.createElement("style");
    style.textContent = "html{scroll-padding-top:84px}#record-cursor{position:fixed;left:-50px;top:-50px;width:30px;height:30px;border:2px solid #119d85;background:#119d8522;border-radius:50%;pointer-events:none;z-index:10000;transform:translate(-50%,-50%);transition:width .12s,height .12s}#record-chapter{position:fixed;top:10px;left:12px;right:12px;padding:10px 13px;background:#173e32;color:#fff;border-radius:5px;font:600 14px/1.5 system-ui,sans-serif;z-index:9999;pointer-events:none;box-shadow:0 3px 12px #0002}#record-chapter:empty{display:none}";
    document.head.append(style);
    const cursor = document.createElement("div"); cursor.id = "record-cursor";
    const title = document.createElement("div"); title.id = "record-chapter";
    document.body.append(cursor, title);
    document.addEventListener("mousemove", e => { cursor.style.left = e.clientX + "px"; cursor.style.top = e.clientY + "px"; });
    document.addEventListener("mousedown", () => { cursor.style.width = "44px"; cursor.style.height = "44px"; });
    document.addEventListener("mouseup", () => { cursor.style.width = "30px"; cursor.style.height = "30px"; });
  }, { once: true });
});
const page = await context.newPage();
page.setDefaultTimeout(20000);
page.on("pageerror", error => report.errors.push(error.message));
const pause = ms => page.waitForTimeout(ms);
const snapshot = () => page.evaluate(async () => (await fetch("/api/workspace")).json());
async function caption(title) {
  report.chapters.push({ seconds: (Date.now() - started) / 1000, title });
  await page.evaluate(text => { document.getElementById("record-chapter").textContent = text; }, title);
}
async function reveal(locator) {
  await locator.evaluate(el => el.scrollIntoView({ block: "center", behavior: "smooth" }));
  await pause(800);
}
async function click(locator) {
  await locator.scrollIntoViewIfNeeded();
  const box = await locator.boundingBox(); assert.ok(box);
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2, { steps: 18 });
  await pause(250); await locator.click(); await pause(650);
}
async function goal(query, missing, count) {
  const input = page.getByRole("textbox", { name: "Message your application assistant" });
  await click(input); await input.pressSequentially(query, { delay: 40 }); await pause(1000);
  const awaited = page.waitForResponse(r => r.url() === base + "/api/assistant/messages" && r.request().method() === "POST", { timeout: 190000 });
  const at = Date.now();
  await click(page.getByRole("button", { name: "Send message", exact: true }));
  const response = await awaited, actual = await response.json();
  report.goals.push({ query, http: response.status(), seconds: (Date.now() - at) / 1000, message: actual.message, application: actual.application, readiness: actual.readiness });
  writeFileSync(resolve(output, "live-report.json"), JSON.stringify(report, null, 2));
  assert.equal(response.status(), 200);
  assert.equal(actual.message.execution?.mode, "AUTONOMOUS");
  assert.notEqual(actual.message.type, "ERROR", actual.message.answer);
  assert.equal(actual.readiness.fields.completed, count);
  assert.deepEqual(actual.readiness.missingFields.map(f => f.name).sort(), [...missing].sort());
  assertDocumentedFields(actual.application);
  assert.equal(actual.readiness.complianceApproved, false);
  assert.equal(actual.readiness.investmentSubmitted, false);
  await page.waitForFunction(() => { const m = document.querySelector(".messages"); return m && m.scrollHeight - m.clientHeight - m.scrollTop < 2; });
  await page.locator(".conversation").evaluate(el => el.scrollIntoView({ block: "start", behavior: "smooth" }));
  await pause(9000);
  await page.screenshot({ path: resolve(output, `goal-${report.goals.length}.png`), fullPage: true });
  if (process.env.VEGA_RECORD_SESSION_FILE) {
    const workspace = await snapshot();
    writeFileSync(process.env.VEGA_RECORD_SESSION_FILE, JSON.stringify({
      cookie: `${ownCookie.name}=${ownCookie.value}`, sessionId: ownCookie.value,
      applicationId: workspace.application.id, conversationId: actual.message.conversationId,
    }), { mode: 0o600 });
  }
  console.log(JSON.stringify({ goal: report.goals.length, fields: actual.readiness.fields, answer: actual.message.answer }));
  return actual;
}
try {
  await page.goto(base);
  await page.getByRole("heading", { name: "Corporate investor application" }).waitFor();
  assert.ok((await page.title()).startsWith(demoName));
  await page.evaluate(() => document.fonts.ready);
  report.trimStartSeconds = (Date.now() - started) / 1000;
  await caption("Vega Investments - independent LoomAI concept demo"); await pause(4000);
  await caption("1. Start with empty application forms"); await pause(4000);
  assert.equal((await snapshot()).readiness.fields.completed, 0);
  for (const index of [0, 1, 4]) {
    await click(page.locator(".form-tabs button").nth(index));
    await reveal(page.locator(".form-title")); await pause(2500);
  }
  await caption("2. Switch to AI and upload company records");
  await click(page.getByRole("button", { name: "Activate AI experience", exact: true }));
  await reveal(page.getByRole("button", { name: "Upload documents", exact: false }));
  const chooser = page.waitForEvent("filechooser");
  await click(page.getByRole("button", { name: "Upload documents", exact: false }));
  await (await chooser).setFiles([resolve("public/examples/northfield-company-record.pdf"), resolve("public/examples/northfield-tax-ownership.pdf")]);
  await page.locator(".document-row").nth(1).waitFor();
  assert.equal((await snapshot()).readiness.fields.completed, 0);
  await pause(4500);
  await caption("3. The AI identifies what the records do not contain");
  const first = await goal("Please complete and save my application draft using my uploaded records. Ask me for anything you still need.", ["commitmentAmount", "distributionPreference"], 29);
  assert.equal(first.application.commitmentAmount, "");
  assert.equal(first.application.distributionPreference, "");
  await caption("4. Give just the amount - the AI saves partial progress");
  const partial = await goal("The proposed commitment is GBP 180,000.", ["distributionPreference"], 30);
  assert.equal(Number(partial.application.commitmentAmount), 180000);
  assert.equal(partial.application.distributionPreference, "");
  await caption("5. Answer the remaining question in natural language");
  const final = await goal("Please pay the income out rather than reinvesting it.", [], 31);
  assert.equal(Number(final.application.commitmentAmount), 180000);
  assert.equal(final.application.distributionPreference, "Distribute income");
  assert.equal(final.message.execution.state, "COMPLETE");
  await caption("6. Return to the original forms - the values are saved");
  await click(page.getByRole("button", { name: /Return to forms/ }));
  for (let index = 0; index < 5; index++) {
    await click(page.locator(".form-tabs button").nth(index));
    await reveal(page.locator(".form-title")); await pause(1800);
    const inputs = page.locator(".fields-grid input, .fields-grid select");
    const names = [];
    for (const element of await inputs.all()) {
      const name = await element.getAttribute("name"); names.push(name);
      const actual = await element.inputValue();
      if (["commitmentAmount", "ownershipPercent"].includes(name)) assert.equal(Number(actual), Number(final.application[name]));
      else assert.equal(actual, final.application[name]);
    }
    for (const position of [...new Set([0, Math.floor(names.length / 2), names.length - 1])]) { await reveal(inputs.nth(position)); await pause(2200); }
    report.formSections.push({ index, names, allValuesMatched: true });
  }
  assert.equal(report.formSections.flatMap(s => s.names).length, fields.length);
  await caption("7. Final declarations remain the applicant's choice");
  await click(page.locator(".form-tabs button").last());
  await reveal(page.getByRole("checkbox"));
  assert.equal(await page.getByRole("checkbox").isChecked(), false);
  await pause(5000);
  await caption("8. Refresh: all 31 required values and chat history remain");
  await page.reload();
  await page.locator('[name="entity"]').waitFor();
  await caption("8. Refresh: all 31 required values and chat history remain");
  await click(page.locator(".form-tabs button").nth(4));
  await reveal(page.locator('[name="commitmentAmount"]')); await pause(4000);
  assert.equal(Number(await page.locator('[name="commitmentAmount"]').inputValue()), 180000);
  assert.equal(await page.locator('[name="distributionPreference"]').inputValue(), "Distribute income");
  const restored = await snapshot();
  assert.equal(restored.readiness.fields.completed, 31);
  assert.equal(restored.messages.length, 3);
  assertDocumentedFields(restored.application);
  await click(page.getByRole("button", { name: "Activate AI experience", exact: true }));
  await page.locator(".message.assistant").nth(2).waitFor();
  await page.locator(".conversation").evaluate(el => el.scrollIntoView({ block: "start", behavior: "smooth" }));
  await pause(2500);
  await caption("31/31 saved. Real AI, real draft writes, your final review.");
  await pause(6500);
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1), false);
  assert.deepEqual(report.errors, []);
  report.passed = true;
} catch (error) {
  report.passed = false; report.error = error.message;
  await page.screenshot({ path: resolve(output, "failure.png"), fullPage: true }).catch(() => {});
  throw error;
} finally {
  report.durationSeconds = (Date.now() - started) / 1000;
  const video = page.video(); await context.close(); report.rawVideo = await video.path();
  writeFileSync(resolve(output, "live-report.json"), JSON.stringify(report, null, 2));
  await browser.close();
  console.log(JSON.stringify({ passed: report.passed, goals: report.goals.length, output, error: report.error }));
}
