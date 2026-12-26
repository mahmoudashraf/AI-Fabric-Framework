import assert from 'node:assert/strict';
import test from 'node:test';
import {runInNewContext} from 'node:vm';
import {blockServiceWorkerRegistration, guardProofServiceWorkers} from './proof-browser-guards.mjs';

test('opaque sandbox serviceWorker getter stays isolated without a runner-induced SecurityError', () => {
  const navigator = {get serviceWorker() { throw new DOMException('Opaque origin', 'SecurityError'); }};
  assert.doesNotThrow(() => runInNewContext(`(${blockServiceWorkerRegistration.toString()})()`, {navigator, DOMException}));
});

test('fresh-context service worker registration stays blocked before it can escape request routing', async () => {
  let nativeCalls = 0;
  const navigator = {serviceWorker: {register: async () => { nativeCalls++; }}};
  runInNewContext(`(${blockServiceWorkerRegistration.toString()})()`, {navigator});
  await assert.rejects(navigator.serviceWorker.register('/sw.js'), /forbids service worker registration/);
  assert.equal(nativeCalls, 0);
});

test('guard is installed before pages and reports any unexpected worker without a browser fixture', async () => {
  const calls = [], unexpected = () => {};
  await guardProofServiceWorkers({addInitScript: async callback => calls.push(callback), on: (event, callback) => calls.push([event, callback])}, unexpected);
  assert.equal(calls[0], blockServiceWorkerRegistration);
  assert.deepEqual(calls[1], ['serviceworker', unexpected]);
});
