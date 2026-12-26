import {chmodSync, mkdirSync} from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {parseArgs} from 'node:util';
import {privateJson, privateWrite} from './journey-api.mjs';
import {requireOwner} from './engage-console-create-proof.mjs';
import {guardProofServiceWorkers} from './proof-browser-guards.mjs';

const api = 'http://127.0.0.1:19888', consoleOrigin = 'http://127.0.0.1:19881';
const requireThat = (value, message) => { if (!value) throw Error(message); };
export function permitsInspectionRequest(url, method) {
  return [api, consoleOrigin].includes(url.origin) && (['GET', 'HEAD', 'OPTIONS'].includes(method)
    || url.origin === api && method === 'POST' && ['/api/platform/auth/login', '/api/platform/auth/logout'].includes(url.pathname));
}
export function requireLocalCatalogue(catalog) {
  requireThat(catalog?.assetsReady === true && [
    catalog.experiencePacks?.some(row => row.code === 'generic-workspace' && row.version === '1.0.0' && row.enabled),
    catalog.connectionProfiles?.some(row => row.code === 'runtime-anonymous-direct' && row.version === '1.0.0'
      && row.mode === 'public-runtime-anonymous' && row.handler === 'direct-public-runtime' && row.enabled),
    catalog.authenticationProfiles?.some(row => row.code === 'none' && row.version === '1.0.0' && row.enabled),
  ].every(Boolean), 'Actual local generic/anonymous/no-login catalogue entries or workspace assets are unavailable.');
}

