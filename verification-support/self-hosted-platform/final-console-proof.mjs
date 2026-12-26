import assert from 'node:assert/strict';
import path from 'node:path';
import {chromium} from '../../Platfrom/ui/node_modules/playwright/index.mjs';
import {loadFixture, privateJson, privateWrite} from './journey-api.mjs';

const state = process.argv[2];
assert.ok(path.isAbsolute(state ?? ''), 'Use the explicit private local installation state');
const out = path.join(state, 'owner-browser', 'final-configured-ui-' + Date.now());
const {credentials} = loadFixture(state);
const assistant = privateJson(path.join(state, 'assistant-journey/authoring-actual-current.private.json'));
const handoff = privateJson(path.join(state, 'brain-journey/engage-browser-handoff.private.json'));
assert.equal(assistant.resourceKind, 'DEPLOYMENT_DRAFT');
const brainId = assistant.resourceId;
assert.match(brainId, /^dep-[a-f0-9]{8}$/);
const api = 'http://127.0.0.1:19888', consoleOrigin = 'http://127.0.0.1:19881';
const browser = await chromium.launch({headless: true});
const context = await browser.newContext({viewport: {width: 1280, height: 900}, serviceWorkers: 'block', reducedMotion: 'reduce'});
const failures = [], writes = [], screenshots = [];
let result = {status: 'STARTED', inferenceSubmitted: false, screenshots};
privateWrite(out, 'result.private.json', result);
try {
  await context.route('**/*', async route => {
    const request = route.request(), url = new URL(request.url());
    if (![api, consoleOrigin].includes(url.origin)) { failures.push('EXTERNAL_REQUEST'); await route.abort(); return; }
    if (!['GET', 'HEAD', 'OPTIONS'].includes(request.method())) {
      writes.push({path: url.pathname, method: request.method()});
      if (!['/api/platform/auth/login', '/api/platform/auth/logout', '/api/configuration-assistant/sessions', '/api/platform/preferences'].includes(url.pathname)) {
        failures.push('UNEXPECTED_WRITE_OR_INFERENCE'); await route.abort(); return;
      }
    }
    await route.continue();
  });
  context.on('response', response => { if (response.status() >= 400) failures.push('HTTP_' + response.status() + ':' + new URL(response.url()).pathname); });
  const page = await context.newPage();
  page.on('pageerror', error => failures.push('PAGE_ERROR:' + error.name));
  page.setDefaultTimeout(45000);
  await page.goto(consoleOrigin + '/sign-in');
  await page.getByRole('textbox', {name: /^Email/}).fill(credentials.ownerEmail);
  await page.getByLabel(/^Password/).fill(credentials.ownerPassword);
  await page.getByRole('button', {name: 'Sign in', exact: true}).click();
  await page.waitForURL(url => url.pathname !== '/sign-in');
  await page.goto(consoleOrigin + '/smart-brains/' + brainId + '/responses');
  const status = await (await context.request.get(api + '/api/configuration-assistant/status')).json();
  assert.ok(status.ready && status.engine === 'CONFIGURED_BRAIN' && status.autonomousEnabled);
  const panel = page.getByRole('complementary', {name: 'Build with AI'});
  await panel.waitFor();
  await panel.getByRole('button', {name: 'Autonomous', exact: true}).waitFor();
  await page.waitForFunction(() => Array.from(document.querySelectorAll('button')).some(button => button.textContent === 'Autonomous' && !button.disabled));
  assert.equal(await panel.getByRole('button', {name: 'Autonomous', exact: true}).isEnabled(), true);
  await panel.getByRole('button', {name: 'Quick edit', exact: true}).click();
  assert.equal(await panel.getByRole('button', {name: 'Quick edit', exact: true}).getAttribute('aria-pressed'), 'true');
  for (const width of [1280, 390]) {
    await page.setViewportSize({width, height: width === 390 ? 844 : 900});
    await page.screenshot({path: path.join(out, `configured-assistant-${width}.png`), animations: 'disabled'});
    screenshots.push(`configured-assistant-${width}.png`);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1), false);
  }
  await page.setViewportSize({width: 1280, height: 900});
  await page.goto(consoleOrigin + '/ai-workspaces?' + new URLSearchParams({resourceKind: 'app', resourceId: handoff.installationId, deploymentId: handoff.brainId}));
  await page.getByRole('heading', {name: 'Engage apps', exact: true}).waitFor();
  await page.getByRole('link', {name: 'Open app', exact: true}).waitFor();
  assert.equal(new URL(await page.getByRole('link', {name: 'Open app', exact: true}).getAttribute('href')).href, new URL(handoff.appUrl).href);
  await page.screenshot({path: path.join(out, 'active-engage-inspector.png'), animations: 'disabled'});
  screenshots.push('active-engage-inspector.png');
  assert.deepEqual(failures, [], 'Actual Console must have no failed, external or unexpected requests');
  const logout = await context.request.post(api + '/api/platform/auth/logout');
  assert.equal(logout.status(), 200);
  assert.equal((await (await context.request.get(api + '/api/platform/auth/session')).json()).authenticated, false);
  result = {...result, status: 'PASS', realConfiguredAssistantVisible: true, bothModesEnabled: true,
    exactActiveEngageLink: true, logoutVerified: true, writes, observedAt: new Date().toISOString()};
  privateWrite(out, 'result.private.json', result);
  console.log(JSON.stringify({status: result.status, bothModesEnabled: true, inferenceSubmitted: false, out}));
} catch (error) {
  privateWrite(out, 'result.private.json', {...result, status: 'FAILED', failures, writes, error: error.message});
  throw error;
} finally { await context.close(); await browser.close(); }
