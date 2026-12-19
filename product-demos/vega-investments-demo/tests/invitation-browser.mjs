import assert from "node:assert/strict";
import { chromium } from "playwright";
import { fixture, testEnv } from "./helpers.mjs";

const code = "fake-demo-invite+example";
const f = await fixture({ env: { ...testEnv, DEMO_ACCESS_CODE: code },
  transport: () => { throw Error("Opening the demo must not call a model"); },
});
const browser = await chromium.launch();
try {
  const context = await browser.newContext();
  const page = await context.newPage();
  const requests = [];
  page.on("request", request => requests.push({ url: request.url().split("#")[0], method: request.method() }));
  const url = `${f.base}/#code=${encodeURIComponent(code)}`;
  await page.goto(url);
  const application = page.getByRole("heading", { name: "Corporate investor application" });
  await application.waitFor();
  assert.equal(page.url(), `${f.base}/`);
  const before = await (await context.request.get(`${f.base}/api/workspace`)).json();
  assert.equal(before.uploads.length, 0);
  assert.equal(before.messages.length, 0);
  assert.ok(!requests.some(request => request.url.includes("code=") || request.url.includes(code)));
  assert.equal(requests.filter(r => r.url.endsWith("/api/session") && r.method === "POST").length, 1);
  assert.ok(!requests.some(r => r.url.includes("/api/assistant/")));
  await page.reload();
  await application.waitFor();
  assert.equal((await (await context.request.get(`${f.base}/api/workspace`)).json()).application.id, before.application.id);
  assert.equal(requests.filter(r => r.url.endsWith("/api/session") && r.method === "POST").length, 1);
  await context.close();

  const invalid = await browser.newContext();
  const rejected = await invalid.newPage();
  await rejected.goto(`${f.base}/#code=invalid`);
  await rejected.getByRole("alert").getByText("The demo access code is incorrect.").waitFor();
  assert.equal(rejected.url(), `${f.base}/`);
  await rejected.getByLabel("Demo access code").fill(code);
  await rejected.getByRole("button", { name: "Open application", exact: true }).click();
  await rejected.getByRole("heading", { name: "Corporate investor application" }).waitFor();
  await invalid.close();
  console.log("Demo invitation opens a fresh session, strips the code, and preserves manual retry without starting AI.");
} finally {
  await browser.close();
  await f.close();
}
