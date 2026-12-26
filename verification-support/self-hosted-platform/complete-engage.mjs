import assert from 'node:assert/strict';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {Api, Checkpoints, loadFixture, privateJson, privateWrite, poll} from './journey-api.mjs';
import {qualificationDocument, TARGET} from './brain-journey.mjs';

export function qualificationSources(config, sourceId, version) {
  assert.match(sourceId, /^doc-[a-f0-9]{32}$/);
  assert.ok(Number.isInteger(version) && version > 0);
  const result = structuredClone(config), original = result.sources.find(s => s.id === 'document-knowledge');
  assert.ok(original?.enabled && original.adapterType === 'deployment-private-vector'
    && original.datasetRef === 'document-knowledge' && original.filters.datasetId === 'document-knowledge');
  const projection = (id, modes, filters) => {
    const source = {...structuredClone(original), id, authModes: modes, filters, marketplaceManaged: false};
    for (const key of ['marketplacePluginId', 'marketplacePluginVersion', 'marketplaceInstallId']) delete source[key];
    const existing = result.sources.find(s => s.id === id);
    if (existing) assert.deepEqual(existing, source, 'Do not replace another configured source');
    else result.sources.push(source);
  };
  if (!original.authModes.includes('PLATFORM_PROXY_SESSION')) projection('local-console-preview', ['PLATFORM_PROXY_SESSION'], {...original.filters});
  projection('approved-local-policy', ['PUBLIC_RUNTIME_ANONYMOUS'], {...original.filters,
    _aiDocumentSourceId: sourceId, _aiDocumentSourceVersion: version});
  return result;
}

