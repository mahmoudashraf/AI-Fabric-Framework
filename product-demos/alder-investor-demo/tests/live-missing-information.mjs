import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";
import { missingInformationCases } from "./missing-information-cases.mjs";

if (process.env.ALDER_MISSING_LIVE !== "approved-staging-finite-goals")
  throw new Error("Explicit finite real-model qualification required");
const base = "https://alder-investor-demo.46.224.145.148.sslip.io";
const { accessCode } = JSON.parse(
  readFileSync(process.env.ALDER_ACCESS_CODE_FILE, "utf8"),
);
const baseline = process.env.ALDER_MISSING_BASELINE === "one-reply";
const cases = baseline
  ? missingInformationCases.slice(0, 1)
  : missingInformationCases;
const root =
  process.env.ALDER_MISSING_OUTPUT || "verification/missing-information";
mkdirSync(root, { recursive: true });
const report = {
  at: new Date().toISOString(),
  realModel: true,
  baseline,
  cases: [],
};
const browser = await chromium.launch();
try {
  for (const example of cases) {
    const context = await browser.newContext({
      viewport: { width: example.width, height: 1000 },
    });
    const admitted = await context.request.post(base + "/api/session", {
      headers: { Origin: base },
      data: { code: accessCode },
    });
    assert.equal(admitted.status(), 200);
    const initial = await admitted.json();
    assert.equal(initial.readiness.fields.completed, 0);
    const headers = { Origin: base, "X-CSRF-Token": initial.csrf };
    for (const doc of example.documents) {
      const uploaded = await context.request.post(
        base + "/api/uploads/registry",
        {
          headers: {
            ...headers,
            "Content-Type": doc.type || "application/pdf",
            "X-File-Name": doc.name || doc.file,
          },
          data: doc.file
            ? readFileSync("public/examples/" + doc.file)
            : Buffer.from(doc.text),
        },
      );
      assert.equal(uploaded.status(), 201);
      assert.equal((await uploaded.json()).readiness.fields.completed, 0);
    }
    const result = {
      id: example.id,
      width: example.width,
      applicationId: initial.application.id,
      turns: [],
    };
    report.cases.push(result);
    const page = await context.newPage(),
      pageErrors = [];
    page.on("pageerror", (error) => pageErrors.push(error.message));
    await page.goto(base);
    await page
      .getByRole("button", { name: "Activate AI experience", exact: true })
      .click();
    const input = page.getByRole("textbox", {
      name: "Message your application assistant",
    });
    const expected = { ...example.known };
    const turns = baseline
      ? [
          example.turns[0],
          {
            query: example.baselineAnswer,
            supplied: Object.assign(
              {},
              ...example.turns.slice(1).map((turn) => turn.supplied),
            ),
            missing: [],
          },
        ]
      : example.turns;
    for (const [index, turn] of turns.entries()) {
      Object.assign(expected, turn.supplied);
      await input.fill(turn.query);
      const start = Date.now();
      const responsePromise = page.waitForResponse(
        (response) =>
          response.url() === base + "/api/assistant/messages" &&
          response.request().method() === "POST",
        { timeout: 190000 },
      );
      await page
        .getByRole("button", { name: "Send message", exact: true })
        .click();
      const response = await responsePromise;
      const actual = await response.json();
      if (process.env.ALDER_MISSING_SESSION_FILE) {
        const file = process.env.ALDER_MISSING_SESSION_FILE;
        if (!file.includes("/.codex/private/"))
          throw new Error(
            "Owned session material requires a private output path",
          );
        const cookie = (await context.cookies()).find(
          (cookie) => cookie.name === "alder_session_v2",
        );
        assert.ok(cookie);
        writeFileSync(
          file,
          JSON.stringify({
            sessionId: cookie.value,
            cookie: `${cookie.name}=${cookie.value}`,
            applicationId: actual.application.id,
            conversationId: actual.message.conversationId,
          }),
          { mode: 0o600 },
        );
      }
      result.turns.push({
        query: turn.query,
        seconds: (Date.now() - start) / 1000,
        status: response.status(),
        message: actual.message,
        application: actual.application,
        readiness: actual.readiness,
        expectedMissing: turn.missing,
      });
      writeFileSync(root + "/report.json", JSON.stringify(report, null, 2));
      assert.equal(response.status(), 200);
      assert.equal(actual.message.execution?.mode, "AUTONOMOUS");
      assert.notEqual(actual.message.type, "ERROR", actual.message.answer);
      // A turn can complete its requested partial save while the form remains incomplete.
      assert.ok(
        ["NEEDS_INPUT", "COMPLETE"].includes(actual.message.execution.state),
      );
      if (!turn.missing.length)
        assert.equal(actual.message.execution.state, "COMPLETE");
      for (const [key, value] of Object.entries(expected)) {
        if (["commitmentAmount", "ownershipPercent"].includes(key))
          assert.equal(Number(actual.application[key]), Number(value), key);
        else if (key === "phone")
          assert.equal(
            actual.application[key].replaceAll(/\D/g, ""),
            value.replaceAll(/\D/g, ""),
            key,
          );
        else assert.equal(actual.application[key], value, key);
      }
      for (const key of turn.missing)
        assert.equal(actual.application[key], "", key);
      assert.deepEqual(
        actual.readiness.missingFields.map((field) => field.name).sort(),
        [...turn.missing].sort(),
      );
      assert.equal(actual.application.declarationsConfirmed, false);
      assert.equal(actual.readiness.complianceApproved, false);
      assert.equal(actual.readiness.investmentSubmitted, false);
      await page.locator(".message.assistant").nth(index).waitFor();
      await page.waitForFunction(() => {
        const messages = document.querySelector(".messages");
        return (
          messages &&
          messages.scrollHeight - messages.clientHeight - messages.scrollTop < 2
        );
      });
      assert.equal(
        await page.evaluate(
          () => document.documentElement.scrollWidth > innerWidth + 1,
        ),
        false,
      );
      await page.screenshot({
        path: `${root}/${example.id}-turn-${index}.png`,
        fullPage: true,
      });
      console.log(
        JSON.stringify({
          case: example.id,
          turn: index,
          answer: actual.message.answer,
          saved: actual.readiness.fields,
          missing: actual.readiness.missingFields,
        }),
      );
    }
    const persisted = await (
      await context.request.get(base + "/api/workspace")
    ).json();
    assert.equal(persisted.messages.length, turns.length);
    assert.equal(persisted.readiness.fields.completed, 31);
    assert.deepEqual(pageErrors, []);
    await page.getByRole("button", { name: /Return to forms/ }).click();
    for (let index = 0; index < 6; index++)
      await page.locator(".form-tabs button").nth(index).click();
    await page.screenshot({
      path: `${root}/${example.id}-saved-forms.png`,
      fullPage: true,
    });
    result.passed = true;
    await context.close();
  }
  report.passed = true;
} catch (error) {
  report.passed = false;
  report.error = error.message;
  throw error;
} finally {
  await browser.close();
  writeFileSync(root + "/report.json", JSON.stringify(report, null, 2));
  console.log(
    JSON.stringify({ passed: report.passed, error: report.error, root }),
  );
}
