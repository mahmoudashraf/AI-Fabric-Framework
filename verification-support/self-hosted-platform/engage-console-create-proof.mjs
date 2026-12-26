import {chmodSync, lstatSync, mkdirSync, realpathSync, writeFileSync} from 'node:fs';
import path from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {parseArgs} from 'node:util';
import {privateJson, privateWrite} from './journey-api.mjs';
import {EngageProofBlocked, requireNormalBrowserTls} from './engage-browser-policy.mjs';
import {guardProofServiceWorkers} from './proof-browser-guards.mjs';

const repository = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const requireThat = (condition, code, message) => { if (!condition) throw new EngageProofBlocked(code, message); };
const text = value => typeof value === 'string' && value.trim().length > 0;
const normalized = value => typeof value === 'string' ? value.toLowerCase().replaceAll('_', '-') : '';
const HELP = `Usage: node verification-support/self-hosted-platform/engage-console-create-proof.mjs
  --plan /absolute/private/engage-ui-create-plan.private.json
  --credentials /absolute/private/first-admin.private.json
  --bootstrap /absolute/private/bootstrap-response.private.json
  [--execute --out /absolute/private/new-engage-ui-proof]

Default: PENDING_NOT_EXECUTED, no browser/network. Execute only after Main confirms refresh readiness.
Real Console owner sign-in and first app creation through the normal form, no mocks.
Permitted business writes: at most one normal connection create and exactly one app draft create.
No update/bind/publish/apply/activate/index/AI calls or automatic retry. Existing apps block first-create proof.
Plan schema loomai-local-engage-ui-create-plan-v1: customerId, ownerActorId, brainId,
targetProfileId, releaseId, environmentName, baseDomain, appSlug, displayName, assistantLabel,
apiOrigin=http://127.0.0.1:19888, consoleOrigin=http://127.0.0.1:19881.
Use the actual owner export; no administrator login. All inputs 0600; output new/private/outside repo.
`;

export function createPlan(input, credentials, bootstrap) {
  requireThat(input?.schemaVersion === 'loomai-local-engage-ui-create-plan-v1'
    && input.apiOrigin === 'http://127.0.0.1:19888' && input.consoleOrigin === 'http://127.0.0.1:19881',
  'LOCAL_CREATE_PLAN_REQUIRED', 'Use the explicit local owner first-create plan; no live or inferred origins.');
  requireThat(['customerId', 'ownerActorId', 'brainId', 'targetProfileId', 'releaseId', 'environmentName', 'baseDomain',
    'appSlug', 'displayName', 'assistantLabel'].every(key => text(input[key]))
    && input.displayName.length <= 255 && input.assistantLabel.length <= 128
    && /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(input.appSlug)
    && /^[a-z0-9.-]+$/.test(input.baseDomain) && input.baseDomain.includes('.')
    && new URL(`https://${input.appSlug}.${input.baseDomain}`).hostname === `${input.appSlug}.${input.baseDomain}`,
  'EXACT_CREATE_SCOPE_REQUIRED', 'Name the exact owner, Brain, target, verified release, app address and visible names.');
  const email = credentials?.ownerEmail?.trim().toLowerCase();
  requireThat(text(email) && text(credentials?.ownerPassword) && input.ownerActorId === email
    && bootstrap?.customerId === input.customerId && text(bootstrap?.ownerUserId) && text(bootstrap?.adminUserId)
    && bootstrap.ownerUserId !== bootstrap.adminUserId,
  'OWNER_EXPORT_REQUIRED', 'The reviewed plan must match the actual exported customer owner and separate administrator receipt.');
  return {...input, ownerActorId: email, appUrl: `https://${input.appSlug}.${input.baseDomain}`};
}

export function requireOwner(account, plan) {
  requireThat(account?.authenticated === true && account.role === 'CUSTOMER_ADMIN' && account.authenticationMode === 'SESSION'
    && account.actorId === plan.ownerActorId && account.customerId === plan.customerId
    && account.canManageUsers === false && account.canManageSecrets === false && account.canCreateCustomers === false,
  'EXACT_OWNER_REQUIRED', 'Only the real scoped local customer owner may perform this first-create proof.');
}

