import assert from 'node:assert/strict';
import test from 'node:test';
import {CA_OVERLAY_FILES, reviewCaOverlayArtifact, sourceArtifactLineage} from './runtime-artifact-review.mjs';

function nativeOverlayFixture() {
  const previous = {id: 'dsa-old-unit', artifactRole: 'RUNTIME', serviceName: 'ai-fabric-runtime',
    imageRepository: 'localhost:15000/runtime', imageDigest: `sha256:${'a'.repeat(64)}`, promotedAt: '2026-12-01T00:00:00Z',
    gitCommitSha: 'c'.repeat(40), buildRunId: 'local-base-dirty',
    capabilityManifest: {schemaVersion: 'loomai-runtime-capabilities-v1', aiFabricVersion: '0.8.74', capabilities: ['one', 'two']}};
  const manifestReference = `${previous.imageRepository}@sha256:${'b'.repeat(64)}`;
  const record = {kind: 'isolated-lab-private-ca-overlay', registryManifestReference: manifestReference, manifestReference,
    digestKind: 'registry-repository-manifest', sourceImageId: `sha256:${'d'.repeat(64)}`,
    sourceBaseManifestReference: `${previous.imageRepository}@${previous.imageDigest}`,
    sourceState: 'LOCAL_UNCOMMITTED_BASE_WITH_INSTALLATION_CA_ONLY', sourceBaseBuildRunId: previous.buildRunId,
    gitCommitSha: previous.gitCommitSha, buildRunId: 'local-actual-ca-overlay', privateSigningKeysIncluded: false,
    oldSourceArtifactChanged: false, capabilityManifest: structuredClone(previous.capabilityManifest),
    unchangedFileSha256: Object.fromEntries(CA_OVERLAY_FILES.map(file => [file, 'e'.repeat(64)])),
    caFingerprint256: 'unit-ca-fingerprint', caCertificateSha256: 'f'.repeat(64), dockerfileSha256: '0'.repeat(64)};
  const tls = {schemaVersion: 1, configured: true, installationId: 'inner-unit', outerInstallationId: 'outer-unit', caFingerprint256: record.caFingerprint256};
  return {previous, record, tls, outer: {installationId: 'outer-unit'}};
}

test('actual native CA comparison format preserves original source and does not invent TLS probe receipts', () => {
  const fixture = nativeOverlayFixture(), before = structuredClone(fixture);
  const result = reviewCaOverlayArtifact(fixture.record, fixture.previous, fixture.tls, fixture.outer);
  assert.equal(result.fromSourceArtifactId, fixture.previous.id);
  assert.notEqual(result.toImageDigest, fixture.previous.imageDigest);
  assert.equal(result.frameworkVersion, fixture.previous.capabilityManifest.aiFabricVersion);
  assert.equal(result.trustProbeResult, 'NOT_EMBEDDED_IN_NATIVE_COMPARISON_RECEIPT');
  assert.deepEqual(fixture, before);
});

test('CA-only source review rejects changed source code claims or unproven executable comparisons', () => {
  for (const mutate of [f => { f.record.gitCommitSha = 'a'.repeat(40); }, f => { f.record.sourceBaseBuildRunId = 'other-build'; },
    f => { f.record.buildRunId = f.previous.buildRunId; }, f => { f.record.privateSigningKeysIncluded = true; },
    f => { f.record.oldSourceArtifactChanged = true; }, f => { delete f.record.unchangedFileSha256['/app/entrypoint.sh']; },
    f => { f.record.unchangedFileSha256['/app/runtime.jar'] = 'not-an-actual-sha256'; }]) {
    const fixture = nativeOverlayFixture(); mutate(fixture);
    assert.throws(() => reviewCaOverlayArtifact(fixture.record, fixture.previous, fixture.tls, fixture.outer), error =>
      ['CA_OVERLAY_PROVENANCE_REQUIRED', 'CA_OVERLAY_EXECUTABLES_CHANGED'].includes(error.code));
  }
});

test('CA-only source review preserves the complete capability manifest while allowing API set ordering', () => {
  const fixture = nativeOverlayFixture(); fixture.record.capabilityManifest.capabilities.reverse();
  assert.doesNotThrow(() => reviewCaOverlayArtifact(fixture.record, fixture.previous, fixture.tls, fixture.outer));
  fixture.record.capabilityManifest.capabilities.push('new-code-capability');
  assert.throws(() => reviewCaOverlayArtifact(fixture.record, fixture.previous, fixture.tls, fixture.outer), {code: 'CA_OVERLAY_CAPABILITIES_CHANGED'});
});

test('CA-only source review rejects other base manifests CA identities or outer installations', () => {
  for (const mutate of [f => { f.record.sourceBaseManifestReference = 'localhost:15000/runtime@sha256:' + 'f'.repeat(64); },
    f => { f.record.caFingerprint256 = 'other-ca'; }, f => { f.tls.outerInstallationId = 'other-outer'; },
    f => { f.record.manifestReference = 'localhost:15000/runtime@sha256:' + 'f'.repeat(64); }]) {
    const fixture = nativeOverlayFixture(); mutate(fixture);
    assert.throws(() => reviewCaOverlayArtifact(fixture.record, fixture.previous, fixture.tls, fixture.outer));
  }
});

test('retained source lineage includes only confirmed ancestor reviews for the same Brain version and target', () => {
  const scope = {brainId: 'dep-unit', versionId: 'ver-unit', sourceArtifactId: 'dsa-new', imageDigest: `sha256:${'b'.repeat(64)}`};
  const review = {state: 'CONFIRMED', brainId: scope.brainId, versionId: scope.versionId, targetProfileId: 'target-unit',
    fromSourceArtifactId: 'dsa-old', fromImageDigest: `sha256:${'a'.repeat(64)}`, toSourceArtifactId: scope.sourceArtifactId, toImageDigest: scope.imageDigest};
  const checkpoints = {sourceUpgradeReviews: {actual: review, unrelated: {...review, brainId: 'dep-other', fromSourceArtifactId: 'dsa-foreign'}}};
  const result = sourceArtifactLineage(checkpoints, scope, 'target-unit');
  assert.deepEqual([...result.keys()], ['dsa-new', 'dsa-old']);
  assert.equal(sourceArtifactLineage({sourceUpgradeReviews: {pending: {...review, state: 'PENDING'}}}, scope, 'target-unit').size, 1);
  assert.equal(sourceArtifactLineage(checkpoints, {...scope, sourceArtifactId: 'dsa-old', imageDigest: review.fromImageDigest}, 'target-unit').size, 1);
});

test('retained source lineage rejects conflicting immutable digests', () => {
  const scope = {brainId: 'dep-unit', versionId: 'ver-unit', sourceArtifactId: 'dsa-new', imageDigest: `sha256:${'b'.repeat(64)}`};
  const review = {state: 'CONFIRMED', brainId: scope.brainId, versionId: scope.versionId, targetProfileId: 'target-unit',
    fromSourceArtifactId: 'dsa-old', fromImageDigest: `sha256:${'a'.repeat(64)}`, toSourceArtifactId: scope.sourceArtifactId, toImageDigest: `sha256:${'c'.repeat(64)}`};
  assert.throws(() => sourceArtifactLineage({sourceUpgradeReviews: {changed: review}}, scope, 'target-unit'), {code: 'SOURCE_UPGRADE_LINEAGE_CHANGED'});
});
