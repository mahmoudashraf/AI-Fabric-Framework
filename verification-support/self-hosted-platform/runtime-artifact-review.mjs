export const CA_OVERLAY_FILES = Object.freeze([
  '/app/runtime.jar', '/app/connector.jar', '/app/vectorization-runner.jar', '/app/entrypoint.sh',
  '/app/runtime-entrypoint.sh', '/app/connector-entrypoint.sh', '/app/vectorization-runner-entrypoint.sh'
]);

export class RuntimeArtifactReviewError extends Error {
  constructor(code, detail) { super(detail); this.name = 'RuntimeArtifactReviewError'; this.code = code; }
}

const requireThat = (condition, code, detail) => { if (!condition) throw new RuntimeArtifactReviewError(code, detail); };
const sha256 = value => typeof value === 'string' && /^[a-f0-9]{64}$/.test(value);
const text = value => typeof value === 'string' && value.trim().length > 0;
const reference = artifact => `${artifact.imageRepository}@${artifact.imageDigest}`;

function canonical(value) {
  if (Array.isArray(value)) return value.map(canonical).sort((a, b) => JSON.stringify(a).localeCompare(JSON.stringify(b)));
  if (value && typeof value === 'object') return Object.fromEntries(Object.keys(value).sort().map(key => [key, canonical(value[key])]));
  return value;
}