export function requireVerifiedScope(plan, {installation, customers, portfolio, targets, releases, apps}) {
  requireThat(installation?.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL'
    && installation.setupRequired === false && installation.engage?.baseDomain === plan.baseDomain,
  'REFRESHED_INSTALLATION_REQUIRED', 'The refreshed local installation response must expose the exact configured app domain.');
  requireThat(Array.isArray(apps) && apps.length === 0, 'FIRST_APP_ALREADY_EXISTS',
    'This owner already has an app; reconcile its exact receipt instead of creating another first-app fixture.');
  const customer = customers?.find(row => row.id === plan.customerId);
  const brain = portfolio?.find(row => row.deploymentId === plan.brainId);
  const target = targets?.find(row => row.id === plan.targetProfileId);
  const release = releases?.find(row => row.id === plan.releaseId);
  requireThat(customers?.length === 1 && Array.isArray(customer?.consumers) && brain && brain.offerId === null
    && target?.active === true && target.environmentName === plan.environmentName
    && release?.deploymentId === plan.brainId && release.targetProfileId === plan.targetProfileId
    && release.status === 'APPLIED_VERIFIED' && release.verificationStatus === 'PASSED' && release.provisioningStatus === 'ACTIVE',
  'EXACT_VERIFIED_LOCAL_SCOPE_REQUIRED', 'The owner must have this no-offer Brain, active target and exact genuinely verified release.');
  return {customer, brain, target, release};
}

export function requireExactConnection(connection, plan) {
  requireThat(text(connection?.consumerId) && connection.customerId === plan.customerId && connection.status === 'ACTIVE'
    && connection.boundDeploymentId === plan.brainId && connection.boundTargetProfileId === plan.targetProfileId
    && connection.boundReleaseId === plan.releaseId && Number.isInteger(connection.bindingRevision),
  'EXACT_UI_CONNECTION_REQUIRED', 'The UI-selected connection must retain the reviewed owner, Brain, target and release.');
}

export function requireCreateRequest(request, key, plan, consumerId) {
  requireThat(text(key) && request?.consumerId === consumerId && request.displayName === plan.displayName
    && request.experiencePackCode === 'generic-workspace' && request.experiencePackVersion === '1.0.0'
    && normalized(request.connectionMode) === 'public-runtime-anonymous' && request.connectionProfileCode === 'runtime-anonymous-direct'
    && request.connectionProfileVersion === '1.0.0' && normalized(request.deliveryMode) === 'standalone'
    && normalized(request.interactionPolicy) === 'public' && request.authProfileCode === 'none' && request.authProfileVersion === '1.0.0'
    && Object.keys(request.authConfiguration ?? {missing: true}).length === 0
    && Object.keys(request.connectionConfiguration ?? {missing: true}).length === 0
    && Array.isArray(request.allowedOrigins) && request.allowedOrigins.length === 0
    && Array.isArray(request.customDomains) && request.customDomains.length === 0 && request.appSlug === plan.appSlug
    && request.configuration?.app?.assistantLabel === plan.assistantLabel
    && request.configuration?.capabilities?.currentPage === false && request.configuration.capabilities.handover === false,
  'UNREVIEWED_APP_CREATE', 'Only the exact generic anonymous knowledge draft from the reviewed form may be created.');
}

export function requireSavedInstallation(installation, plan, consumerId) {
  requireThat(text(installation?.installationId) && installation.customerId === plan.customerId && installation.consumerId === consumerId
    && installation.deploymentId === plan.brainId && installation.releaseId === plan.releaseId
    && installation.status === 'DRAFT' && installation.appSlug === plan.appSlug && installation.appUrl === plan.appUrl
    && normalized(installation.deliveryMode) === 'standalone' && normalized(installation.interactionPolicy) === 'public'
    && installation.experiencePackCode === 'generic-workspace' && installation.authProfileCode === 'none'
    && installation.connectionProfileCode === 'runtime-anonymous-direct' && Array.isArray(installation.allowedOrigins)
    && installation.allowedOrigins.length === 1 && installation.allowedOrigins[0] === plan.appUrl,
  'SAVED_UI_INSTALLATION_CHANGED', 'The actual saved draft must match the exact UI app address and verified connection, not an activation claim.');
}

export function mutationGate() {
  let armed = false, submitted = false;
  return {arm() { armed = true; }, accept() { if (!armed || submitted) return false; submitted = true; return true; },
    get submitted() { return submitted; }};
}