export async function main(args = process.argv.slice(2)) {
  const {values} = parseArgs({args, options: {credentials: {type: 'string'}, bootstrap: {type: 'string'}, out: {type: 'string'},
    brain: {type: 'string'}, release: {type: 'string'}, target: {type: 'string'}, help: {type: 'boolean'}}});
  if (values.help) {
    process.stdout.write('Usage: node engage-console-inspect.mjs --credentials /private/owner.json --bootstrap /private/bootstrap.json --out /private/NEW_DIR --brain EXACT_ID --target EXACT_ID --release EXACT_ID\nReal owner UI inspection only. Login/logout and reads; every business write is blocked. No creation/adoption receipt.\n');
    return;
  }
  requireThat(['credentials', 'bootstrap', 'out'].every(key => values[key] && path.isAbsolute(values[key]))
    && ['brain', 'release', 'target'].every(key => typeof values[key] === 'string' && values[key].length > 0), 'Explicit private files and actual release scope are required.');
  const credentials = privateJson(values.credentials), bootstrap = privateJson(values.bootstrap);
  const owner = {customerId: bootstrap.customerId, ownerActorId: credentials.ownerEmail?.trim().toLowerCase()};
  requireThat(owner.customerId && owner.ownerActorId && credentials.ownerPassword && bootstrap.ownerUserId !== bootstrap.adminUserId,
    'Use the actual exported owner and separate installation administrator receipt.');
  mkdirSync(values.out, {mode: 0o700});
  const report = {status: 'STARTED', readOnly: true, firstCreateUiVerified: false, appCreated: false, connectionCreated: false,
    startedAt: new Date().toISOString(), screenshots: [], blockedRequests: [], httpFailures: [], pageErrors: [], authRequests: []};
  const save = () => privateWrite(values.out, 'inspection.private.json', report);
  let browser, context, page, authenticated = false, engagePhase = false;
  const offers = [];
  save();
  try {
    const {chromium} = await import('../../Platfrom/ui/node_modules/playwright/index.mjs');
    browser = await chromium.launch({headless: true});
    context = await browser.newContext({viewport: {width: 1280, height: 900}, reducedMotion: 'reduce', ignoreHTTPSErrors: false});
    await guardProofServiceWorkers(context, () => report.pageErrors.push({name: 'UNEXPECTED_SERVICE_WORKER'}));
    await context.route('**/*', async route => {
      const request = route.request(), url = new URL(request.url());
      if (engagePhase && url.pathname === '/api/customer-self-service/catalogue') offers.push(url.pathname);
      if (!permitsInspectionRequest(url, request.method())) {
        report.blockedRequests.push({method: request.method(), origin: url.origin, path: url.pathname});
        await route.abort('blockedbyclient'); return;
      }
      if (url.pathname.startsWith('/api/platform/auth/')) report.authRequests.push({method: request.method(), path: url.pathname});
      await route.continue();
    });
    context.on('response', response => {
      if (response.status() >= 400) report.httpFailures.push({path: new URL(response.url()).pathname, status: response.status()});
    });
    const read = async resource => {
      const response = await context.request.get(api + resource, {maxRedirects: 0, timeout: 30000});
      requireThat(response.ok(), 'Actual owner read failed: ' + resource); return response.json();
    };
    page = await context.newPage(); page.setDefaultTimeout(30000);
    page.on('pageerror', error => report.pageErrors.push({name: error.name,
      message: error.message.split(credentials.ownerPassword).join('[REDACTED]').slice(0, 1500)}));
    await page.goto(consoleOrigin + '/sign-in');
    await page.getByRole('textbox', {name: /^Email/}).fill(owner.ownerActorId);
    const password = page.getByLabel(/^Password/); await password.fill(credentials.ownerPassword);
    const login = page.waitForResponse(response => new URL(response.url()).pathname === '/api/platform/auth/login' && response.request().method() === 'POST');
    await password.press('Enter'); const response = await login; requireThat(response.ok(), 'Owner UI login failed.');
    requireOwner(await response.json(), owner); authenticated = true;
    await page.waitForURL(url => url.pathname !== '/sign-in');
    requireOwner(await read('/api/platform/auth/session'), owner);
    const installation = await read('/api/platform/installation');
    requireThat(installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL'
      && installation.setupRequired === false && installation.engage?.baseDomain, 'Refreshed local installation domain is unavailable.');
    const catalogue = await read('/api/platform/ai-workspaces/catalog'); requireLocalCatalogue(catalogue);
    const collection = `/api/platform/customers/${encodeURIComponent(owner.customerId)}/ai-workspace-installations`;
    const before = await read(collection); requireThat(before.length === 0, 'First-app fixture already exists; no other app is opened or created.');
    const releases = await read(`/api/deployments/${encodeURIComponent(values.brain)}/releases`);
    const release = releases.find(row => row.id === values.release && row.deploymentId === values.brain && row.targetProfileId === values.target);
    requireThat(release, 'The exact Main-provided knowledge release was not found.');
    report.installation = installation;
    report.catalogue = catalogue;
    report.knowledgeRelease = {id: release.id, deploymentId: release.deploymentId, targetProfileId: release.targetProfileId,
      status: release.status, verificationStatus: release.verificationStatus, provisioningStatus: release.provisioningStatus};
    report.baselineAppCount = before.length;
    engagePhase = true;
    await page.goto(consoleOrigin + '/ai-workspaces');
    report.consoleAssets = await page.locator('script[type="module"][src]').evaluateAll(nodes => nodes.map(node => new URL(node.src).pathname));
    await page.getByRole('link', {name: 'Create Engage app', exact: true}).click();
    const dialog = page.getByRole('dialog', {name: 'Create Engage app', exact: true}); await dialog.waitFor();
    await dialog.getByLabel('Workspace name', {exact: true}).fill('Local Engage inspection - unsaved');
    await dialog.getByLabel('App slug', {exact: true}).fill('local-engage-inspection-unsaved');
    await dialog.getByText(`Creates <slug>.${installation.engage.baseDomain}`, {exact: true}).waitFor();
    const purpose = dialog.getByRole('combobox', {name: /^App purpose(?:\s|$)/}); await purpose.waitFor();
    report.purposeEnabled = await purpose.isEnabled();
    if (report.purposeEnabled) {
      await purpose.click(); await page.getByRole('option', {name: /^Answer questions/}).waitFor();
      await page.getByRole('option', {name: /^Answer questions/}).click();
      report.purpose = 'Answer questions';
    } else report.purpose = 'Awaiting explicit Brain connection';
    const screenshot = async (name, width, focus) => {
      await page.setViewportSize({width, height: width < 600 ? 844 : 900});
      await page.waitForFunction(() => document.documentElement.scrollWidth <= innerWidth + 1);
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
      if (focus) await focus.scrollIntoViewIfNeeded();
      const file = `${name}-${width}.png`;
      await page.screenshot({path: path.join(values.out, file), fullPage: true, animations: 'disabled', caret: 'hide'});
      chmodSync(path.join(values.out, file), 0o600); report.screenshots.push(file); save();
    };
    for (const width of [1280, 390]) {
      await screenshot('first-create-unsaved', width, dialog.getByLabel('Workspace name', {exact: true}));
      await screenshot('configured-app-domain', width, dialog.getByLabel('App slug', {exact: true}));
    }
    await page.setViewportSize({width: 1280, height: 900});
    await dialog.getByRole('button', {name: /^(Connect|Change) (smart brain|brain)$/i}).first().click();
    const connection = page.getByRole('dialog', {name: /^Connect (smart brain|brain)$/i}); await connection.waitFor();
    await connection.getByRole('combobox', {name: /^(Smart Brain|Brain)$/i}).click();
    await page.getByRole('listbox').waitFor();
    let selected;
    for (const option of await page.getByRole('option').all()) if (await option.getAttribute('data-value') === values.brain) selected = option;
    requireThat(selected, 'The actual owner cannot select the reviewed knowledge Brain.'); await selected.click();
    await connection.getByRole('button', {name: 'Change connection', exact: true}).click();
    await connection.getByRole('combobox', {name: /^Runtime release(?:\s|$)/}).click();
    await page.getByRole('listbox').waitFor();
    for (const option of await page.getByRole('option').all()) if (await option.getAttribute('data-value') === values.release) {
      report.releaseOption = {present: true, disabled: await option.getAttribute('aria-disabled') === 'true', text: await option.innerText()};
    }
    requireThat(report.releaseOption?.present, 'The exact release is not shown in the existing connection form.');
    await screenshot('exact-release-not-submitted', 1280);
    await page.keyboard.press('Escape');
    await connection.getByRole('button', {name: 'Cancel', exact: true}).click();
    await dialog.getByRole('button', {name: 'Cancel', exact: true}).click();
    await dialog.waitFor({state: 'hidden'});
    const after = await read(collection); requireThat(after.length === 0, 'An app appeared; this read-only inspection did not submit it.');
    report.finalAppCount = after.length; report.saasOfferRequests = offers.length;
    requireThat(!offers.length && !report.blockedRequests.length && !report.pageErrors.length && !report.httpFailures.length,
      'Actual inspection encountered an unexpected dependency, attempted write, browser exception or HTTP failure.');
    await page.getByRole('button', {name: 'Sign out', exact: true}).first().click(); authenticated = false;
    requireThat((await read('/api/platform/auth/session')).authenticated === false, 'Own logout was not observed.');
    report.status = 'READ_ONLY_UI_INSPECTED'; report.finishedAt = new Date().toISOString(); save();
    process.stdout.write(JSON.stringify({status: report.status, firstCreateUiVerified: false, appCreated: false,
      connectionCreated: false, purpose: report.purpose, releaseOption: report.releaseOption, output: values.out}) + '\n');
  } catch (error) {
    report.status = 'INSPECTION_INCOMPLETE'; report.error = error.name; report.reason = error.message;
    if (authenticated) {
      await page?.screenshot({path: path.join(values.out, 'incomplete.png'), animations: 'disabled'})
        .then(() => chmodSync(path.join(values.out, 'incomplete.png'), 0o600)).catch(() => {});
    }
    save(); throw Error('Real read-only inspection incomplete; private observations retained, no creation receipt emitted.');
  } finally {
    if (authenticated) {
      const clicked = await page?.getByRole('button', {name: 'Sign out', exact: true}).first().click({timeout: 1500}).then(() => true).catch(() => false);
      if (!clicked) await context?.request.post(api + '/api/platform/auth/logout', {maxRedirects: 0, timeout: 5000}).catch(() => {});
    }
    await context?.close(); await browser?.close();
  }
}
if (process.argv[1] && pathToFileURL(path.resolve(process.argv[1])).href === import.meta.url) main().catch(error => {
  process.stderr.write(error.message + '\n'); process.exitCode = 1;
});
