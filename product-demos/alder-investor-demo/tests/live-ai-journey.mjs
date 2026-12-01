import assert from "node:assert/strict";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";
import { assertDocumentedFields } from "./sample-document-expectations.mjs";

const base = "https://alder-investor-demo.46.224.145.148.sslip.io";
if (process.env.ALDER_LIVE_MATRIX !== "two-fresh-users-four-goals")
  throw new Error(
    "Explicit approval for four finite real-model goals required",
  );
const { accessCode } = JSON.parse(
  readFileSync(process.env.ALDER_ACCESS_CODE_FILE, "utf8"),
);
const output =
  process.env.ALDER_LIVE_OUTPUT || "verification/forms-live-matrix";
mkdirSync(output, { recursive: true });
const report = {
  at: new Date().toISOString(),
  base,
  realModel: true,
  cases: [],
};
const browser = await chromium.launch(),
  contexts = [];
try {
  for (const [index, example] of [
    {
      answer: "Use GBP 250,000 and reinvest the income.",
      amount: "250000",
      preference: "Reinvest income",
      width: 1600,
    },
    {
      answer: "Our commitment is 300000 pounds. Please distribute the income.",
      amount: "300000",
      preference: "Distribute income",
      width: 390,
    },
  ].entries()) {
    const context = await browser.newContext({
      viewport: { width: example.width, height: 1000 },
    });
    contexts.push(context);
    const admitted = await context.request.post(base + "/api/session", {
      headers: { Origin: base },
      data: { code: accessCode },
    });
    assert.equal(admitted.status(), 200);
    const initial = await admitted.json();
    assert.equal(initial.readiness.fields.completed, 0);
    const c = {
      index,
      width: example.width,
      applicationId: initial.application.id,
      goals: [],
    };
    report.cases.push(c);
    for (const file of [
      "northfield-company-record.pdf",
      "northfield-tax-ownership.pdf",
    ]) {
      const upload = await context.request.post(
        base + "/api/uploads/registry",
        {
          headers: {
            Origin: base,
            "X-CSRF-Token": initial.csrf,
            "Content-Type": "application/pdf",
            "X-File-Name": file,
          },
          data: readFileSync("public/examples/" + file),
        },
      );
      assert.equal(upload.status(), 201);
      assert.equal((await upload.json()).readiness.fields.completed, 0);
    }
    for (const [turn, query] of [
      "Complete and save my application using my uploaded documents. Ask only for any missing decisions.",
      example.answer,
    ].entries()) {
      const start = Date.now();
      const response = await context.request.post(
        base + "/api/assistant/messages",
        {
          headers: { Origin: base, "X-CSRF-Token": initial.csrf },
          data: { query },
          timeout: 190000,
        },
      );
      const d = await response.json();
      c.goals.push({
        turn,
        status: response.status(),
        seconds: (Date.now() - start) / 1000,
        message: d.message,
        readiness: d.readiness,
      });
      writeFileSync(output + "/report.json", JSON.stringify(report, null, 2));
      assert.equal(response.status(), 200);
      assert.equal(d.message.execution?.mode, "AUTONOMOUS");
      assert.notEqual(d.message.type, "ERROR", d.message.answer);
      assertDocumentedFields(d.application);
      assert.equal(d.readiness.fields.completed, turn === 0 ? 29 : 31);
      if (turn === 0) assert.equal(d.application.commitmentAmount, "");
      else
        assert.equal(
          Number(d.application.commitmentAmount),
          Number(example.amount),
        );
      assert.equal(
        d.application.distributionPreference,
        turn === 0 ? "" : example.preference,
      );
      assert.equal(d.readiness.investmentSubmitted, false);
    }
    const page = await context.newPage(),
      errors = [];
    page.on("pageerror", (e) => errors.push(e.message));
    await page.goto(base);
    for (let tab = 0; tab < 6; tab++) {
      await page.locator(".form-tabs button").nth(tab).click();
      assert.equal(
        await page.evaluate(
          () => document.documentElement.scrollWidth > innerWidth + 1,
        ),
        false,
      );
    }
    await page.screenshot({
      path: `${output}/user-${index}-saved.png`,
      fullPage: true,
    });
    assert.deepEqual(errors, []);
    c.passed = true;
  }
  assert.notEqual(report.cases[0].applicationId, report.cases[1].applicationId);
  for (const [i, context] of contexts.entries()) {
    const state = await (
      await context.request.get(base + "/api/workspace")
    ).json();
    assert.equal(
      Number(state.application.commitmentAmount),
      i === 0 ? 250000 : 300000,
    );
    assert.equal(state.application.id, report.cases[i].applicationId);
  }
  report.passed = true;
} catch (error) {
  report.passed = false;
  report.error = error.message;
  throw error;
} finally {
  await browser.close();
  writeFileSync(output + "/report.json", JSON.stringify(report, null, 2));
  console.log(
    JSON.stringify({
      passed: report.passed,
      cases: report.cases.map((c) => ({
        index: c.index,
        passed: c.passed,
        goals: c.goals.map((g) => ({
          status: g.status,
          seconds: g.seconds,
          execution: g.message?.execution,
        })),
      })),
      error: report.error,
    }),
  );
}