async function execute(plan, credentials, out, planFile) {
  writeFileSync(planFile + '.execution-lock.private.json', JSON.stringify({status: 'RESERVED', out, at: new Date().toISOString()}) + '\n',
    {mode: 0o600, flag: 'wx'});
  mkdirSync(out, {mode: 0o700});
  requireThat(!lstatSync(out).isSymbolicLink() && !realpathSync(out).startsWith(repository + path.sep),
    'PRIVATE_OUTPUT_REQUIRED', 'Actual owner proof must remain outside the repository in a new private directory.');
  const report = {schemaVersion: 'loomai-local-engage-ui-create-v1', status: 'STARTED', startedAt: new Date().toISOString(),
    customerId: plan.customerId, ownerActorId: plan.ownerActorId, brainId: plan.brainId, targetProfileId: plan.targetProfileId,
    releaseId: plan.releaseId, environmentName: plan.environmentName, appSlug: plan.appSlug, appUrl: plan.appUrl,
    consoleOrigin: plan.consoleOrigin, apiOrigin: plan.apiOrigin, firstCreateUiVerified: false, activated: false,
    screenshots: [], failures: [], checks: {baselineAppCount: null}, networkFailures: []};
  const save = () => privateWrite(out, 'result.private.json', report);
  const connectionGate = mutationGate(), createGate = mutationGate(), errors = [], responseTasks = new Set();
  const customer = `/api/platform/customers/${encodeURIComponent(plan.customerId)}`;
  const collection = customer + '/ai-workspace-installations', connectionPath = customer + '/ai-workspaces/connections';
  let browser, context, page, loggedIn = false, engagePhase = false, chosenConnection;
  let createObserved, connectionObserved;
  const boundary = () => requireThat(errors.length === 0, 'UI_PROOF_BOUNDARY_FAILED', 'An unexpected request or browser error blocked proof; no business write is retried.');
  save();
  try {
    const {chromium} = await import('../../Platfrom/ui/node_modules/playwright/index.mjs');
    browser = await chromium.launch({headless: true});
    const session = await browser.newBrowserCDPSession();
    requireNormalBrowserTls((await session.send('Browser.getBrowserCommandLine')).arguments); await session.detach();
    context = await browser.newContext({viewport: {width: 1280, height: 900}, reducedMotion: 'reduce', ignoreHTTPSErrors: false});
    await guardProofServiceWorkers(context, () => errors.push('UNEXPECTED_SERVICE_WORKER'));
    const read = async resource => {
      requireThat(resource.startsWith('/api/') && !resource.startsWith('//'), 'RELATIVE_READ_REQUIRED', 'Only explicit owner API reads are supported.');
      const response = await context.request.get(plan.apiOrigin + resource, {maxRedirects: 0, timeout: 30000});
      requireThat(response.ok(), 'OWNER_READ_FAILED', 'An actual owner read failed; no lifecycle command was submitted.');
      return response.json();
    };
    await context.route('**/*', async route => {
      const request = route.request(), url = new URL(request.url()), method = request.method();
      if (![plan.apiOrigin, plan.consoleOrigin].includes(url.origin)) { errors.push('EXTERNAL_REQUEST'); await route.abort('blockedbyclient'); return; }
      if (engagePhase && url.pathname === '/api/customer-self-service/catalogue') {
        errors.push('SAAS_OFFER_DEPENDENCY'); await route.abort('blockedbyclient'); return;
      }
      if (['GET', 'HEAD', 'OPTIONS'].includes(method)) { await route.continue(); return; }
      if (url.origin !== plan.apiOrigin || method !== 'POST') { errors.push('UNEXPECTED_WRITE'); await route.abort('blockedbyclient'); return; }
      if (url.pathname === '/api/platform/auth/login' || url.pathname === '/api/platform/auth/logout') { await route.continue(); return; }
      try {
        if (url.pathname === connectionPath) {
          boundary();
          const payload = request.postDataJSON();
          requireThat(payload?.deploymentId === plan.brainId && payload.targetProfileId === plan.targetProfileId
            && payload.releaseId === plan.releaseId && text(payload.operationKey) && connectionGate.accept(),
          'UNREVIEWED_CONNECTION_CREATE', 'Only one UI connection to this exact verified release is permitted.');
          report.connectionRequest = payload; report.status = 'CONNECTION_SUBMITTED'; save();
        } else if (url.pathname === collection) {
          boundary();
          const payload = request.postDataJSON(), key = request.headers()['idempotency-key'];
          requireCreateRequest(payload, key, plan, chosenConnection?.consumerId);
          requireThat(createGate.accept(), 'DUPLICATE_APP_CREATE', 'The app draft may be submitted only once.');
          report.createRequest = payload; report.createIdempotencyKey = key; report.status = 'APP_CREATE_SUBMITTED'; save();
        } else throw new EngageProofBlocked('UNEXPECTED_WRITE', 'Publish, apply, activation, binding and AI requests are not allowed.');
      } catch (error) { errors.push(error instanceof EngageProofBlocked ? error.code : 'UNINSPECTED_WRITE'); await route.abort('blockedbyclient'); return; }
      await route.continue();
    });
    context.on('response', response => {
      const request = response.request(), url = new URL(response.url());
      if (response.status() >= 400) report.networkFailures.push({method: request.method(), path: url.pathname, status: response.status()});
      if (request.method() !== 'POST' || ![collection, connectionPath].includes(url.pathname)) return;
      const task = (async () => {
        requireThat(response.ok(), 'UI_WRITE_FAILED', 'The actual form write failed; no repeat submission is allowed.');
        const value = await response.json();
        if (url.pathname === collection) { createObserved = value; report.createResponse = value; }
        else { connectionObserved = value; report.connectionResponse = value; }
        save();
      })().catch(error => errors.push(error instanceof EngageProofBlocked ? error.code : 'UNINSPECTED_UI_RESPONSE'));
      responseTasks.add(task); task.finally(() => responseTasks.delete(task));
    });
    page = await context.newPage(); page.setDefaultTimeout(30000);
    page.on('pageerror', () => errors.push('BROWSER_EXCEPTION'));
    await page.goto(plan.consoleOrigin + '/sign-in?product=engage', {waitUntil: 'domcontentloaded'});
    const email = page.getByRole('textbox', {name: /^Email/}), password = page.getByLabel(/^Password/);
    await email.fill(plan.ownerActorId); await password.fill(credentials.ownerPassword);
    const login = page.waitForResponse(response => new URL(response.url()).pathname === '/api/platform/auth/login' && response.request().method() === 'POST');
    await password.press('Enter'); const loginResponse = await login;
    requireThat(loginResponse.ok(), 'OWNER_LOGIN_FAILED', 'The real owner could not sign in through the local form.');
    requireOwner(await loginResponse.json(), plan); loggedIn = true;
    await page.waitForURL(url => url.pathname !== '/sign-in');
    requireOwner(await read('/api/platform/auth/session'), plan);
    const installation = await read('/api/platform/installation');
    const customers = await read('/api/platform/customers');
    const portfolio = await read('/api/customer-self-service/deployments');
    const targets = await read(`/api/deployments/${encodeURIComponent(plan.brainId)}/target-profiles`);
    const releases = await read(`/api/deployments/${encodeURIComponent(plan.brainId)}/releases`);
    const apps = await read(collection);
    const scope = requireVerifiedScope(plan, {installation, customers, portfolio, targets, releases, apps});
    report.checks.baselineAppCount = apps.length;
    report.verifiedRelease = Object.fromEntries(['id', 'deploymentId', 'targetProfileId', 'status', 'verificationStatus',
      'provisioningStatus', 'sourceArtifactId'].map(key => [key, scope.release[key]]));
    report.baselineConsumerIds = scope.customer.consumers.map(row => row.consumerId);
    boundary();
    engagePhase = true;
    await page.goto(plan.consoleOrigin + '/ai-workspaces', {waitUntil: 'domcontentloaded'});
    const runtimeBase = await page.evaluate(() => window.__PLATFORM_RUNTIME_CONFIG__?.apiBaseUrl);
    const runtimeUrl = new URL(runtimeBase);
    requireThat(runtimeUrl.origin === plan.apiOrigin && runtimeUrl.pathname === '/' && !runtimeUrl.username
      && !runtimeUrl.password && !runtimeUrl.search && !runtimeUrl.hash,
    'CONSOLE_API_CHANGED', 'The actual Console must use the reviewed local API without a hosted fallback or embedded credentials.');
    report.consoleAssets = await page.locator('script[type="module"][src]').evaluateAll(nodes => nodes.map(node => new URL(node.src).pathname));
    await page.getByRole('link', {name: 'Create Engage app', exact: true}).click();
    const dialog = page.getByRole('dialog', {name: 'Create Engage app', exact: true}); await dialog.waitFor();
    await dialog.getByRole('button', {name: /^(Connect|Change) (smart brain|brain)$/i}).first().click();
    const connectionDialog = page.getByRole('dialog', {name: /^Connect (smart brain|brain)$/i}); await connectionDialog.waitFor();
    const choose = async (label, value) => {
      await connectionDialog.getByRole('combobox', {name: label}).click();
      await page.getByRole('listbox').waitFor();
      // MUI option values retain the exact server IDs even when visible labels are dates.
      const options = page.getByRole('option');
      let selected;
      for (const item of await options.all()) if (await item.getAttribute('data-value') === value) { selected = item; break; }
      requireThat(selected, 'EXACT_UI_OPTION_MISSING', 'The actual form does not offer the reviewed Brain, environment or release.');
      await selected.click(); await page.getByRole('listbox').waitFor({state: 'hidden'});
    };
    await choose(/^(Smart Brain|Brain)$/i, plan.brainId);
    await connectionDialog.getByRole('button', {name: 'Change connection', exact: true}).click();
    await choose('Environment', plan.environmentName);
    await choose('Runtime release', plan.releaseId);
    const matches = scope.customer.consumers.filter(row => row.customerId === plan.customerId && row.status === 'ACTIVE'
      && row.boundDeploymentId === plan.brainId && row.boundTargetProfileId === plan.targetProfileId && row.boundReleaseId === plan.releaseId);
    if (matches.length > 1) await choose('Existing connection', 'new');
    connectionGate.arm();
    await connectionDialog.getByRole('button', {name: /^Use this (smart brain|brain)$/i}).click();
    await connectionDialog.waitFor({state: 'hidden'}); await Promise.all([...responseTasks]); boundary();
    if (connectionObserved) chosenConnection = connectionObserved;
    else { requireThat(matches.length === 1, 'UI_CONNECTION_UNCONFIRMED', 'No exact existing or newly created connection was observed.'); chosenConnection = matches[0]; }
    requireExactConnection(chosenConnection, plan);
    const consumers = await read(customer + '/consumers');
    chosenConnection = consumers.find(row => row.consumerId === chosenConnection.consumerId);
    requireExactConnection(chosenConnection, plan);
    report.connection = chosenConnection;
    report.connectionOrigin = connectionGate.submitted ? 'UI_CREATED' : 'EXISTING_EXACT_REUSED';
    save();
    const purpose = dialog.getByRole('combobox', {name: /^App purpose(?:\s|$)/});
    await purpose.click();
    await page.getByRole('option', {name: /^Answer questions/}).click();
    await page.getByRole('listbox').waitFor({state: 'hidden'});
    await dialog.getByLabel('Workspace name', {exact: true}).fill(plan.displayName);
    await dialog.getByLabel('Assistant name', {exact: true}).fill(plan.assistantLabel);
    await dialog.getByLabel('App slug', {exact: true}).fill(plan.appSlug);
    await dialog.getByText(`Creates <slug>.${plan.baseDomain}`, {exact: true}).waitFor();
    const screenshot = async (name, width, focus) => {
      await page.setViewportSize({width, height: width < 600 ? 844 : 900});
      await page.waitForFunction(() => document.documentElement.scrollWidth <= innerWidth + 1);
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
      if (focus) await focus.scrollIntoViewIfNeeded();
      const file = `${name}-${width}.png`;
      await page.screenshot({path: path.join(out, file), fullPage: true, animations: 'disabled', caret: 'hide'});
      chmodSync(path.join(out, file), 0o600); report.screenshots.push(file); save();
    };
    const saveButton = dialog.getByRole('button', {name: 'Save draft', exact: true});
    requireThat(await saveButton.isEnabled(), 'FIRST_APP_FORM_BLOCKED', 'The real no-offer first-app form must allow saving after explicit connection.');
    for (const width of [1280, 390]) {
      await screenshot('first-app-form', width, dialog.getByLabel('Workspace name', {exact: true}));
      await screenshot('first-app-address', width, dialog.getByLabel('App slug', {exact: true}));
    }
    await page.setViewportSize({width: 1280, height: 900});
    requireOwner(await read('/api/platform/auth/session'), plan);
    requireExactConnection((await read(customer + '/consumers')).find(row => row.consumerId === chosenConnection.consumerId), plan);
    requireThat((await read(collection)).length === 0, 'FIRST_APP_RACE', 'An app appeared during preparation; do not create a duplicate fixture.');
    boundary(); createGate.arm(); await saveButton.click();
    await dialog.waitFor({state: 'hidden'}); await Promise.all([...responseTasks]); boundary();
    requireSavedInstallation(createObserved, plan, chosenConnection.consumerId);
    const saved = await read(collection + '/' + encodeURIComponent(createObserved.installationId));
    requireSavedInstallation(saved, plan, chosenConnection.consumerId);
    const after = await read(collection);
    requireThat(after.length === 1 && after[0].installationId === saved.installationId, 'UNIQUE_SAVED_APP_REQUIRED', 'Only the exact UI-created first app may exist.');
    report.installationId = saved.installationId; report.consumerId = saved.consumerId; report.installation = saved;
    await page.getByRole('complementary', {name: `${plan.displayName} details`, exact: true}).waitFor();
    for (const width of [1280, 390]) await screenshot('saved-draft-inspector', width);
    await page.setViewportSize({width: 1280, height: 900});
    const logout = page.waitForResponse(response => new URL(response.url()).pathname === '/api/platform/auth/logout' && response.request().method() === 'POST');
    await page.getByRole('button', {name: 'Sign out', exact: true}).first().click();
    const loggedOut = await logout;
    requireThat(loggedOut.ok(), 'OWNER_LOGOUT_FAILED', 'Own normal logout request failed.');
    await loggedOut.finished(); loggedIn = false;
    requireThat((await read('/api/platform/auth/session')).authenticated === false, 'OWNER_LOGOUT_UNCONFIRMED', 'Own normal session logout must be observed.');
    boundary();
    requireThat(report.networkFailures.length === 0, 'UI_HTTP_FAILURE', 'The actual Console received an HTTP failure; first-create proof remains incomplete.');
    report.status = 'PASS'; report.firstCreateUiVerified = true; report.observedAt = new Date().toISOString();
    report.checks = {...report.checks, actualOwnerLogin: true, exactVerifiedConnection: true, noSaasOffers: true,
      oneFormCreate: createGate.submitted, savedDraftReadBack: true, ownSessionLoggedOut: true};
    save(); privateWrite(out, 'engage-ui-create-receipt.private.json', report); return report;
  } catch (error) {
    report.status = createGate.submitted || connectionGate.submitted ? 'INCOMPLETE_NO_RETRY' : 'BLOCKED';
    report.failures = [...new Set([...errors, error instanceof EngageProofBlocked ? error.code : 'BROWSER_OR_UI_NOT_READY'])];
    report.failureDetail = error.message.split(credentials.ownerPassword).join('[REDACTED]').slice(0, 3000);
    report.observedAt = new Date().toISOString(); save();
    throw new EngageProofBlocked(report.failures.at(-1), 'Actual first-create UI proof is not proven; inspect its private receipt before any retry.');
  } finally {
    if (loggedIn) await page?.getByRole('button', {name: 'Sign out', exact: true}).first().click({timeout: 1500}).catch(() => {});
    await context?.close(); await browser?.close();
  }
}

