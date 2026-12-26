import assert from 'node:assert/strict';
import path from 'node:path';
import {ownedLab} from '../../infra/self-hosted/lab/owned.mjs';
import {privateWrite} from './journey-api.mjs';

const [state, imageId] = process.argv.slice(2);
assert.match(imageId ?? '', /^sha256:[a-f0-9]{64}$/);
const lab = ownedLab(state), inner = '/var/lib/loomai-install/state';
const image = JSON.parse(lab.exec('docker', 'image', 'inspect', imageId))[0];
assert.equal(image.Id, imageId);
const tag = 'localhost:15000/installer:qualified-local';
lab.exec('docker', 'image', 'tag', imageId, tag);
lab.exec('docker', 'image', 'push', tag);
const record = JSON.parse(lab.exec('docker', 'image', 'inspect', tag))[0];
const reference = record.RepoDigests.find(value => value.startsWith('localhost:15000/installer@sha256:'));
assert.ok(reference, 'Use the actual native registry manifest, not the Docker image config ID');
const output = lab.exec('docker', 'run', '--rm', '--label', 'loomai.lab-owner=' + lab.owner.installationId,
  '--network', 'host', '--memory', '192m', '--cpus', '0.5', '--env', 'LOOMAI_ISOLATED_LAB=true',
  '--mount', 'type=bind,src=/var/run/docker.sock,dst=/var/run/docker.sock',
  '--mount', 'type=bind,src=/var/lib/loomai-install,dst=/var/lib/loomai-install',
  reference, 'verify', '--state', inner);
const report = JSON.parse(output);
assert.ok(report.platformBootstrapObserved && report.platformRegistrationObserved && report.checks.includes('native-core-proxy-http'));
privateWrite(path.join(state, 'installer-container-proof'), 'result.private.json', {status: 'PASS',
  observedAt: new Date().toISOString(), imageId, registryManifestReference: reference, report,
  dockerOnlyManagementContainer: true, hostNodeRequired: false, ordinaryAppsReceiveDockerSocket: false});
console.log(JSON.stringify({status: 'PASS', dockerOnlyInstallerVerified: true, imageId, registryManifestReference: reference}));
