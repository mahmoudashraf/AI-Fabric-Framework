import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'node:http';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync, symlinkSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { createProposalGateway } from '../../Platfrom/loomai-site/deploy/container/proposals.mjs';
import { byteRange } from '../../Platfrom/loomai-site/deploy/container/proposal-media.mjs';
import { protectedMediaUrl, externalDemoUrl } from '../../Platfrom/loomai-site/deploy/container/proposal-ui/portal-experience.js';

test('media URLs are confined to the current proposal and inert file types', () => {
  assert.equal(protectedMediaUrl('walkthrough.mp4', '/proposals/example'), '/proposals/example/media/walkthrough.mp4');
  for (const value of ['../secret.mp4', 'x.mp4?code=secret', '//evil.example/x', 'file.svg', 'file.html', 'x%2emp4', 'File.mp4']) assert.equal(protectedMediaUrl(value, '/proposals/example'), null);
  for (const route of ['/founder', '/proposals/example/other', '/proposals/../secret', '/proposals/ex%61mple']) assert.equal(protectedMediaUrl('x.mp4', route), null);
  assert.equal(externalDemoUrl('https://example.com/demo'), 'https://example.com/demo');
  for (const url of ['javascript:alert(1)', 'https://user:password@example.com', 'https://example.com/?code=x', 'http://example.com']) assert.equal(externalDemoUrl(url), null);
});

test('byte ranges support phones and reject multipart, unsafe or unsatisfiable requests', () => {
  assert.deepEqual(byteRange(undefined, 10), { start: 0, end: 9, partial: false });
  assert.deepEqual(byteRange('bytes=2-4', 10), { start: 2, end: 4, partial: true });
  assert.deepEqual(byteRange('bytes=7-', 10), { start: 7, end: 9, partial: true });
  assert.deepEqual(byteRange('bytes=-3', 10), { start: 7, end: 9, partial: true });
  assert.deepEqual(byteRange('bytes=0-999', 10), { start: 0, end: 9, partial: true });
  for (const range of ['bytes=-0', 'bytes=10-', 'bytes=5-2', 'bytes=0-2,5-7', 'bytes=-', 'bytes=999999999999999999999999-', 'bad']) assert.equal(byteRange(range, 10), null);
});

test('media rechecks scope, revocation, manifest and outages for full, HEAD and range requests', async t => {
  const directory = mkdtempSync(path.join(tmpdir(), 'proposal-media-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  mkdirSync(path.join(directory, 'example')); mkdirSync(path.join(directory, 'other'));
  writeFileSync(path.join(directory, 'example', 'journey.mp4'), '0123456789');
  writeFileSync(path.join(directory, 'example', 'unlisted.mp4'), 'never serve');
  writeFileSync(path.join(directory, 'other', 'journey.mp4'), 'another proposal');
  symlinkSync(path.join(directory, 'other', 'journey.mp4'), path.join(directory, 'example', 'symlink.mp4'));
  const token = 't'.repeat(43);
  let revoked = false, unavailable = false, decisions = 0;
  const gateway = createProposalGateway({ endpoint: 'https://project.example/functions/v1/customer-proposals', gatewayKey: 'k'.repeat(43), mediaDirectory: directory,
    fetchImpl: async (_url, options) => {
      decisions++;
      const input = JSON.parse(options.body);
      if (unavailable) return Response.json({ error: 'UNAVAILABLE' }, { status: 503 });
      if (revoked || input.token !== token || input.slug !== 'example') return Response.json({ error: 'ACCESS_DENIED' }, { status: 401 });
      return Response.json({ presentation: { media: ['journey.mp4', 'symlink.mp4'] } });
    }
  });
  const server = createServer(async (req, res) => { if (!await gateway(req, res, new URL(req.url, 'http://localhost'))) { res.writeHead(404); res.end(); } });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => { server.close(resolve); server.closeAllConnections(); }));
  const origin = `http://127.0.0.1:${server.address().port}`;
  const cookie = `__Secure-loomai-proposal-example=${token}`;
  const request = (name = 'journey.mp4', options = {}) => fetch(`${origin}/proposals/example/media/${name}`, { ...options, headers: { Cookie: cookie, ...options.headers } });
  const anon = await fetch(`${origin}/proposals/example/media/journey.mp4`, { headers: { Range: 'bytes=0-1' } });
  assert.equal(anon.status, 401); assert.equal(decisions, 0);
  const full = await request(); assert.equal(full.status, 200); assert.equal(await full.text(), '0123456789');
  assert.equal(full.headers.get('cache-control'), 'private, no-store');
  assert.equal(full.headers.get('content-type'), 'video/mp4');
  const head = await request('journey.mp4', { method: 'HEAD' }); assert.equal(head.status, 200); assert.equal(await head.text(), '');
  const range = await request('journey.mp4', { headers: { Range: 'bytes=2-4' } }); assert.equal(range.status, 206); assert.equal(await range.text(), '234');
  assert.equal(range.headers.get('content-range'), 'bytes 2-4/10');
  assert.equal((await request('journey.mp4', { headers: { Range: 'bytes=10-' } })).status, 416);
  assert.equal((await request('unlisted.mp4')).status, 404);
  assert.equal((await request('symlink.mp4')).status, 404);
  const cross = await fetch(`${origin}/proposals/other/media/journey.mp4`, { headers: { Cookie: cookie.replace('-example=', '-other=') } });
  assert.equal(cross.status, 401);
  const prior = decisions; revoked = true;
  assert.equal((await request('journey.mp4', { headers: { Range: 'bytes=0-1' } })).status, 401);
  assert.equal(decisions, prior + 1);
  unavailable = true;
  assert.equal((await request()).status, 503);
  assert.equal((await request('journey.mp4', { method: 'POST' })).status, 405);
});
