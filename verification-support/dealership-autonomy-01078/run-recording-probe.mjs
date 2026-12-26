import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {execFileSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';

const repository = path.join(os.homedir(), '.m2/repository');
const sdk = process.env.LOOMAI_RECORDER_PROBE_SDK ?? '0.8.72';
assert.match(sdk, /^0\.8\.\d+$/);
const jar = (group, name, version) => {
  const file = path.join(repository, group.replaceAll('.', '/'), name, version, `${name}-${version}.jar`);
  assert.ok(fs.existsSync(file), `Missing cached dependency: ${name}:${version}; no dependency is downloaded automatically.`);
  return file;
};
const classpath = [
  ...['core', 'chat-session', 'execution'].map(name => jar('io.github.loom-ai-labs', `ai-fabric-${name}`, sdk)),
  ...['core', 'beans', 'context'].map(name => jar('org.springframework', `spring-${name}`, '6.1.15')),
  jar('org.slf4j', 'slf4j-api', '2.0.17'),
  jar('com.fasterxml.jackson.core', 'jackson-annotations', '2.18.3'),
].join(path.delimiter);
const source = fileURLToPath(new URL('./ConversationRecordingReadinessProbe.java', import.meta.url));
const raw = execFileSync('java', ['--class-path', classpath, source], {encoding: 'utf8', timeout: 30000});
const result = JSON.parse(raw.trim());
console.log(JSON.stringify({sdk, ...result}, null, 2));
