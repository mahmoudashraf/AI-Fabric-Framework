import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";

const base = "https://alder-investor-demo.46.224.145.148.sslip.io";
if (!process.env.ALDER_ACCESS_CODE_FILE) throw new Error("Private access-code file required");
const { accessCode } = JSON.parse(readFileSync(process.env.ALDER_ACCESS_CODE_FILE, "utf8"));
const browser = await chromium.launch({ headless: true });
const report = { base, realModel: false, tests: [] };
mkdirSync("verification/hosted", { recursive: true });
const contexts = [];
try {
  const sessions = [];
  for (let i = 0; i < 2; i++) {
    const context = await browser.newContext(); contexts.push(context);
    const response = await context.request.post(base + "/api/session", { headers: { Origin: base }, data: { code: accessCode } });
    assert.equal(response.status(), 200);
    sessions.push({ context, state: await response.json() });
  }
  const [a, b] = sessions;
  const upload = await a.context.request.post(base + "/api/uploads/registry", { headers: { Origin: base, "X-CSRF-Token": a.state.csrf, "X-File-Name": "isolation-check.txt", "Content-Type": "text/plain" }, data: Buffer.from("Synthetic owner-isolation canary; no private customer data.") });
  assert.equal(upload.status(), 201);
  const file = (await upload.json()).upload;
  assert.equal((await a.context.request.get(base + "/api/uploads/" + file.id)).status(), 200);
  assert.equal((await b.context.request.get(base + "/api/uploads/" + file.id)).status(), 404);
  assert.equal((await b.context.request.get(base + "/api/workspace")).status(), 200);
  assert.equal((await (await b.context.request.get(base + "/api/workspace")).json()).uploads.length, 0);
  report.tests.push("Known owner can read uploaded file; different active session receives 404 and sees no upload");
  assert.equal((await b.context.request.patch(base + "/api/application/contact", { headers: { Origin: base }, data: { email: "denied@example.test" } })).status(), 403);
  assert.equal((await b.context.request.patch(base + "/api/application/contact", { headers: { Origin: "https://example.invalid", "X-CSRF-Token": b.state.csrf }, data: { email: "denied@example.test" } })).status(), 403);
  assert.equal((await b.context.request.post(base + "/api/internal/actions/execute", { data: { actionId: "alder_prepare_application", params: {} } })).status(), 403);
  report.tests.push("Missing CSRF, foreign Origin and unauthenticated internal tool call rejected");
  const page = await a.context.newPage(), errors = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.goto(base);
  await page.getByLabel("Demo access code").fill(accessCode);
  await page.getByRole("button", { name: "Open investor workspace" }).click();
  await page.getByRole("heading", { name: "Prepare our investor application" }).waitFor();
  for (const [width, height] of [[1600, 1000], [390, 844]]) {
    await page.setViewportSize({ width, height });
    for (const name of ["Application", "Compare", "Documents", "Canvas"]) {
      await page.getByRole("navigation").getByRole("button", { name, exact: true }).click();
      await page.evaluate(() => document.fonts.ready);
      await page.waitForTimeout(300);
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1), false, `${name} horizontal overflow at ${width}`);
      assert.equal(await page.evaluate(() => [...document.images].some(i => !i.complete || i.naturalWidth === 0)), false);
      await page.screenshot({ path: `verification/hosted/${name.toLowerCase()}-${width}.png` });
    }
  }
  assert.deepEqual(errors, []);
  report.tests.push("All four working views render on hosted desktop/mobile without page errors, missing images or horizontal overflow");
  const reset = await a.context.request.post(base + "/api/application/reset", {
    headers: { Origin: base, "X-CSRF-Token": a.state.csrf }, data: { confirmed: true },
  });
  assert.equal(reset.status(), 200);
  const clean = await reset.json();
  assert.equal(clean.readiness.readyCount, 4);
  assert.equal(clean.uploads.length, 0);
  assert.equal(clean.messages.length, 0);
  report.tests.push("Explicit owner reset restores the 4-of-6 starting point and removes only that session's uploads/history");
  report.passed = true;
} catch (error) { report.passed = false; report.error = error.message; throw error; }
finally {
  for (const context of contexts) await context.close();
  await browser.close();
  writeFileSync("verification/hosted/report.json", JSON.stringify(report, null, 2));
  console.log(JSON.stringify(report, null, 2));
}