export async function main(args = process.argv.slice(2)) {
  const {values} = parseArgs({args, options: {plan: {type: 'string'}, credentials: {type: 'string'}, bootstrap: {type: 'string'},
    out: {type: 'string'}, execute: {type: 'boolean', default: false}, help: {type: 'boolean', default: false}}});
  if (values.help) { process.stdout.write(HELP); return; }
  requireThat(['plan', 'credentials', 'bootstrap'].every(key => values[key] && path.isAbsolute(values[key]))
    && (!values.execute || values.out && path.isAbsolute(values.out)) && (values.execute || !values.out),
  'PRIVATE_EXPLICIT_INPUTS_REQUIRED', 'Use absolute private inputs; only explicit execution may reserve a new output directory.');
  const credentials = privateJson(values.credentials), plan = createPlan(privateJson(values.plan), credentials, privateJson(values.bootstrap));
  const result = values.execute ? await execute(plan, credentials, values.out, values.plan) : {status: 'PENDING_NOT_EXECUTED', firstCreateUiVerified: false};
  process.stdout.write(JSON.stringify({status: result.status, firstCreateUiVerified: result.firstCreateUiVerified,
    activated: false, ...(values.execute ? {output: values.out} : {})}) + '\n');
}
if (process.argv[1] && pathToFileURL(path.resolve(process.argv[1])).href === import.meta.url) main().catch(error => {
  process.stderr.write(JSON.stringify({status: 'NOT_PROVEN', firstCreateUiVerified: false,
    code: error instanceof EngageProofBlocked ? error.code : 'PRIVATE_INPUT_OR_OUTPUT_INVALID'}) + '\n'); process.exitCode = 1;
});
