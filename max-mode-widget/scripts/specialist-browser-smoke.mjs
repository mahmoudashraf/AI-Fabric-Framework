import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createHash } from "node:crypto";
import { chromium } from "playwright";

const origin = "https://owner.example.test:18443";
const id = "awi_pub_" + "a".repeat(32);
const revision = "sha256:" + "b".repeat(64);
const base = "/api/engage/conversations";
const handle = "opaque_test_handle_4432";
const fixture = async file => readFile(new URL(file, import.meta.url), "utf8");
const scripts = {
  "/install.js": await fixture("../dist/ai-workspace-installer.iife.js"),
  "/widget.js": await fixture("../dist/max-mode-widget.iife.js"),
  "/pack.js": await fixture("../../experience-packs/generic-workspace-experience/dist/generic-workspace-experience.iife.js"),
};
function asset(path) {
  return { url: origin + path, version: "1.0.0", integrity: "sha384-" + createHash("sha384").update(scripts[path]).digest("base64") };
}
const manifest = {
  schemaVersion: "loomai-ai-workspace-installation-v2", installationId: id, manifestRevision: revision, assignmentRevision: revision,
  delivery: { mode: "embedded", closeAllowed: true }, authentication: { interactionPolicy: "public", profileCode: "none" },
  connection: { mode: "backend-mediated-private-runtime", handler: "private-backend-adapter",
    profileCode: "private-specialist-chat", profileVersion: "1.0.0", adapter: {
      bootstrapUrl: origin + "/api/engage/bootstrap", method: "POST", credentials: "include",
      responseSchemaVersion: "loomai-workspace-private-adapter-v1",
    } },
  workspace: { asset: asset("/widget.js"), experiencePack: { ...asset("/pack.js"), code: "generic-workspace" },
    configuration: { app: { assistantLabel: "Test team" } } },
};
const browser = await chromium.launch();
try {
  for (const width of [1280, 390]) {
    const page = await browser.newPage({ viewport: { width, height: 860 } });
    page.setDefaultTimeout(10000);
    const sent = [], errors = [], commands = [];
    let approval = "PENDING", workId, query;
    page.on("pageerror", e => errors.push(e.message));
    await page.route("**/*", async route => {
      const req = route.request();
      const path = new URL(req.url()).pathname;
      const json = value => route.fulfill({ json: value });
      if (path === "/") return route.fulfill({ contentType: "text/html", body:
        '<!doctype html><html><head><meta name="viewport" content="width=device-width"></head><body><script src="/install.js" data-installation-id="' + id + '"></script></body></html>' });
      if (scripts[path]) return route.fulfill({ contentType: "application/javascript", body: scripts[path] });
      if (path.endsWith("/manifest")) return json(manifest);
      if (path === "/api/engage/bootstrap") return json({
        schemaVersion: "loomai-workspace-private-adapter-v1", chatBaseUrl: origin, fetchCredentials: "include",
        routes: { conversationsUrl: base, conversationMessageUrlTemplate: base + "/{conversationId}/messages" },
        features: { specialistConversations: true }, defaultHeaders: { "X-CSRF-Token": "session" },
      });
      if (!path.startsWith(base) || req.headers()["x-csrf-token"] !== "session") {
        errors.push(path);
        return route.abort();
      }
      const body = req.postDataJSON();
      if (path === base) return json({ conversationId: "thread" });
      if (path.endsWith("/specialist-approvals")) return json({
        approvalHandle: handle, reviewPath: "/engage/review/thread", expiresAt: Date.now() + 60000,
      });
      if (path.endsWith("/status")) return json({ state: approval });
      const task = (state, extra = {}) => json({ type: "WORK_STATUS", success: true, workId,
        conversationId: "thread", goal: { state, requestRevision: 1, terminal: false, ...extra } });
      if (path.endsWith("/messages")) {
        sent.push([req.headers()["idempotency-key"], body]);
        query = body.query;
        if (sent.length === 2) return route.abort();
        workId = "task-" + sent.length;
        return json({ success: true, type: "WORK_ACCEPTED", conversationId: "thread", workId, goal: { state: "QUEUED" } });
      }
      if (path.endsWith("/control")) {
        commands.push(body);
        if (!req.headers()["idempotency-key"]) errors.push("control missing key");
        if (body.command === "CANCEL") return task("CANCELLED", { terminal: true });
        return task("COMPLETE", { terminal: true, answer: "Reviewed external result", reviewedByManager: true });
      }
      if (query === "Internal") return task("COMPLETE", { terminal: true, answer: "Internal result", reviewedByManager: true });
      if (query === "Private") return task("WAITING_FOR_INPUT", { canResume: true, nextAction: "ANSWER_AND_RESUME",
        questions: ["Which branch?"], assignments: [{ profile: "repository-review", execution: "EXTERNAL", state: "WAITING" }] });
      if (query === "Reject") return task("COMPLETE", { terminal: true, answer: "DO_NOT_RENDER", reviewedByManager: false });
      return task("RUNNING", { assignments: [{ profile: "summary", state: "RUNNING", execution: "INTERNAL" }] });
    });
    try {
      await page.goto(origin);
      await page.waitForFunction(() => !!window.LoomAIWorkspace?.getController());
      await page.evaluate(() => window.MaxMode.open());
      const input = page.locator("textarea:visible").last();
      const bar = page.locator("[data-mxw-specialist]:visible").last();
      const send = async text => { await input.fill(text); await input.press("Enter"); };
      await input.waitFor();
      await input.fill("Internal");
      await bar.getByText("Internal specialists").waitFor();
      await input.press("Enter");
      await page.getByText("Internal result", { exact: true }).first().waitFor();
      assert.deepEqual(sent[0][1], { query: "Internal" });
      await input.fill("Private");
      const bounds = await bar.boundingBox();
      assert.ok(bounds.y >= 0 && bounds.y + bounds.height <= 860 && bounds.x >= 0 && bounds.x + bounds.width <= width);
      await bar.getByText("Review external access").click();
      await bar.getByText("Open review").waitFor();
      assert.equal(await bar.locator("a").getAttribute("href"), "/engage/review/thread");
      approval = "APPROVED";
      await bar.getByText("Approved.", { exact: false }).waitFor();
      assert.equal(sent.length, 1);
      await input.press("Enter");
      await bar.getByRole("button", { name: "Retry" }).click();
      await bar.getByText("Which branch?").waitFor();
      assert.deepEqual(sent[1], sent[2]);
      assert.ok(sent[1][0]);
      assert.deepEqual(sent[2][1], { query: "Private", specialistApprovalHandle: handle });
      await send("main");
      await page.getByText("Reviewed external result", { exact: true }).first().waitFor();
      assert.deepEqual(commands[0], { command: "RESUME", requestRevision: 1, directive: { query: "main" } });
      await send("Cancel this");
      await bar.getByText("Internal specialist: summary").waitFor();
      await bar.getByText("Cancel", { exact: true }).click();
      await bar.getByText("Cancelled.").waitFor();
      assert.equal(commands[1].command, "CANCEL");
      await send("Reject");
      await bar.getByText(/without a manager-reviewed/).waitFor();
      assert.equal(await page.getByText("DO_NOT_RENDER").count(), 0);
      assert.equal(await page.evaluate(value => JSON.stringify([localStorage, sessionStorage]).includes(value), handle), false);
      assert.deepEqual(errors, []);
      console.log("Specialist adapter browser checks passed:", width);
    } catch (error) {
      console.log(errors, await page.locator("body").innerText().then(text => text.slice(-420)));
      throw error;
    } finally { await page.close(); }
  }
} finally { await browser.close(); }
