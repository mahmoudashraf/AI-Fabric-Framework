import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { chromium } from "playwright";

const base = "https://alder-investor-demo.46.224.145.148.sslip.io";
if (process.env.ALDER_RECORD_LIVE !== "approved-staging-three-goals")
  throw new Error("Explicitly acknowledge three real staging AI goals. No automatic retries.");
if (!process.env.ALDER_ACCESS_CODE_FILE)
  throw new Error("A private access-code JSON file is required.");
const { accessCode } = JSON.parse(readFileSync(process.env.ALDER_ACCESS_CODE_FILE, "utf8"));
assert.ok(accessCode, "Private demo access code required");
const output = resolve(process.env.ALDER_RECORD_OUTPUT || "verification/video");
mkdirSync(output, { recursive: true });
const browser = await chromium.launch({ headless: true });
const context = await browser.newContext({
  viewport: { width: 1600, height: 1000 },
  recordVideo: { dir: output, size: { width: 1600, height: 1000 } },
});
const page = await context.newPage();
page.setDefaultTimeout(20000);
const started = Date.now();
const report = { base, recordedAt: new Date().toISOString(), realModel: true, chapters: [], goals: [], pageErrors: [] };
page.on("pageerror", error => report.pageErrors.push(error.message));
const pause = ms => page.waitForTimeout(ms);
async function caption(text) {
  report.chapters.push({ seconds: Math.round((Date.now() - started) / 1000), title: text });
  await page.evaluate(text => { document.getElementById("record-chapter").textContent = text; }, text);
}
async function click(locator) {
  await locator.scrollIntoViewIfNeeded();
  const box = await locator.boundingBox();
  assert.ok(box);
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2, { steps: 22 });
  await pause(450);
  await locator.click();
  await pause(650);
}
async function snapshot() { return page.evaluate(async () => (await fetch("/api/workspace")).json()); }
async function goal(query) {
  const input = page.getByRole("textbox", { name: "Ask your Smart Brain" });
  await click(input);
  await input.pressSequentially(query, { delay: 24 });
  await pause(900);
  const response = page.waitForResponse(r => r.url() === base + "/api/assistant/messages" && r.request().method() === "POST", { timeout: 190000 });
  const at = Date.now();
  await click(page.getByRole("button", { name: "Send request to Smart Brain" }));
  const r = await response, result = await r.json();
  report.goals.push({ query, httpStatus: r.status(), elapsedSeconds: (Date.now() - at) / 1000, message: result.message, application: result.application, readiness: result.readiness });
  writeFileSync(resolve(output, "live-report.json"), JSON.stringify(report, null, 2));
  assert.equal(r.status(), 200, result.error || "Real Brain request failed");
  assert.equal(result.message?.success, true, result.message?.answer || "Brain did not complete successfully");
  await pause(5000);
  return result;
}
try {
  await page.goto(base);
  await page.getByLabel("Demo access code").fill(accessCode);
  await page.getByRole("button", { name: "Open investor workspace" }).click();
  await page.getByRole("heading", { name: "Prepare our investor application" }).waitFor();
  await page.evaluate(() => document.fonts.ready);
  report.trimStartSeconds = (Date.now() - started) / 1000;
  await page.evaluate(() => {
    const style = document.createElement("style");
    style.textContent = `#record-cursor{position:fixed;width:28px;height:28px;border:2px solid #1cb5a3;background:#1cb5a326;border-radius:50%;pointer-events:none;z-index:10000;transform:translate(-50%,-50%);transition:width .12s,height .12s}#record-chapter{position:fixed;top:12px;left:50%;transform:translateX(-50%);max-width:650px;padding:10px 20px;background:#142c31;color:white;border:1px solid #437c7c;border-radius:6px;font:600 14px Inter,sans-serif;z-index:9999;pointer-events:none;box-shadow:0 4px 20px #0002}`;
    document.head.append(style);
    const cursor = document.createElement("div"); cursor.id = "record-cursor"; document.body.append(cursor);
    const title = document.createElement("div"); title.id = "record-chapter"; document.body.append(title);
    document.addEventListener("mousemove", e => { cursor.style.left = e.clientX + "px"; cursor.style.top = e.clientY + "px"; });
    document.addEventListener("mousedown", () => { cursor.style.width = "42px"; cursor.style.height = "42px"; });
    document.addEventListener("mouseup", () => { cursor.style.width = "28px"; cursor.style.height = "28px"; });
  });
  await caption("ALDER | An AI investor workspace, powered by a configured Smart Brain");
  await pause(6000);
  assert.equal((await snapshot()).readiness.readyCount, 4);
  await caption("1. Prepare the application using existing company records");
  const prepared = await goal("Use our existing company records to prepare the application draft. Show only what is missing in the application workspace.");
  assert.equal(prepared.application.prepared, true, "Preparation must really save the draft");
  await click(page.getByRole("button", { name: "Review saved activity" }));
  await page.getByText("Application draft prepared by AI from existing records", { exact: true }).waitFor();
  await pause(5000);
  await click(page.getByRole("button", { name: "Close panel" }));
  await page.screenshot({ path: resolve(output, "01-real-preparation.png") });
  await caption("2. Change a contact detail, then check the remaining work");
  const contact = await goal("Change the operations contact email to team@example.test, then check what is still missing.");
  assert.equal(contact.application.email, "team@example.test");
  await page.getByText("team@example.test", { exact: true }).waitFor();
  await page.screenshot({ path: resolve(output, "02-real-contact.png") });
  await caption("3. The question changes the workspace into a sourced comparison");
  const compared = await goal("Compare the onboarding and liquidity terms of the two funds using the approved guides, and open the comparison workspace.");
  assert.equal(compared.message.workspace?.layout, "comparison", "Real successful tool output must select the view");
  await page.getByRole("heading", { name: "Compare the details that matter" }).waitFor();
  await page.screenshot({ path: resolve(output, "03-real-comparison.png") });
  await click(page.getByRole("button", { name: "Open original guide" }).first());
  await pause(7000);
  await click(page.getByRole("button", { name: "Close panel" }));
  await caption("4. The investor supplies the document and confirms declarations");
  await click(page.getByRole("navigation").getByRole("button", { name: "Application", exact: true }));
  await page.getByLabel("Upload registry extract", { exact: true }).setInputFiles(resolve("examples/current-registry.txt"));
  await page.getByText("Current extract received for review.", { exact: false }).waitFor();
  await pause(4000);
  await click(page.getByRole("button", { name: "Read the declaration guidance" }));
  await pause(5000);
  await click(page.getByRole("button", { name: "Close panel" }));
  await click(page.getByLabel("I confirm the declarations are accurate", { exact: false }));
  await page.waitForFunction(() => !document.querySelector(".review-button")?.disabled);
  await pause(3000);
  await click(page.getByRole("button", { name: "Request review", exact: true }));
  await pause(5000);
  await click(page.getByRole("button", { name: "Confirm review request", exact: true }));
  await page.getByText("Review request recorded in this demo.", { exact: false }).waitFor();
  assert.equal((await snapshot()).application.status, "REVIEW_REQUESTED");
  await page.screenshot({ path: resolve(output, "04-real-review.png") });
  await caption("5. Original forms, sources and a goal canvas remain available");
  await click(page.getByRole("button", { name: "Full form", exact: true }));
  await pause(5000);
  await click(page.getByRole("navigation").getByRole("button", { name: "Documents", exact: true }));
  await pause(6000);
  await click(page.getByRole("navigation").getByRole("button", { name: "Canvas", exact: true }));
  await pause(7000);
  await page.screenshot({ path: resolve(output, "05-real-canvas.png") });
  await caption("Real Brain + authorized APIs + adaptive UI | Synthetic demonstration only");
  await pause(7000);
  assert.deepEqual(report.pageErrors, []);
  report.passed = true;
} catch (error) {
  report.passed = false;
  report.error = error.message;
  await page.screenshot({ path: resolve(output, "failure.png") }).catch(() => {});
  throw error;
} finally {
  report.durationSeconds = (Date.now() - started) / 1000;
  const video = page.video();
  await context.close();
  report.rawVideo = await video.path();
  writeFileSync(resolve(output, "live-report.json"), JSON.stringify(report, null, 2));
  await browser.close();
  console.log(JSON.stringify({ passed: report.passed, goals: report.goals.length, output, error: report.error }));
}
