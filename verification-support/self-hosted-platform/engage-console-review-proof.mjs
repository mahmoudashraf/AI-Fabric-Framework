import {chmodSync, mkdirSync, readFileSync} from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {parseArgs} from 'node:util';
import {privateJson, privateWrite} from './journey-api.mjs';
import {requireExactConnection, requireOwner, requireSavedInstallation} from './engage-console-create-proof.mjs';
import {guardProofServiceWorkers} from './proof-browser-guards.mjs';
import {sha256} from './engage-browser-policy.mjs';

const api = 'http://127.0.0.1:19888', consoleOrigin = 'http://127.0.0.1:19881';
const check = (condition, message) => { if (!condition) throw Error(message); };
export function existingUiIdentity(original) {
  check(original?.schemaVersion === 'loomai-local-engage-ui-create-v1' && original.status === 'INCOMPLETE_NO_RETRY'
    && original.failures?.length === 1 && original.failures[0] === 'OWNER_LOGOUT_UNCONFIRMED'
    && original.checks?.baselineAppCount === 0 && original.createResponse?.installationId === original.installationId
    && original.installation?.installationId === original.installationId && original.connection?.consumerId === original.consumerId
    && original.createIdempotencyKey && original.createRequest?.consumerId === original.consumerId
    && original.screenshots?.length === 6,
  'Require the original confirmed UI draft and retained logout-race evidence; uncertain creates cannot be adopted or replayed.');
  requireExactConnection(original.connection, original);
  requireSavedInstallation(original.installation, original, original.consumerId);
  check((original.networkFailures ?? []).every(row => row.method === 'GET' && row.status === 403
    && row.path === `/api/deployments/${original.brainId}/desk`), 'Unexpected original HTTP failures need separate investigation.');
  return original;
}

