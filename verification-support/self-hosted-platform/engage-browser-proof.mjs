import {chmodSync, mkdirSync, writeFileSync} from 'node:fs';
import pngBundle from '../../Platfrom/ui/node_modules/playwright-core/lib/utilsBundle.js';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {parseArgs} from 'node:util';
import {privateJson, privateWrite} from './journey-api.mjs';
import {guardProofServiceWorkers} from './proof-browser-guards.mjs';
import {EngageProofBlocked, approvedQuestionPayload, documentAnswer, noVisibleInternals, prepareBrowserProof, privateFieldPaths,
  publicBinding, requireNormalBrowserTls, sha256, singleQueryGate} from './engage-browser-policy.mjs';

const HELP = `Usage: node verification-support/self-hosted-platform/engage-browser-proof.mjs
  --handoff /absolute/engage-browser-handoff.private.json
  [--document /absolute/public-document-proof.private.json]
  [--transport /absolute/browser-transport.private.json]
  [--execute --out /absolute/new-private-proof-directory]

Default: source/input validation only; PENDING_NOT_EXECUTED. No browser or network.
Execution: one real anonymous UI question on the exact active app, then desktop/mobile
answer and source screenshots. No create/bind/activate/index/deploy calls or mocks.
Inputs must be private regular JSON files (0600). document defaults to handoff.documentProof.
Transport: {} or {"proxyServer":"http://127.0.0.1:19890"} or an explicit
{"cdpEndpoint":"http://127.0.0.1:9222"} browser with the company CA already trusted.
TLS errors are never ignored. Existing output directories are not reused.
Public proof needs exact brainId/targetProfileId/releaseId, PUBLIC_APPROVED approval,
upload sha256, ACTIVE index version, question, expectedAnswerIncludes and
expectedCitationIncludes; expectedGrounding/private POC success is not enough.
`;
const requireThat = (condition, code, message) => { if (!condition) throw new EngageProofBlocked(code, message); };
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));

export function centralContentFraction(buffer) {
  const {width, height, data} = pngBundle.PNG.sync.read(buffer);
  let content = 0, count = 0;
  for (let y = Math.floor(height * 0.2); y < height * 0.75; y++) for (let x = Math.floor(width * 0.1); x < width * 0.9; x++) {
    const i = (y * width + x) * 4;
    if (Math.min(data[i], data[i + 1], data[i + 2]) < 235) content++;
    count++;
  }
  return content / count;
}

async function captureContent(page, file) {
  const capture = await waitFor(async () => {
    const bytes = await page.screenshot({animations: 'disabled'});
    return {bytes, fraction: centralContentFraction(bytes)};
  }, value => value.fraction > 0.01, {timeoutMs: 10000, code: 'BLANK_CONTENT_CAPTURE'});
  writeFileSync(file, capture.bytes, {mode: 0o600});
  return capture.fraction;
}

export function options(args) {
  const {values} = parseArgs({args, options: {handoff: {type: 'string'}, document: {type: 'string'},
    transport: {type: 'string'}, out: {type: 'string'}, execute: {type: 'boolean', default: false},
    help: {type: 'boolean', default: false}}, allowPositionals: false});
  if (values.help) return values;
  for (const key of ['handoff', 'document', 'transport', 'out']) if (values[key]) {
    requireThat(path.isAbsolute(values[key]), 'ABSOLUTE_PATH_REQUIRED', 'Use explicit absolute private input/output paths.');
  }
  requireThat(values.handoff, 'HANDOFF_REQUIRED', 'An actual activated-app handoff is required.');
  requireThat(!values.execute || values.out, 'NEW_OUTPUT_REQUIRED', 'Execution needs a new private output directory.');
  requireThat(values.execute || !values.out, 'EXECUTION_NOT_AUTHORIZED', 'Output capture requires explicit --execute.');
  return values;
}

export function summary(plan) {
  return {status: plan.status, browserVerified: false, documentsVerifiedInEngage: false, deskReady: false,
    appOrigin: plan.binding.appOrigin, runtimeOrigin: plan.binding.runtimeOrigin, platformOrigin: plan.binding.platformOrigin,
    widths: plan.widths, modelQueriesPlanned: plan.modelQueriesPlanned, leakageCoverage: plan.leakageCoverage};
}

async function waitFor(read, accept, {timeoutMs = 60000, code = 'UI_NOT_READY'} = {}) {
  const deadline = Date.now() + timeoutMs;
  do {
    const value = await read();
    if (accept(value)) return value;
    await delay(200);
  } while (Date.now() < deadline);
  throw new EngageProofBlocked(code, 'The actual app did not reach the required visible state; no inference was retried.');
}