export async function main(argv = process.argv.slice(2)) {
  assert.equal(argv[0], '--state'); assert.ok(path.isAbsolute(argv[1]));
  const state = argv[1], phase = argv[2] ?? 'prepare';
  assert.ok(['prepare', 'apply', 'qualify', 'public'].includes(phase));
  const receipts = path.join(state, 'brain-journey'), original = new Checkpoints(receipts, 'checkpoints.private.json');
  const cp = new Checkpoints(receipts, phase === 'public' ? 'engage-completion-v3.private.json' : 'engage-completion-v2.private.json');
  const ui = privateJson(path.join(state, 'owner-browser/engage-ui-reconciled-20261201-cd1/existing-ui-review.private.json'));
  const fixture = loadFixture(state), owner = new Api('http://127.0.0.1:19888', {receiptDir: path.join(receipts, 'engage-completion-api')});
  const read = async (url, options) => (await owner.request(url, options)).value;
  const brainId = original.value.steps.brain.result.id, sourceId = original.value.activeDocument.source.sourceId;
  const sourceVersion = original.value.activeDocument.source.activeVersion;
  assert.equal(ui.brainId, brainId); assert.equal(ui.customerId, fixture.bootstrap.customerId);
  assert.equal(original.value.documentApproval.sourceId, sourceId);
  assert.match(original.value.documentApproval.sha256, /^[a-f0-9]{64}$/);
  try {
    await owner.login(fixture.credentials.ownerEmail, fixture.credentials.ownerPassword, 'CUSTOMER_ADMIN');
    const base = `/api/platform/customers/${ui.customerId}/ai-workspace-installations/${ui.installationId}`;
    const app = await read(base);
    assert.equal(app.consumerId, ui.consumerId); assert.equal(app.appUrl, ui.appUrl); assert.equal(app.status, 'DRAFT');
    if (!cp.value.steps.config) {
      const draft = await read(`/api/deployments/${brainId}/draft`);
      assert.ok(['DRAFT', 'MODIFIED', 'PUBLISHED'].includes(draft.status), 'Use only the current editable draft');
      const sources = qualificationSources(draft.knowledgeSourceConfig, sourceId, sourceVersion);
      const entityConfig = structuredClone(draft.entityConfig);
      const fields = entityConfig['ai-entities'].document['metadata-fields'];
      for (const [name, type] of [['_aiDocumentSourceId', 'STRING'], ['_aiDocumentSourceVersion', 'NUMBER']]) {
        const field = fields.find(f => f.name === name);
        if (field) assert.ok(field.destinations.includes('VECTOR_METADATA'));
        else fields.push({name, 'data-type': type, destinations: ['VECTOR_METADATA'], required: false});
      }
      const securityConfig = structuredClone(draft.securityConfig);
      if (phase === 'public') {
        assert.equal(securityConfig.authzMode, 'ALLOW_VERIFIED', 'Do not change the existing authorization model');
        securityConfig.publicRuntimeBootstrapEnabled = true;
      }
      await cp.once('config', {draftId: draft.id, knowledgeSourceConfig: sources, entityConfig, ...(phase === 'public' ? {securityConfig} : {})},
        () => read(`/api/deployment-drafts/${draft.id}`, {method: 'PUT', body: {knowledgeSourceConfig: sources, entityConfig,
          ...(phase === 'public' ? {securityConfig} : {})}}));
    }
    const review = await cp.once('review', {installationId: ui.installationId, sourceId, sourceVersion},
      () => read(`${base}/deployment-update/review`, {method: 'POST'}));
    assert.equal(review.deploymentId, brainId); assert.equal(review.targetProfileId, TARGET);
    const publication = {draftId: review.draftId, fingerprint: review.fingerprint, expectedBindingRevision: review.expectedBindingRevision};
    const version = await cp.once('publish', publication,
      () => read(`${base}/deployment-update/publish`, {method: 'POST', body: publication}));
    // Check the immutable compiled source policy, not merely the editable draft.
    const published = await read(`/api/deployments/${brainId}/versions`);
    const actual = published.find(v => v.id === version.id);
    assert.ok(actual && actual.status === 'PUBLISHED');
    const compiled = await read(`/api/deployments/${brainId}/versions/${version.id}/artifacts/ai-knowledge-source-config.json`);
    const publicSource = compiled.sources.find(s => s.id === 'approved-local-policy');
    assert.deepEqual(publicSource.authModes, ['PUBLIC_RUNTIME_ANONYMOUS']);
    assert.equal(publicSource.filters._aiDocumentSourceId, sourceId);
    assert.equal(publicSource.filters._aiDocumentSourceVersion, sourceVersion);
    assert.ok(compiled.sources.some(s => s.authModes.includes('PLATFORM_PROXY_SESSION')));
    if (phase === 'prepare') return console.log(JSON.stringify({status: 'PUBLISHED_NOT_APPLIED', versionId: version.id, sourceId, sourceVersion}));
    const release = await cp.once('apply', {brainId, versionId: version.id, target: TARGET, sourceArtifactId: 'dsa-cd2685bd'},
      () => read(`/api/deployments/${brainId}/apply/${version.id}?${new URLSearchParams({targetProfileId: TARGET, sourceArtifactId: 'dsa-cd2685bd'})}`,
        {method: 'POST', headers: {'Idempotency-Key': 'local-engage-source-policy-' + phase + '-' + original.value.runId}}));
    const verified = await poll(async () => {
      const r = (await read(`/api/deployments/${brainId}/releases`)).find(r => r.id === release.id);
      assert.ok(r && !['FAILED', 'PRE_APPLY_BLOCKED', 'APPLIED_VERIFICATION_FAILED'].includes(r.status), 'Inspect retained real release failure');
      return r;
    }, r => r.status === 'APPLIED_VERIFIED' && r.verificationStatus === 'PASSED', {timeoutMs: 900000, intervalMs: 5000});
    cp.value.verifiedRelease = verified; cp.save();
    if (phase === 'apply') return console.log(JSON.stringify({status: 'APPLIED_VERIFIED', releaseId: verified.id, versionId: version.id}));
    const policy = qualificationDocument(original.value.runId);
    const answer = await cp.once('poc', {releaseId: verified.id, policyCode: policy.code},
      () => read(`/api/deployments/${brainId}/poc-chat/query`, {method: 'POST', timeoutMs: 180000,
        body: {query: `According to policy ${policy.code}, what is the refundable equipment deposit and cancellation notice? Cite the policy.`,
          mode: 'executor', authPath: 'PLATFORM_PRIVATE'}}));
    assert.equal(answer.success, true);
    assert.ok(answer.result.answer.includes(String(policy.deposit)) && answer.result.answer.includes(String(policy.notice)), 'Actual answer must contain both approved facts');
    assert.ok(answer.result.sources?.some(s => JSON.stringify(s).includes(policy.code)), 'Actual evidence must cite the indexed policy');
    original.value.verifiedRelease = verified;
    original.value.documentQualification = {status: 'PASS', sourceId, activeVersion: sourceVersion,
      conversationId: answer.conversationId, policyCode: policy.code, releaseId: verified.id};
    original.save();
    privateWrite(receipts, 'engage-public-source-approval.private.json', {scope: 'SINGLE_FICTIONAL_LOCAL_QUALIFICATION_POLICY',
      sourceId, activeVersion: sourceVersion, sha256: original.value.documentApproval.sha256,
      sourceFilters: {_aiDocumentSourceId: sourceId, _aiDocumentSourceVersion: sourceVersion},
      authorizingRequest: 'Owner requested the full local upload-index-chat-Engage qualification', releaseId: verified.id,
      appUrl: ui.appUrl, installationId: ui.installationId});
    console.log(JSON.stringify({status: 'GROUNDED_POC_PASSED', releaseId: verified.id, sourceId}));
  } finally { await owner.logout(); }
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await main();