export async function main(args = process.argv.slice(2)) {
  const {values} = parseArgs({args, options: {'ui-result': {type: 'string'}, credentials: {type: 'string'}, bootstrap: {type: 'string'},
    'reconcile-review': {type: 'string'}, out: {type: 'string'}, execute: {type: 'boolean', default: false}, help: {type: 'boolean'}}});
  if (values.help) {
    process.stdout.write('Usage: node engage-console-review-proof.mjs --ui-result /private/actual-ui-result.json --credentials /private/owner.json --bootstrap /private/bootstrap.json [--execute --out /private/NEW_DIR]\nDefault: source/private-input validation only. Actual execution rechecks the SAME already UI-created draft, opens normal launch/CORS review once and logs out. NO create/bind/verify-domain/publish/apply/activate/AI. Original incomplete receipt is preserved.\n'); return;
  }
  check(['ui-result', 'credentials', 'bootstrap'].every(key => values[key] && path.isAbsolute(values[key]))
    && (!values.execute || values.out && path.isAbsolute(values.out)), 'Explicit private inputs and new output are required.');
  const original = existingUiIdentity(privateJson(values['ui-result']));
  const priorReview = values['reconcile-review'] ? privateJson(values['reconcile-review']) : null;
  if (priorReview) check(priorReview.status === 'EXISTING_APP_REVIEW_INCOMPLETE'
    && priorReview.installationId === original.installationId && priorReview.consumerId === original.consumerId
    && priorReview.review?.installationId === original.installationId && priorReview.review.addedOrigins?.includes(original.appUrl)
    && priorReview.blockedRequests?.length === 0 && priorReview.pageErrors?.length === 0
    && priorReview.screenshots?.includes('cors-review-not-approved-1280.png')
    && priorReview.screenshots.includes('cors-review-not-approved-390.png'),
  'Only the actual already-observed same-app CORS review may be retained without repeating its POST.');
  const credentials = privateJson(values.credentials), bootstrap = privateJson(values.bootstrap);
  check(original.ownerActorId === credentials.ownerEmail?.trim().toLowerCase() && original.customerId === bootstrap.customerId,
    'Only the original actual owner may recheck this saved app.');
  if (!values.execute) { process.stdout.write(JSON.stringify({status: 'PENDING_NOT_EXECUTED', firstCreateUiVerified: false}) + '\n'); return; }
  mkdirSync(values.out, {mode: 0o700});
  const report = {schemaVersion: 'loomai-local-engage-ui-existing-review-v1', status: 'STARTED', firstCreateUiVerified: false,
    customerId: original.customerId, ownerActorId: original.ownerActorId, brainId: original.brainId,
    targetProfileId: original.targetProfileId, releaseId: original.releaseId, installationId: original.installationId,
    consumerId: original.consumerId, appUrl: original.appUrl, originalUiResult: values['ui-result'],
    originalUiResultSha256: sha256(readFileSync(values['ui-result'])), originalWrapperStatus: original.status,
    originalWrapperFailures: original.failures, originalHttpWarnings: original.networkFailures,
    activated: false, published: false, applied: false, createdAgain: false, blockedRequests: [], httpFailures: [], pageErrors: [], screenshots: []};
  const save = () => privateWrite(values.out, 'existing-ui-review.private.json', report);
  const customer = `/api/platform/customers/${encodeURIComponent(original.customerId)}`;
  const appPath = customer + '/ai-workspace-installations/' + encodeURIComponent(original.installationId);
  const reviewPath = appPath + '/deployment-update/review';
  let browser, context, page, loggedIn = false, reviewArmed = false, reviewCount = 0, reviewObserved;
  save();
  try {
    const {chromium} = await import('../../Platfrom/ui/node_modules/playwright/index.mjs');
    browser = await chromium.launch({headless: true});
    context = await browser.newContext({viewport: {width: 1280, height: 900}, reducedMotion: 'reduce', ignoreHTTPSErrors: false});
    await guardProofServiceWorkers(context, () => report.pageErrors.push('UNEXPECTED_SERVICE_WORKER'));
    await context.route('**/*', async route => {
      const request = route.request(), url = new URL(request.url()), method = request.method();
      const allowed = [api, consoleOrigin].includes(url.origin) && (['GET', 'HEAD', 'OPTIONS'].includes(method)
        || url.origin === api && method === 'POST' && (['/api/platform/auth/login', '/api/platform/auth/logout'].includes(url.pathname)
          || !priorReview && url.pathname === reviewPath && reviewArmed && reviewCount === 0));
      if (!allowed) { report.blockedRequests.push({method, path: url.pathname}); await route.abort('blockedbyclient'); return; }
      if (method === 'POST' && url.pathname === reviewPath) { reviewCount++; report.reviewSubmittedAt = new Date().toISOString(); save(); }
      await route.continue();
    });
    context.on('response', response => {
      if (response.status() >= 400) report.httpFailures.push({method: response.request().method(), path: new URL(response.url()).pathname, status: response.status()});
    });
    const read = async resource => {
      const response = await context.request.get(api + resource, {maxRedirects: 0}); check(response.ok(), 'Actual owner read failed.'); return response.json();
    };
    page = await context.newPage(); page.setDefaultTimeout(30000); page.on('pageerror', error => report.pageErrors.push(error.name));
    await page.goto(consoleOrigin + '/sign-in');
    await page.getByRole('textbox', {name: /^Email/}).fill(original.ownerActorId);
    await page.getByLabel(/^Password/).fill(credentials.ownerPassword);
    const login = page.waitForResponse(response => new URL(response.url()).pathname === '/api/platform/auth/login' && response.request().method() === 'POST');
    await page.getByLabel(/^Password/).press('Enter'); requireOwner(await (await login).json(), original); loggedIn = true;
    await page.waitForURL(url => url.pathname !== '/sign-in');
    requireOwner(await read('/api/platform/auth/session'), original);
    const app = await read(appPath); requireSavedInstallation(app, original, original.consumerId);
    const consumer = (await read(customer + '/consumers')).find(row => row.consumerId === original.consumerId);
    requireExactConnection(consumer, original);
    const release = (await read(`/api/deployments/${encodeURIComponent(original.brainId)}/releases`)).find(row => row.id === original.releaseId);
    check(release?.status === 'APPLIED_VERIFIED' && release.verificationStatus === 'PASSED' && release.targetProfileId === original.targetProfileId,
      'The exact existing connection release is no longer verified.');
    const apps = await read(customer + '/ai-workspace-installations');
    check(apps.length === 1 && apps[0].installationId === original.installationId, 'The original single app identity changed.');
    report.installation = app; report.connection = consumer; report.existingUiCreatedIdentityVerified = true; save();
    await page.goto(consoleOrigin + `/ai-workspaces?resourceKind=app&resourceId=${encodeURIComponent(original.installationId)}`);
    const inspector = page.getByRole('complementary', {name: `${app.displayName} details`, exact: true}); await inspector.waitFor();
    const screenshot = async (name, width) => {
      await page.setViewportSize({width, height: width < 600 ? 844 : 900});
      await page.waitForFunction(() => document.documentElement.scrollWidth <= innerWidth + 1);
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
      const file = `${name}-${width}.png`; await page.screenshot({path: path.join(values.out, file), fullPage: true, animations: 'disabled'});
      chmodSync(path.join(values.out, file), 0o600); report.screenshots.push(file); save();
    };
    for (const width of [1280, 390]) await screenshot('existing-draft', width);
    await page.setViewportSize({width: 1280, height: 900});
    if (priorReview) {
      report.priorReviewResult = values['reconcile-review'];
      report.priorReviewResultSha256 = sha256(readFileSync(values['reconcile-review']));
      report.priorReviewStatus = priorReview.status;
      report.review = priorReview.review;
      report.retainedReviewScreenshots = priorReview.screenshots;
      report.reviewNotRepeated = true;
    } else {
    await inspector.getByRole('link', {name: /4\. Check and activate/}).click();
    const button = page.getByRole('button', {name: /^Apply required (smart brain|brain) update$/i});
    await button.waitFor();
    report.readiness = await read(appPath + '/readiness');
    const reviewResponse = page.waitForResponse(response => new URL(response.url()).pathname === reviewPath && response.request().method() === 'POST');
    reviewArmed = true; await button.click(); const response = await reviewResponse;
    check(response.ok(), 'Actual CORS/deployment review failed; publish/apply remain forbidden.'); reviewObserved = await response.json();
    check(reviewObserved.installationId === original.installationId && reviewObserved.consumerId === original.consumerId
      && reviewObserved.customerId === original.customerId && reviewObserved.deploymentId === original.brainId
      && reviewObserved.targetProfileId === original.targetProfileId && reviewObserved.addedOrigins?.includes(original.appUrl),
    'The actual review does not describe this exact app and missing CORS origin.');
    report.review = reviewObserved;
    const dialog = page.getByRole('dialog', {name: /^Review (smart brain|brain) update$/i}); await dialog.waitFor();
    check(await dialog.getByRole('checkbox').isChecked() === false, 'Publication approval must remain unchecked.');
    check(await dialog.getByRole('button', {name: 'Publish and apply update', exact: true}).isDisabled(), 'Publish/apply must remain disabled without approval.');
    for (const width of [1280, 390]) await screenshot('cors-review-not-approved', width);
    if (await dialog.isVisible()) await dialog.getByRole('button', {name: 'Close', exact: true}).click();
    }
    await page.setViewportSize({width: 1280, height: 900});
    await page.goto(consoleOrigin + '/ai-workspaces');
    const logout = page.waitForResponse(response => new URL(response.url()).pathname === '/api/platform/auth/logout' && response.request().method() === 'POST');
    await page.getByRole('button', {name: 'Sign out', exact: true}).first().click(); const loggedOut = await logout;
    check(loggedOut.ok(), 'Own logout failed.'); await loggedOut.finished();
    check((await read('/api/platform/auth/session')).authenticated === false, 'Own logout did not complete.'); loggedIn = false;
    check(reviewCount === (priorReview ? 0 : 1) && report.blockedRequests.length === 0 && report.pageErrors.length === 0, 'Unexpected request or browser error during review.');
    check(report.httpFailures.every(row => row.status === 403 && row.method === 'GET' && row.path === `/api/deployments/${original.brainId}/desk`),
      'Unexpected HTTP error during actual review.');
    report.status = priorReview ? 'UI_CREATED_IDENTITY_RECONCILED_REVIEW_RETAINED' : 'EXISTING_UI_CREATED_APP_REVIEWED_NOT_PUBLISHED';
    report.ownSessionLoggedOut = true;
    report.observedAt = new Date().toISOString(); save();
    process.stdout.write(JSON.stringify({status: report.status, installationId: original.installationId, activated: false,
      published: false, applied: false, output: values.out}) + '\n');
  } catch (error) {
    report.status = 'EXISTING_APP_REVIEW_INCOMPLETE'; report.reason = error.message.split(credentials.ownerPassword).join('[REDACTED]').slice(0, 2000); save();
    throw Error('Existing-app review incomplete; original created app and all receipts preserved, never recreated.');
  } finally {
    if (loggedIn) await context?.request.post(api + '/api/platform/auth/logout', {maxRedirects: 0}).catch(() => {});
    await context?.close(); await browser?.close();
  }
}
if (process.argv[1] && pathToFileURL(path.resolve(process.argv[1])).href === import.meta.url) main().catch(error => {
  process.stderr.write(error.message + '\n'); process.exitCode = 1;
});
