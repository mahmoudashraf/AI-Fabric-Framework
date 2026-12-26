import assert from "node:assert/strict";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { chromium } from "playwright";
import { fields } from "../shared/application.mjs";
import { missingInformationCases } from "../tests/missing-information-cases.mjs";

if (process.env.VEGA_RECORD_LIVE !== "approved-python-three-goals")
  throw new Error("Enable only the three requested live recording goals; no automatic inference retries.");
const base = "https://vega.demos.loomai.pro";
const { accessCode } = JSON.parse(readFileSync(process.env.VEGA_ACCESS_CODE_FILE, "utf8"));
const output = resolve(process.env.VEGA_RECORD_OUTPUT || "verification/python-widescreen");
assert.equal(existsSync(output), false, "Preserve earlier recordings; choose a fresh output directory.");
mkdirSync(output, { recursive: true });
const browser = await chromium.launch();
const viewport = { width: 1920, height: 1008 };
const context = await browser.newContext({ viewport, recordVideo: { dir: output, size: viewport } });
const report = { at: new Date().toISOString(), base, realModel: true, viewport,
  chapters: [], goals: [], formSections: [], errors: [], originalSpeed: true };
let page, started;
const saveReport = () => writeFileSync(resolve(output, "live-report.json"), JSON.stringify(report, null, 2));
try {
  const admission = await context.request.post(base + "/api/session", {
    headers: { Origin: base }, data: { code: accessCode },
  });
  assert.equal(admission.status(), 200);
  const initial = await admission.json();
  assert.ok(process.env.VEGA_DEPLOYMENT_ID, 'Set VEGA_DEPLOYMENT_ID to the expected demo deployment');
  assert.equal(initial.brain.deploymentId, process.env.VEGA_DEPLOYMENT_ID);
  assert.equal(initial.readiness.fields.completed, 0);
  assert.equal(initial.python.configured, true);
  await context.addInitScript(() => {
    document.addEventListener("DOMContentLoaded", () => {
      const cursor = document.createElement("div");
      cursor.style.cssText = "position:fixed;left:-60px;top:-60px;width:30px;height:30px;border:2px solid #138bca;background:#138bca25;border-radius:50%;pointer-events:none;z-index:10000;transform:translate(-50%,-50%)";
      document.body.append(cursor);
      document.addEventListener("pointermove", event => {
        cursor.style.left = event.clientX + "px"; cursor.style.top = event.clientY + "px";
      });
      document.addEventListener("pointerdown", () => cursor.animate([
        { transform: "translate(-50%,-50%) scale(1)" },
        { transform: "translate(-50%,-50%) scale(1.8)" },
        { transform: "translate(-50%,-50%) scale(1)" },
      ], { duration: 500 }));
    }, { once: true });
  });
  started = Date.now();
  page = await context.newPage();
  page.setDefaultTimeout(20000);
  page.on("pageerror", error => report.errors.push(error.message));
  const pause = ms => page.waitForTimeout(ms);
  const snapshot = async () => {
    const response = await context.request.get(base + "/api/workspace");
    assert.equal(response.status(), 200); return response.json();
  };
  const chapter = title => report.chapters.push({ seconds: (Date.now() - started) / 1000, title });
  async function click(locator) {
    await locator.scrollIntoViewIfNeeded();
    const box = await locator.boundingBox(); assert.ok(box);
    await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2, { steps: 22 });
    await pause(350); await locator.click(); await pause(850);
  }
  await page.goto(base);
  await page.getByRole("heading", { name: "Corporate investor application" }).waitFor();
  await page.evaluate(() => document.fonts.ready);
  report.trimStartSeconds = (Date.now() - started) / 1000;
  chapter("Vega Investments | Same application. A separate autonomous Python AI experience.");
  await pause(4500);
  chapter("Start with empty forms: company, contacts, tax, ownership and investment.");
  for (const index of [0, 1, 2, 4]) {
    await click(page.locator(".form-tabs button").nth(index)); await pause(1700);
  }
  assert.equal((await snapshot()).readiness.fields.completed, 0);
  chapter("Open Python AI: LangGraph agent, shared application, independent conversation.");
  await click(page.getByRole("button", { name: "Try Python AI", exact: true }));
  await pause(3000);
  chapter("Upload two fictional PDFs. Uploading alone does not fill the forms.");
  const dialog = page.getByRole("dialog", { name: "Your Python AI experience" });
  const chooser = page.waitForEvent("filechooser");
  await click(dialog.getByRole("button", { name: "Attach document", exact: true }));
  await (await chooser).setFiles([
    resolve("public/examples/northfield-company-record.pdf"),
    resolve("public/examples/northfield-tax-ownership.pdf"),
  ]);
  await dialog.locator(".python-document").nth(1).waitFor();
  await page.waitForFunction(() => !document.querySelector('.python-conversation button[aria-label="Attach document"]')?.disabled);
  assert.equal((await snapshot()).readiness.fields.completed, 0);
  await pause(4000);
  const example = missingInformationCases[1], expected = { ...example.known };
  const captions = [
    "Ask naturally. The AI reads the documents, saves known facts and asks for missing decisions.",
    "Give only the commitment amount. Partial progress is saved; the remaining question stays open.",
    "Answer the final question. All 31 required fields are saved through real application APIs.",
  ];
  for (const [index, turn] of example.turns.entries()) {
    chapter(captions[index]);
    const input = dialog.getByRole("textbox", { name: "Message Python assistant", exact: true });
    await click(input); await input.pressSequentially(turn.query, { delay: 27 }); await pause(1200);
    const awaited = page.waitForResponse(response => response.url() === base + "/api/assistant/python/messages"
      && response.request().method() === "POST", { timeout: 190000 });
    await click(dialog.getByRole("button", { name: "Send to Python assistant", exact: true }));
    const response = await awaited, actual = await response.json();
    report.goals.push({ query: turn.query, status: response.status(), message: actual.message,
      application: actual.application, readiness: actual.readiness });
    saveReport();
    assert.equal(response.status(), 200, JSON.stringify(actual));
    assert.equal(actual.message.execution.mode, "AUTONOMOUS");
    assert.notEqual(actual.message.type, "ERROR", actual.message.answer);
    Object.assign(expected, turn.supplied);
    for (const [key, value] of Object.entries(expected)) assert.equal(actual.application[key], value, key);
    for (const key of turn.missing) assert.equal(actual.application[key], "", key);
    assert.equal(actual.readiness.fields.completed, 29 + index);
    assert.equal(actual.application.declarationsConfirmed, false);
    assert.equal(actual.application.status, "DRAFT");
    await page.waitForFunction(() => !document.querySelector('.python-conversation textarea')?.disabled);
    await pause(1100);
    const lastAnswer = dialog.locator(".message.assistant").last();
    await lastAnswer.evaluate(element => element.scrollIntoView({ block: "start", behavior: "smooth" }));
    await pause(10500);
    await page.screenshot({ path: resolve(output, `turn-${index + 1}.png`) });
    console.log(JSON.stringify({ turn: index + 1, saved: actual.readiness.fields.completed,
      state: actual.message.execution.state, modelCalls: actual.message.execution.modelCalls }));
  }
  chapter("Return to the original forms: these are saved values, not a generated preview.");
  await click(dialog.getByRole("button", { name: "Back to saved forms", exact: true }));
  const final = report.goals.at(-1).application;
  for (let index = 0; index < 5; index++) {
    await click(page.locator(".form-tabs button").nth(index));
    await page.locator(".form-title").evaluate(element => element.scrollIntoView({ block: "center", behavior: "smooth" }));
    await pause(2200);
    const inputs = page.locator(".fields-grid input, .fields-grid select"), names = [];
    for (const input of await inputs.all()) {
      const name = await input.getAttribute("name"), value = await input.inputValue(); names.push(name);
      if (["commitmentAmount", "ownershipPercent"].includes(name)) assert.equal(Number(value), Number(final[name]));
      else assert.equal(value, final[name], name);
    }
    await inputs.last().evaluate(element => element.scrollIntoView({ block: "center", behavior: "smooth" }));
    await pause(2400);
    report.formSections.push({ index, names, allValuesMatched: true });
  }
  assert.equal(report.formSections.flatMap(section => section.names).length, fields.length);
  chapter("Human control remains: declarations, compliance approval and submission are not AI tools.");
  await click(page.locator(".form-tabs button").last());
  await page.getByRole("checkbox").scrollIntoViewIfNeeded();
  assert.equal(await page.getByRole("checkbox").isChecked(), false);
  await pause(5500);
  chapter("Refresh the application. Saved fields and the separate Python conversation persist.");
  await page.reload(); await page.locator('[name="entity"]').waitFor(); await pause(2400);
  const restored = await snapshot();
  assert.equal(restored.readiness.fields.completed, 31);
  assert.equal(restored.messages.length, 0);
  assert.equal(restored.python.messages.length, 3);
  assert.equal(restored.application.declarationsConfirmed, false);
  for (const [key, value] of Object.entries(expected)) assert.equal(restored.application[key], value, key);
  await click(page.getByRole("button", { name: "Try Python AI", exact: true }));
  await page.getByRole("dialog").locator(".message.assistant").nth(2).waitFor();
  await pause(4500);
  chapter("31/31 saved. Real autonomous AI, real draft writes, your final review.");
  await click(page.getByRole("button", { name: "Back to saved forms", exact: true }));
  await click(page.locator(".form-tabs button").nth(4)); await pause(5000);
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1), false);
  assert.deepEqual(report.errors, []);
  report.passed = true;
} catch (error) {
  report.passed = false; report.error = error.message;
  if (page) await page.screenshot({ path: resolve(output, "failure.png") }).catch(() => {});
  throw error;
} finally {
  report.durationSeconds = started ? (Date.now() - started) / 1000 : 0;
  const video = page?.video(); await context.close();
  if (video) report.rawVideo = await video.path();
  saveReport(); await browser.close();
  console.log(JSON.stringify({ passed: report.passed, goals: report.goals.length, output, error: report.error }));
}
