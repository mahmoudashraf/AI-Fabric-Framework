import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { chromium } from "playwright";
import { assistantGoalInstructions, assistantPrompts } from "../brain/configuration.mjs";

const brainId = "dep-9258e18b", targetId = "dtp-coolify-staging-behavior";
const session = JSON.parse(readFileSync(process.env.VEGA_PLATFORM_SESSION_FILE, "utf8"));
assert.equal(session.origin, "https://loomai-platform-ui.46.224.145.148.sslip.io");
assert.equal(session.base, "https://loomai-platform-backend.46.224.145.148.sslip.io");
const expected = JSON.parse(readFileSync(process.env.VEGA_PUBLISHED_CONFIGURATION_FILE, "utf8"));
const version = JSON.parse(readFileSync(process.env.VEGA_PUBLISHED_VERSION_FILE, "utf8"));
const output = resolve(process.env.VEGA_CONFIG_RECORD_OUTPUT || "verification/vega-brain-configuration");
const rehearsal = process.env.VEGA_CONFIG_REHEARSAL === "true";
mkdirSync(output, { recursive: true });
async function get(path) {
  const r = await fetch(session.base + path, { headers: { Cookie: session.cookie, Origin: session.origin }, signal: AbortSignal.timeout(30000) });
  assert.equal(r.status, 200, path); return r.json();
}
async function assertPublishedMirror() {
  const releases = await get(`/api/deployments/${brainId}/releases`);
  const applied = releases.find(r => r.id === process.env.VEGA_APPLIED_RELEASE_ID);
  assert.equal(applied?.status, "APPLIED_VERIFIED");
  assert.equal(applied.verificationStatus, "PASSED");
  assert.equal(applied.deploymentVersionId, version.id);
  const draft = await get(`/api/deployments/${brainId}/draft`);
  for (const key of Object.keys(expected)) assert.deepEqual(draft[key], expected[key], key);
  return { draftId: draft.id, version: version.id, label: version.versionLabel, release: applied.id, configHash: version.configHash, verified: true };
}
const before = await assertPublishedMirror();
assert.equal((await get("/api/deployments")).find(d => d.id === brainId)?.name, "Vega Investments");
const browser = await chromium.launch();
const context = await browser.newContext({ viewport: { width: 1280, height: 960 }, ...(!rehearsal && { recordVideo: { dir: output, size: { width: 1280, height: 960 } } }) });
await context.addCookies(session.cookie.split("; ").map(item => {
  const split = item.indexOf("=");
  return { name: item.slice(0, split), value: item.slice(split + 1), domain: new URL(session.base).hostname, path: "/", secure: true, httpOnly: true, sameSite: "Lax" };
}));
await context.addInitScript(() => {
  document.addEventListener("DOMContentLoaded", () => {
    const style = document.createElement("style");
    style.textContent = "#record-cursor{position:fixed;left:-50px;top:-50px;width:30px;height:30px;border:2px solid #119d85;background:#119d8522;border-radius:50%;pointer-events:none;z-index:10000;transform:translate(-50%,-50%)}#record-chapter{position:fixed;top:9px;left:50%;transform:translateX(-50%);width:max-content;max-width:760px;padding:10px 16px;background:#173e32;color:white;border-radius:5px;font:600 14px/1.5 system-ui,sans-serif;z-index:9999;pointer-events:none;box-shadow:0 3px 12px #0002}#record-chapter:empty{display:none}";
    document.head.append(style);
    const cursor = document.createElement("div"); cursor.id = "record-cursor";
    const caption = document.createElement("div"); caption.id = "record-chapter";
    document.body.append(cursor, caption);
    document.addEventListener("mousemove", e => { cursor.style.left = e.clientX + "px"; cursor.style.top = e.clientY + "px"; });
  }, { once: true });
});
const page = await context.newPage(), started = Date.now();
page.setDefaultTimeout(25000);
const report = { at: new Date().toISOString(), brand: "Vega Investments", rehearsal, viewport: { width: 1280, height: 960 }, realConsole: true, readOnlyTour: true, brainId, targetId, applied: before, chapters: [], assertions: [], apiMutations: [], errors: [] };
page.on("pageerror", e => report.errors.push(e.message));
page.on("request", r => { if (r.url().startsWith(session.base + "/api/") && !["GET", "HEAD", "OPTIONS"].includes(r.method())) report.apiMutations.push({ method: r.method(), path: new URL(r.url()).pathname }); });
const pause = ms => page.waitForTimeout(rehearsal ? Math.min(ms, 150) : ms);
async function caption(title) {
  report.chapters.push({ seconds: (Date.now() - started) / 1000, title });
  await page.evaluate(text => { document.getElementById("record-chapter").textContent = text; }, title);
  console.log(JSON.stringify({ chapter: title, rehearsal }));
}
async function click(locator) {
  await locator.scrollIntoViewIfNeeded(); const b = await locator.boundingBox(); assert.ok(b);
  await page.mouse.move(b.x + b.width / 2, b.y + b.height / 2, { steps: 18 }); await pause(300); await locator.click(); await pause(650);
}
async function open(section, heading) {
  await page.goto(`${session.origin}/smart-brains/${brainId}${section ? "/" + section : ""}?targetProfileId=${targetId}`);
  await page.waitForLoadState("networkidle");
  await page.getByText(heading, { exact: true }).first().waitFor();
  const close = page.getByRole("button", { name: "Close assistant", exact: true });
  if (await close.isVisible().catch(() => false)) await click(close);
  await page.waitForLoadState("networkidle");
  await page.getByRole("heading", { name: heading, exact: true }).waitFor();
  await pause(1000);
}
async function choose(label, name) {
  await click(page.getByRole("combobox", { name: new RegExp(`^${label}(?:\\s|$)`) }));
  await click(page.getByRole("option", { name, exact: true }));
}
async function show(locator, seconds = 5) {
  await locator.scrollIntoViewIfNeeded(); await pause(seconds * 1000);
}
try {
  await open("", "Your AI, connected to your business");
  report.trimStartSeconds = (Date.now() - started) / 1000;
  await caption("Vega Investments: the real configured Brain, dep-9258e18b"); await pause(5000);
  await caption("Vega Investments: renamed configuration, same Brain ID and release history"); await pause(4500);
  await open("updates", "Updates");
  await caption(`1. Staging runs verified published version ${version.versionLabel}`); await pause(6000);
  assert.ok((await page.locator("main").innerText()).includes(version.versionLabel));
  await open("models", "AI models");
  assert.equal(await page.getByRole("textbox", { name: "OpenAI LLM model", exact: true }).inputValue(), expected.providerConfig.openaiModel);
  await caption("2. The configured model is GPT-5.4; no hidden provider loop"); await pause(5500);
  await open("responses/execution", "How your AI answers");
  assert.equal(await page.getByRole("button", { name: "Autonomous", exact: true }).getAttribute("aria-pressed"), "true");
  await caption("3. Autonomous conversation handling is enabled on this Brain"); await pause(5000);
  const limits = page.getByRole("button", { name: "Advanced execution limits", exact: true });
  if (await limits.getAttribute("aria-expanded") !== "true") await click(limits);
  await caption("4. The framework enforces configured time, action and repair limits");
  await show(page.getByRole("spinbutton", { name: "Repairs per segment", exact: true }), 6);
  const instructions = page.getByRole("textbox", { name: "Additional workflow instructions", exact: true });
  assert.equal(await instructions.inputValue(), assistantGoalInstructions);
  await caption("5. Generic workflow guidance - no missing-field question checklist"); await show(instructions, 10);
  report.assertions.push("Autonomy enabled and generic workflow instructions match the published configuration");
  await open("capabilities/actions", "Action configuration");
  await caption("6. Five real capabilities: four READ actions and one draft WRITE"); await pause(6000);
  await choose("Action", "vega_read_documents");
  await caption("7. The model can read the authenticated applicant's uploaded records");
  assert.equal(await page.getByRole("textbox", { name: "Description", exact: true }).inputValue(), expected.actionsConfig.actions.find(a => a.name === "vega_read_documents").description);
  await show(page.getByRole("textbox", { name: "Description", exact: true }), 6);
  await choose("Action", "vega_update_application");
  await caption("8. Draft writes use declared inputs, not values hidden in prompts"); await pause(4500);
  await click(page.getByRole("button", { name: "Access & confirmation", exact: true }));
  await show(page.getByRole("combobox", { name: /Access mode/ }), 6);
  assert.equal(await page.getByRole("checkbox", { name: "Allow anonymous access", exact: true }).isChecked(), false);
  await click(page.getByRole("button", { name: "Input parameters (32)", exact: true }));
  await show(page.getByRole("textbox", { name: /Parameter name/ }).first(), 6);
  report.assertions.push("Real document READ and partial-draft WRITE definitions inspected without editing");
  await open("responses/instructions", "How your AI answers");
  await caption("9. Published system prompt supplies business guidance to autonomy");
  assert.equal(await page.getByRole("textbox", { name: "System Prompt", exact: true }).inputValue(), assistantPrompts.systemPrompt);
  await show(page.getByRole("textbox", { name: "System Prompt", exact: true }), 10);
  await choose("Instruction set", "Action Selection Prompt");
  assert.equal(await page.getByRole("textbox", { name: "Action Selection Prompt", exact: true }).inputValue(), assistantPrompts.actionSelectionPrompt);
  await caption("10. Standard-mode action prompt; autonomy uses the workflow guidance shown"); await pause(8500);
  await choose("Instruction set", "Clarification Prompt");
  assert.equal(await page.getByRole("textbox", { name: "Clarification Prompt", exact: true }).inputValue(), assistantPrompts.clarificationPrompt);
  await caption("11. Standard-mode clarification prompt: generic guidance, not a checklist"); await pause(8500);
  await choose("Instruction set", "Answer Generation Prompt");
  assert.equal(await page.getByRole("textbox", { name: "Answer Generation Prompt", exact: true }).inputValue(), assistantPrompts.answerGenerationPrompt);
  await caption("12. Published answer policy also reaches the autonomous planner"); await pause(8500);
  const after = await assertPublishedMirror(); assert.deepEqual(after, before);
  report.unexpectedMutations = report.apiMutations.filter(request => !(
    request.method === "PUT" && request.path === "/api/platform/preferences"
    || request.method === "POST" && request.path === "/api/configuration-assistant/sessions"
  ));
  assert.deepEqual(report.unexpectedMutations, []); assert.deepEqual(report.errors, []);
  report.assertions.push("All displayed prompts match the published version; draft unchanged; only UI preference and empty assistant-session bootstrap requests permitted");
  await caption("Real Console configuration. Same Brain. No edits, no scripted AI answers."); await pause(5000);
  report.passed = true;
} catch (error) {
  report.passed = false; report.error = error.message;
  await page.screenshot({ path: resolve(output, "failure.png"), fullPage: true }).catch(() => {});
  throw error;
} finally {
  report.durationSeconds = (Date.now() - started) / 1000;
  const video = page.video(); await context.close(); report.rawVideo = video ? await video.path() : null;
  writeFileSync(resolve(output, "live-report.json"), JSON.stringify(report, null, 2));
  await browser.close(); console.log(JSON.stringify({ passed: report.passed, output, error: report.error }));
}