export function reviewCaOverlayArtifact(record, previous, tls, outer) {
  const overlay = record?.caOverlay;
  const manifestReference = record?.registryManifestReference ?? record?.manifestReference;
  requireThat(!record?.registryManifestReference || !record.manifestReference || record.registryManifestReference === record.manifestReference,
    'CA_OVERLAY_NATIVE_ARTIFACT_REQUIRED', 'Actual manifest-reference fields must agree.');
  const match = manifestReference?.match(/^(.+\/runtime)@(sha256:[a-f0-9]{64})$/);
  requireThat(previous?.artifactRole === 'RUNTIME' && previous.serviceName === 'ai-fabric-runtime'
    && text(previous.id) && /^sha256:[a-f0-9]{64}$/.test(previous.imageDigest ?? '')
    && previous.promotedAt && match && match[1] === previous.imageRepository && match[2] !== previous.imageDigest
    && record.digestKind === 'registry-repository-manifest' && record.sourceImageId !== match[2],
  'CA_OVERLAY_NATIVE_ARTIFACT_REQUIRED', 'A trust-only upgrade requires the exact promoted original artifact and a different actual native repository manifest digest.');
  if (record.kind === 'isolated-lab-private-ca-overlay') {
    requireThat(record.sourceBaseManifestReference === reference(previous)
      && record.sourceState === 'LOCAL_UNCOMMITTED_BASE_WITH_INSTALLATION_CA_ONLY'
      && record.sourceBaseBuildRunId === previous.buildRunId && record.gitCommitSha === previous.gitCommitSha
      && /^[a-f0-9]{40}$/.test(record.gitCommitSha ?? '') && text(record.buildRunId) && record.buildRunId !== previous.buildRunId
      && record.privateSigningKeysIncluded === false && record.oldSourceArtifactChanged === false,
    'CA_OVERLAY_PROVENANCE_REQUIRED', 'The native overlay receipt must retain the original base build and truthfully identify the new CA-only variant without private signing keys.');
    requireThat(record.capabilityManifest?.aiFabricVersion === previous.capabilityManifest?.aiFabricVersion
      && JSON.stringify(canonical(record.capabilityManifest)) === JSON.stringify(canonical(previous.capabilityManifest)),
    'CA_OVERLAY_CAPABILITIES_CHANGED', 'The actual overlay must preserve the full extracted capability manifest and framework version.');
    const hashes = record.unchangedFileSha256;
    requireThat(hashes && Object.keys(hashes).length === CA_OVERLAY_FILES.length && CA_OVERLAY_FILES.every(file => sha256(hashes[file])),
      'CA_OVERLAY_EXECUTABLES_CHANGED', 'The actual base-versus-overlay comparison receipt must cover every packaged JAR and entrypoint.');
    requireThat(tls?.schemaVersion === 1 && tls.configured === true && text(tls.installationId)
      && text(outer?.installationId) && tls.outerInstallationId === outer.installationId
      && text(tls.caFingerprint256) && record.caFingerprint256 === tls.caFingerprint256
      && sha256(record.caCertificateSha256) && sha256(record.dockerfileSha256),
    'CA_OVERLAY_TLS_PROOF_REQUIRED', 'The measured overlay CA must match this outer-installation-bound TLS receipt.');
    return {schemaVersion: 'loomai-local-runtime-source-upgrade-review-v1', fromSourceArtifactId: previous.id,
      fromImageDigest: previous.imageDigest, fromRegistryManifestReference: reference(previous), toImageDigest: match[2],
      toRegistryManifestReference: manifestReference, frameworkVersion: record.capabilityManifest.aiFabricVersion,
      inheritedGitCommitSha: record.gitCommitSha, buildRunId: record.buildRunId, sourceState: record.sourceState,
      provenanceFormat: record.kind, unchangedFileSha256: hashes, caFingerprint256: record.caFingerprint256,
      caCertificateSha256: record.caCertificateSha256, dockerfileSha256: record.dockerfileSha256,
      trustProbeResult: 'NOT_EMBEDDED_IN_NATIVE_COMPARISON_RECEIPT'};
  }
  requireThat(overlay?.schemaVersion === 'loomai-local-runtime-ca-overlay-v1' && overlay.kind === 'TRUST_STORE_ONLY'
    && overlay.baseSourceArtifactId === previous.id && overlay.baseRegistryManifestReference === reference(previous)
    && overlay.derivedRegistryManifestReference === record.registryManifestReference
    && record.sourceState === 'LOCAL_UNCOMMITTED_CA_OVERLAY' && overlay.cleanCommittedSource === false
    && record.gitCommitSha === previous.gitCommitSha && /^[a-f0-9]{40}$/.test(record.gitCommitSha ?? '')
    && text(record.buildRunId) && record.buildRunId !== previous.buildRunId,
  'CA_OVERLAY_PROVENANCE_REQUIRED', 'Retain the original source identity and label the new local CA-only build truthfully; do not rewrite or impersonate the original build.');
  // Capability arrays are set-like; API normalization may reorder the image-extracted manifest.
  requireThat(record.capabilityManifest?.aiFabricVersion === previous.capabilityManifest?.aiFabricVersion
    && JSON.stringify(canonical(record.capabilityManifest)) === JSON.stringify(canonical(previous.capabilityManifest)),
  'CA_OVERLAY_CAPABILITIES_CHANGED', 'A CA-only overlay must preserve the complete extracted capability manifest and framework version.');
  requireThat(Array.isArray(overlay.files) && overlay.files.length === CA_OVERLAY_FILES.length
    && new Set(overlay.files.map(file => file.path)).size === CA_OVERLAY_FILES.length
    && CA_OVERLAY_FILES.every(path => overlay.files.some(file => file.path === path
      && sha256(file.baseSha256) && file.baseSha256 === file.derivedSha256)),
  'CA_OVERLAY_EXECUTABLES_CHANGED', 'Actual hashes extracted from both images must prove every packaged JAR and entrypoint is unchanged.');
  requireThat(tls?.schemaVersion === 1 && tls.configured === true && text(tls.caFingerprint256)
    && text(tls.installationId) && text(outer?.installationId) && tls.outerInstallationId === outer.installationId
    && overlay.installationId === tls.installationId && overlay.outerInstallationId === tls.outerInstallationId
    && overlay.caFingerprint256 === tls.caFingerprint256 && text(tls.suffix)
    && overlay.probes?.origin === `https://api.${tls.suffix}`
    && ['curl', 'java'].every(name => overlay.probes[name]?.passed === true
      && overlay.probes[name].certificateVerification === true && sha256(overlay.probes[name].evidenceSha256)),
  'CA_OVERLAY_TLS_PROOF_REQUIRED', 'Bind the overlay to the actual installation CA and retain successful curl and Java certificate-verification evidence; no insecure or trust-all fallback is accepted.');
  return {schemaVersion: 'loomai-local-runtime-source-upgrade-review-v1', fromSourceArtifactId: previous.id,
    fromImageDigest: previous.imageDigest, fromRegistryManifestReference: reference(previous),
    toImageDigest: match[2], toRegistryManifestReference: record.registryManifestReference,
    frameworkVersion: record.capabilityManifest.aiFabricVersion, inheritedGitCommitSha: record.gitCommitSha,
    buildRunId: record.buildRunId, sourceState: record.sourceState, caOverlay: overlay};
}

export function sourceArtifactLineage(checkpoints, scope, targetProfileId) {
  const artifacts = new Map([[scope.sourceArtifactId, scope.imageDigest]]);
  const reviews = Object.values(checkpoints.sourceUpgradeReviews ?? {}).filter(review => review.state === 'CONFIRMED'
    && review.brainId === scope.brainId && review.versionId === scope.versionId && review.targetProfileId === targetProfileId);
  for (let pass = 0; pass < reviews.length; pass++) {
    for (const review of reviews) {
      if (!artifacts.has(review.toSourceArtifactId)) continue;
      requireThat(artifacts.get(review.toSourceArtifactId) === review.toImageDigest
        && /^sha256:[a-f0-9]{64}$/.test(review.fromImageDigest ?? '') && text(review.fromSourceArtifactId)
        && review.fromSourceArtifactId !== review.toSourceArtifactId
        && (!artifacts.has(review.fromSourceArtifactId) || artifacts.get(review.fromSourceArtifactId) === review.fromImageDigest),
      'SOURCE_UPGRADE_LINEAGE_CHANGED', 'A retained source transition conflicts with the exact reviewed artifact identities.');
      artifacts.set(review.fromSourceArtifactId, review.fromImageDigest);
    }
  }
  return artifacts;
}
