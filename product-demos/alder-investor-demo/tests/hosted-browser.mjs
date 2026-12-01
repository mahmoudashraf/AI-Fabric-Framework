import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";

const base = "https://alder-investor-demo.46.224.145.148.sslip.io";
if (!process.env.ALDER_ACCESS_CODE_FILE)
  throw new Error("Private access-code file required");
const { accessCode } = JSON.parse(
  readFileSync(process.env.ALDER_ACCESS_CODE_FILE, "utf8"),
);
const browser = await chromium.launch();
const report = { base, realModelCalls: 0, tests: [] },
  contexts = [];
const root = process.env.ALDER_HOSTED_OUTPUT || "verification/forms-hosted";
mkdirSync(root, { recursive: true });
try {
  const sessions = [];
  for (let i = 0; i < 2; i++) {
    const context = await browser.newContext();
    contexts.push(context);
    const response = await context.request.post(base + "/api/session", {
      headers: { Origin: base },
      data: { code: accessCode },
    });
    assert.equal(response.status(), 200);
    const state = await response.json();
    assert.equal(state.readiness.fields.completed, 0);
    sessions.push({ context, state });
  }
  const [a, b] = sessions;
  const upload = await a.context.request.post(base + "/api/uploads/registry", {
    headers: {
      Origin: base,
      "X-CSRF-Token": a.state.csrf,
      "X-File-Name": "company.pdf",
      "Content-Type": "application/pdf",
    },
    data: readFileSync("public/examples/northfield-company-record.pdf"),
  });
  assert.equal(upload.status(), 201);
  const received = await upload.json(),
    file = received.upload;
  assert.equal(received.readiness.fields.completed, 0);
  assert.ok(received.uploads[0].characters > 100);
  assert.equal(received.uploads[0].pages, 1);
  assert.equal(
    (await a.context.request.get(base + "/api/uploads/" + file.id)).status(),
    200,
  );
  assert.equal(
    (await b.context.request.get(base + "/api/uploads/" + file.id)).status(),
    404,
  );
  assert.equal(
    (await (await b.context.request.get(base + "/api/workspace")).json())
      .uploads.length,
    0,
  );
  report.tests.push(
    "Real PDF text prepared, no automatic prefill; file download isolated between active sessions",
  );
  const mutation = { email: "denied@example.test" };
  assert.equal(
    (
      await b.context.request.patch(
        base + "/api/application/sections/contact",
        { headers: { Origin: base }, data: mutation },
      )
    ).status(),
    403,
  );
  assert.equal(
    (
      await b.context.request.patch(
        base + "/api/application/sections/contact",
        {
          headers: {
            Origin: "https://example.invalid",
            "X-CSRF-Token": b.state.csrf,
          },
          data: mutation,
        },
      )
    ).status(),
    403,
  );
  assert.equal(
    (
      await b.context.request.patch(
        base + "/api/application/sections/company",
        {
          headers: { Origin: base, "X-CSRF-Token": b.state.csrf },
          data: { declarationsConfirmed: true },
        },
      )
    ).status(),
    400,
  );
  assert.equal(
    (
      await b.context.request.post(base + "/api/internal/actions/execute", {
        data: {
          actionId: "alder_update_application",
          params: { entity: "Denied" },
        },
      })
    ).status(),
    403,
  );
  report.tests.push(
    "Missing CSRF, foreign Origin, protected field and unauthenticated tool calls rejected",
  );
  const saved = await b.context.request.patch(
    base + "/api/application/sections/contact",
    {
      headers: { Origin: base, "X-CSRF-Token": b.state.csrf },
      data: { email: "owned-manual@example.test" },
    },
  );
  assert.equal(saved.status(), 200);
  assert.equal(
    (await (await a.context.request.get(base + "/api/workspace")).json())
      .application.email,
    "",
  );
  report.tests.push("Manual section write affects only its actual owner");
  const page = await a.context.newPage(),
    errors = [];
  let inference = 0;
  page.on("pageerror", (e) => errors.push(e.message));
  page.on("request", (r) => {
    if (r.url().endsWith("/api/assistant/messages")) inference++;
  });
  await page.goto(base);
  await page
    .getByRole("heading", { name: "Corporate investor application" })
    .waitFor();
  for (const [width, height] of [
    [1600, 1000],
    [390, 844],
  ]) {
    await page.setViewportSize({ width, height });
    for (let index = 0; index < 6; index++) {
      await page.locator(".form-tabs button").nth(index).click();
      await page.evaluate(() => document.fonts.ready);
      assert.equal(
        await page.evaluate(
          () => document.documentElement.scrollWidth > innerWidth + 1,
        ),
        false,
      );
    }
    await page.locator(".form-tabs button").first().click();
    await page.evaluate(() => scrollTo(0, 0));
    await page.screenshot({
      path: `${root}/forms-${width}.png`,
      fullPage: true,
    });
    await page
      .getByRole("button", { name: "Activate AI experience", exact: true })
      .click();
    await page
      .getByRole("heading", { name: "Your application assistant" })
      .waitFor();
    await page.evaluate(() => scrollTo(0, 0));
    await page.screenshot({ path: `${root}/ai-${width}.png`, fullPage: true });
    assert.equal(
      await page.evaluate(
        () => document.documentElement.scrollWidth > innerWidth + 1,
      ),
      false,
    );
    assert.equal(
      await page.evaluate(() =>
        [...document.images].some((i) => !i.complete || i.naturalWidth === 0),
      ),
      false,
    );
    await page.getByRole("button", { name: /Return to forms/ }).click();
  }
  assert.deepEqual(errors, []);
  assert.equal(inference, 0);
  report.tests.push(
    "All six form tabs and AI interface render on hosted desktop/phone; no automatic inference, page errors, missing assets or horizontal overflow",
  );
  const reset = await a.context.request.post(base + "/api/application/reset", {
    headers: { Origin: base, "X-CSRF-Token": a.state.csrf },
    data: { confirmed: true },
  });
  assert.equal(reset.status(), 200);
  const clean = await reset.json();
  assert.equal(clean.readiness.fields.completed, 0);
  assert.equal(clean.uploads.length, 0);
  assert.equal(clean.messages.length, 0);
  assert.equal(
    (await (await b.context.request.get(base + "/api/workspace")).json())
      .application.email,
    "owned-manual@example.test",
  );
  report.tests.push(
    "Explicit reset restores empty draft/documents/history and leaves the other session unchanged",
  );
  report.passed = true;
} catch (error) {
  report.passed = false;
  report.error = error.message;
  throw error;
} finally {
  for (const context of contexts) await context.close();
  await browser.close();
  writeFileSync(`${root}/report.json`, JSON.stringify(report, null, 2));
  console.log(JSON.stringify(report, null, 2));
}
