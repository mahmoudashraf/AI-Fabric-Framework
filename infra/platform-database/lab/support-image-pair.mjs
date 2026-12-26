// Read only the pinned public runtime layers. Do not use a Docker context or host credentials.
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {execFileSync} from 'node:child_process';
import {createWriteStream, mkdirSync, rmSync} from 'node:fs';
import {pipeline} from 'node:stream/promises';
import {join} from 'node:path';

const repository = 'mahmoudashraf/ai-fabric-runtime';
const images = {
  recovery: 'sha256:e29863a46e2187bee4cb95bfb4e1e617a0faf8ba2b3351018f814bf6d258fb00',
  standard: 'sha256:984329ebd9d37697d3e31427444aa7b948ffd52c36c9a7de603f8c1cd1a1e92f'
};
const accept = 'application/vnd.oci.image.index.v1+json, application/vnd.oci.image.manifest.v1+json';
const sha = bytes => 'sha256:' + createHash('sha256').update(bytes).digest('hex');

async function get(path, token) {
  const result = await fetch('https://ghcr.io/' + path, {
    headers: token ? {Authorization: 'Bearer ' + token, Accept: accept} : {},
    signal: AbortSignal.timeout(240000)
  });
  assert.equal(result.status, 200, 'GHCR status ' + result.status);
  return result;
}

export async function prepare(destination, name) {
  const dir = join(destination, name);
  mkdirSync(dir, {mode: 0o700});
  const {token} = await (await get('token?service=ghcr.io&scope=repository:' + repository + ':pull')).json();
  assert(token);
  const read = (type, digest) => get('v2/' + repository + '/' + type + '/' + digest, token);
  async function manifest(digest) {
    const bytes = Buffer.from(await (await read('manifests', digest)).arrayBuffer());
    assert.equal(sha(bytes), digest);
    return JSON.parse(bytes);
  }
  let image = await manifest(images[name]);
  if (image.manifests) {
    const native = image.manifests.filter(m => m.platform.os === 'linux' && m.platform.architecture === 'amd64');
    assert.equal(native.length, 1);
    image = await manifest(native[0].digest);
  }
  const layers = image.layers.filter(layer => layer.size > 300 * 1024 * 1024);
  assert.equal(layers.length, 1, 'Expected one runtime layer');
  const [layer] = layers;
  const result = await read('blobs', layer.digest);
  const hash = createHash('sha256');
  let size = 0;
  await pipeline(result.body, async function* (source) {
    for await (const block of source) {
      size += block.length;
      assert(size <= layer.size);
      hash.update(block);
      yield block;
    }
  }, createWriteStream(join(dir, 'layer.tgz'), {flags:'wx', mode:0o600}));
  assert.equal(size, layer.size);
  assert.equal('sha256:' + hash.digest('hex'), layer.digest);
  execFileSync('tar', ['-xzf', 'layer.tgz', 'app/runtime.jar'], {cwd:dir});
  rmSync(join(dir, 'layer.tgz'));
  // Only load the database and document dependencies, not the full application or its AI clients.
  const includes = ['flyway-', 'postgresql-', 'jackson-', 'spring-', 'slf4j-api-', 'commons-logging-',
    'jakarta.', 'snakeyaml-', 'gson-', 'jspecify-', 'commons-lang3-', 'jcl-over-slf4j-',
    'ai-fabric-document-readers-', 'ai-fabric-document-api-', 'ai-fabric-core-'];
  const entries = execFileSync('unzip', ['-Z1', 'app/runtime.jar'], {cwd:dir,encoding:'utf8',maxBuffer:8*1024**2})
    .split('\n').filter(path => includes.some(prefix => path.startsWith('BOOT-INF/lib/' + prefix)));
  execFileSync('unzip', ['-qq', 'app/runtime.jar', 'BOOT-INF/classes/*', ...entries], {cwd:dir});
  rmSync(join(dir, 'app/runtime.jar'));
  console.log(name + ': verified ' + images[name] + ' and runtime layer ' + layer.digest);
}