async function visibleComposer(page) {
  const matches = [];
  for (const frame of page.frames()) {
    for (const locator of await frame.locator('[data-mxw-composer-input]').all()) {
      if (await locator.isVisible()) matches.push({frame, locator});
    }
  }
  return matches;
}

async function visibleText(frame) {
  // innerText on the page body does not include the widget's open Shadow DOM.
  return (await frame.locator('body, #max-mode-widget-shadow-host, .max-mode-widget-root').allInnerTexts()).join('\n');
}

async function checkVisiblePrivacy(page, forbidden) {
  for (const frame of page.frames()) noVisibleInternals(await visibleText(frame), forbidden);
}

async function renderedAnswer(message) {
  return (await message.locator('[data-mxw-prose]:visible').allInnerTexts()).join('\n');
}

async function settleLayout(page, frame) {
  await page.evaluate(() => document.fonts.ready);
  return waitFor(() => frame.evaluate(() => {
    const width = document.documentElement.clientWidth;
    const roots = [document, ...Array.from(document.querySelectorAll('*')).map(element => element.shadowRoot).filter(Boolean)];
    const overflow = roots.flatMap(root => Array.from(root.querySelectorAll('[data-mxw-composer-input], [data-mxw-send], [data-mxw-message], [data-mxw-source-card]')))
      .filter(element => {
        const rect = element.getBoundingClientRect(), style = getComputedStyle(element);
        return rect.width > 0 && rect.height > 0 && style.display !== 'none' && style.visibility !== 'hidden'
          && (rect.left < -1 || rect.right > width + 1);
      }).length;
    return {width, scrollWidth: document.documentElement.scrollWidth, overflow};
  }), value => value.scrollWidth <= value.width + 1 && value.overflow === 0,
  {timeoutMs: 10000, code: 'RESPONSIVE_OVERFLOW'});
}

async function openEvidence(frame, message) {
  if (await frame.evaluate(() => innerWidth < 600)) {
    const card = message.locator('.mxw-message-sources button').first();
    if (await card.count()) {
      await card.click();
      const dialog = frame.getByRole('dialog', {name: 'Source details', exact: true});
      await dialog.waitFor();
      return dialog.innerText();
    }
  }
  const details = message.locator('details.mxw-message-sources');
  if (await details.count() && !await details.first().evaluate(element => element.open)) {
    await details.first().locator('summary').click();
  }
  for (const button of await message.getByRole('button', {name: /^(View )?Sources Used/}).all()) {
    if (await button.isVisible()) { await button.click(); break; }
  }
  const cards = frame.locator('[data-mxw-source-card], [data-doc-id], .mxw-message-sources');
  const citation = await waitFor(async () => {
    const texts = [];
    for (const card of await cards.all()) if (await card.isVisible() && await card.evaluate(element => {
      const rect = element.getBoundingClientRect();
      const x = Math.max(0, Math.min(innerWidth - 1, rect.left + rect.width / 2));
      const y = Math.max(0, Math.min(innerHeight - 1, rect.top + Math.min(rect.height / 2, 100)));
      const root = element.getRootNode();
      const hit = root.elementFromPoint(x, y);
      return rect.width > 0 && rect.height > 0 && rect.bottom > 0 && rect.top < innerHeight && element.contains(hit);
    })) texts.push(await card.innerText());
    return texts.join('\n');
  }, value => value.length > 0, {timeoutMs: 10000, code: 'VISIBLE_SOURCES_MISSING'});
  return citation;
}

async function execute(plan, out) {
  // Reserve before any browser activity; rerunning an uncertain paid query is an explicit new decision.
  mkdirSync(out, {mode: 0o700});
  let browser, context;
  const gate = singleQueryGate(), observations = [], violations = [], pending = new Set();
  const receipt = {...summary(plan), status: 'STARTED', startedAt: new Date().toISOString(), modelQueriesSubmitted: 0,
    screenshots: [], checks: {}, network: [], failures: [], querySha256: sha256(plan.document.question)};
  const save = () => privateWrite(out, 'result.private.json', receipt);
  const failIfViolated = () => requireThat(violations.length === 0, 'PUBLIC_BROWSER_BOUNDARY_FAILED',
    'The real app attempted an undeclared request, duplicate inference, or exposed a private response field; see redacted failure codes.');
  save();
  try {
    const {chromium} = await import('../../Platfrom/ui/node_modules/playwright/index.mjs');
    browser = plan.transport.cdpEndpoint ? await chromium.connectOverCDP(plan.transport.cdpEndpoint)
      : await chromium.launch({headless: true, ...(plan.transport.proxyServer ? {proxy: {server: plan.transport.proxyServer}} : {}),
        ...(plan.transport.labSpkiSha256 ? {args: ['--ignore-certificate-errors-spki-list=' + plan.transport.labSpkiSha256]} : {})});
    const session = await browser.newBrowserCDPSession();
    const {arguments: args} = await session.send('Browser.getBrowserCommandLine');
    requireNormalBrowserTls(args, plan.transport);
    await session.detach();
    context = await browser.newContext({viewport: {width: 1280, height: 900}, deviceScaleFactor: 1,
      ignoreHTTPSErrors: false, reducedMotion: 'reduce'});
    await guardProofServiceWorkers(context, () => violations.push('UNEXPECTED_SERVICE_WORKER'));
    requireThat((await context.cookies()).length === 0, 'ANONYMOUS_CONTEXT_REQUIRED', 'The proof must start without any owner or visitor cookies.');
    await context.route('**/*', async route => {
      const request = route.request(), url = new URL(request.url()), method = request.method();
      if (!plan.policy.allow(url, method)) {
        violations.push('UNDECLARED_REQUEST'); await route.abort('blockedbyclient'); return;
      }
      if (plan.policy.isQuery(url, method)) {
        try { approvedQuestionPayload(request.postDataJSON(), plan.document.question); }
        catch { violations.push('UNREVIEWED_QUERY_PAYLOAD'); await route.abort('blockedbyclient'); return; }
        if (!gate.accept()) { violations.push('UNAPPROVED_OR_DUPLICATE_INFERENCE'); await route.abort('blockedbyclient'); return; }
        receipt.modelQueriesSubmitted = gate.count; receipt.status = 'QUESTION_SUBMITTED'; save();
      }
      await route.continue();
    });
    context.on('response', response => {
      const task = (async () => {
        const request = response.request(), url = new URL(response.url());
        const isBootstrap = url.origin === plan.binding.platformOrigin && url.pathname === '/api/public/ai-workspace/apps/bootstrap';
        const isManifest = url.origin === plan.binding.platformOrigin
          && url.pathname === `/api/public/ai-workspace/installations/${encodeURIComponent(plan.handoff.installationId)}/manifest`;
        const isQuery = plan.policy.isQuery(url, request.method());
        const record = {origin: url.origin, path: isQuery ? '[declared-public-message-route]' : url.pathname,
          method: request.method(), status: response.status()};
        receipt.network.push(record);
        if (response.status() >= 400) violations.push('HTTP_FAILURE');
        if (!isBootstrap && !isManifest && !isQuery) return;
        const buffer = await response.body();
        requireThat(buffer.length < 4 * 1024 * 1024, 'OVERSIZED_PUBLIC_RESPONSE', 'The public response exceeded the bounded inspection limit.');
        const value = JSON.parse(buffer.toString('utf8'));
        if (privateFieldPaths(value).length) violations.push('PRIVATE_RESPONSE_FIELD');
        observations.push({kind: isBootstrap ? 'bootstrap' : isManifest ? 'manifest' : 'query', value, status: response.status()});
      })().catch(() => violations.push('PUBLIC_RESPONSE_UNINSPECTED'));
      pending.add(task); task.finally(() => pending.delete(task));
    });
    const page = await context.newPage();
    page.setDefaultTimeout(30000);
    const navigation = await page.goto(plan.binding.appOrigin, {waitUntil: 'domcontentloaded', timeout: 60000});
    requireThat(navigation?.ok() && new URL(page.url()).origin === plan.binding.appOrigin, 'APP_NAVIGATION_FAILED',
      'The actual approved app origin must load with normal TLS; the shell preview is not substituted.');
    const [{frame, locator: composer}] = await waitFor(() => visibleComposer(page), value => value.length === 1);
    const projections = await waitFor(() => observations, values => values.some(value => value.kind === 'bootstrap')
      && values.some(value => value.kind === 'manifest'));
    publicBinding(plan.handoff, projections.find(value => value.kind === 'manifest').value,
      projections.find(value => value.kind === 'bootstrap').value);
    const identity = await page.evaluate(() => window.LoomAIWorkspaceHost?.identity?.status);
    requireThat(identity === 'anonymous', 'ANONYMOUS_HOST_REQUIRED', 'The actual standalone app must expose its real anonymous visitor identity.');
    failIfViolated();
    await checkVisiblePrivacy(page, plan.forbidden);
    const messages = frame.locator('[data-mxw-message="assistant"]'), before = await messages.count();
    await composer.fill(plan.document.question);
    gate.arm();
    const send = frame.locator('[data-mxw-send]:visible');
    requireThat(await send.count() === 1, 'UNIQUE_SEND_REQUIRED', 'The actual app must have exactly one visible send control.');
    await send.click();
    const query = await waitFor(() => observations.find(value => value.kind === 'query'), Boolean,
      {timeoutMs: 180000, code: 'ANONYMOUS_ANSWER_PENDING'});
    requireThat(query.status >= 200 && query.status < 300 && query.value?.success !== false,
      'ANONYMOUS_QUERY_FAILED', 'The actual anonymous document query failed; no replacement answer is supplied.');
    privateWrite(out, 'anonymous-browser-state.private.json', await context.storageState());
    await waitFor(() => messages.count(), count => count > before, {code: 'NEW_ANSWER_MISSING'});
    const message = messages.last();
    const fullAnswer = message.locator('details.mxw-full-answer');
    if (await fullAnswer.count() && !await fullAnswer.first().evaluate(element => element.open)) {
      await fullAnswer.first().locator('summary').click();
    }
    await waitFor(() => renderedAnswer(message), answer => plan.document.expectedAnswerIncludes.every(value => answer.includes(value)),
      {code: 'APPROVED_FACTS_NOT_OBSERVED'});
    receipt.checks = {actualAnonymousIdentity: true, freshPublicBootstrapAndManifest: true, successfulAnonymousQuery: true};
    for (const width of plan.widths) {
      await page.setViewportSize({width, height: width < 600 ? 844 : 900});
      await composer.blur();
      const layout = await settleLayout(page, frame);
      await checkVisiblePrivacy(page, plan.forbidden);
      const answerFile = `anonymous-answer-${width}.png`;
      const answerContentFraction = await captureContent(page, path.join(out, answerFile));
      chmodSync(path.join(out, answerFile), 0o600);
      const citation = await openEvidence(frame, message);
      const answer = await renderedAnswer(message);
      documentAnswer(answer, citation, plan.document);
      await checkVisiblePrivacy(page, plan.forbidden);
      await Promise.all([...pending]);
      failIfViolated();
      const sourceFile = `approved-document-sources-${width}.png`;
      const sourceContentFraction = await captureContent(page, path.join(out, sourceFile));
      chmodSync(path.join(out, sourceFile), 0o600);
      receipt.screenshots.push({width, answer: answerFile, sources: sourceFile, layout,
        answerContentFraction, sourceContentFraction,
        answerSha256: sha256(answer), citationSha256: sha256(citation)});
      save();
      const closeSource = frame.getByRole('button', {name: 'Close source details', exact: true});
      if (await closeSource.count() && await closeSource.isVisible()) await closeSource.click();
    }
    await Promise.all([...pending]); failIfViolated();
    requireThat(gate.count === 1, 'EXACTLY_ONE_QUERY_REQUIRED', 'Exactly one real query must have been submitted.');
    receipt.status = 'PASS'; receipt.browserVerified = true; receipt.documentsVerifiedInEngage = true;
    receipt.checks.reviewedFactsAndVisiblePublicCitation = true; receipt.checks.boundedLeakageChecks = true;
    receipt.completedAt = new Date().toISOString(); save();
    return receipt;
  } catch (error) {
    receipt.status = gate.count ? 'INCOMPLETE_NO_RETRY' : 'BLOCKED';
    receipt.failures = [...new Set([...violations, error instanceof EngageProofBlocked ? error.code : 'BROWSER_OR_TLS_NOT_READY'])];
    receipt.completedAt = new Date().toISOString(); save();
    throw new EngageProofBlocked(receipt.failures.at(-1), `Actual browser proof ${receipt.status}; redacted private receipt retained. No query was retried.`);
  } finally {
    await context?.close(); await browser?.close();
  }
}

export async function main(args = process.argv.slice(2)) {
  const opts = options(args);
  if (opts.help) { process.stdout.write(HELP); return; }
  const plan = prepareBrowserProof(privateJson(opts.handoff), opts.document ? privateJson(opts.document) : undefined,
    opts.transport ? privateJson(opts.transport) : undefined);
  const result = opts.execute ? await execute(plan, opts.out) : summary(plan);
  process.stdout.write(JSON.stringify(opts.execute ? {status: result.status, browserVerified: result.browserVerified,
    documentsVerifiedInEngage: result.documentsVerifiedInEngage, deskReady: false, output: opts.out} : result, null, 2) + '\n');
}

if (process.argv[1] && pathToFileURL(path.resolve(process.argv[1])).href === import.meta.url) {
  main().catch(error => {
    process.stderr.write(JSON.stringify({status: 'NOT_PROVEN', code: error instanceof EngageProofBlocked ? error.code : 'PRIVATE_INPUT_OR_OUTPUT_INVALID',
      browserVerified: false, documentsVerifiedInEngage: false, deskReady: false}) + '\n');
    process.exitCode = 1;
  });
}
