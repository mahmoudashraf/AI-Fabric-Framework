// Local startup experiment, not a capacity or AI benchmark. See BRAIN-RESOURCE-OPTIMIZATION.md.
import {execFileSync, spawn} from 'node:child_process';
import {mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {setTimeout as delay} from 'node:timers/promises';
import {fileURLToPath} from 'node:url';

const repo = fileURLToPath(new URL('../../../', import.meta.url));
// CoolifyDeploymentProviderTest verifies every flag against the actual environment builder.
const profiles = JSON.parse(readFileSync(join(repo, 'Platfrom/backend/src/test/resources/brain-jvm-profiles.json')));
const names = process.argv.slice(2);
const audit = names[0] === '--audit-load';
if (audit) names.shift();
// Local synthetic OpenAI/Lucene fixture only. Never exclude dependencies from distributed images here.
const omitReflection = names[0] === '--omit-kotlin-reflect';
if (omitReflection) names.shift();
if (!names.length || names.some(name => !Object.hasOwn(profiles, name))) {
    throw Error('Pass one or more profiles: ' + Object.keys(profiles).join(', '));
}
const applications = {
    connector: ['ai-infrastructure-generic-rest-connector', 'com.ai.infrastructure.connector.rest.AIFabricGenericRestConnectorApplication'],
    runtime: ['ai-fabric-runtime', 'com.ai.fabric.runtime.AIFabricRuntimeApplication'],
};
const children = new Set();
const abort = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => abort.abort());

async function check(url) {
    const response = await fetch(url, {signal: AbortSignal.timeout(5000), redirect: 'error'});
    if (!response.ok || (await response.json()).status !== 'UP') throw Error('Readiness check failed');
}

async function launch(cwd, name, role) {
    const [module, main] = applications[role];
    const target = join(repo, 'ai-infrastructure-module', module, 'target');
    const jars = readFileSync(join(target, 'memory-lab-cp'), 'utf8').trim().split(':');
    if (omitReflection && role === 'runtime') {
        const matches = jars.filter(jar => /\/kotlin-reflect-[^/]+\.jar$/.test(jar));
        if (matches.length !== 1) throw Error('Expected one kotlin-reflect dependency');
        jars.splice(jars.indexOf(matches[0]), 1);
    }
    const cp = [join(target, 'classes'), ...jars].join(':');
    // Do not inherit credentials, server config or JVM options from the operator.
    const env = {PATH: process.env.PATH, HOME: cwd, PORT: '0', SERVER_ADDRESS: '127.0.0.1'};
    if (role === 'runtime') Object.assign(env, {
        SPRING_CONFIG_IMPORT: 'file:' + join(target, 'test-classes/test-runtime-entity-config.yml'),
        SPRING_DATASOURCE_URL: 'jdbc:h2:mem:lab;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE',
        SPRING_JPA_HIBERNATE_DDL_AUTO: 'create-drop',
        OPENAI_API_KEY: 'test', OPENAI_ENABLED: 'true', OPENAI_BASE_URL: 'http://127.0.0.1:1',
        ACTIONS_CONNECTOR_BASE_URL: 'http://127.0.0.1:1', ACTIONS_CONNECTOR_API_KEY: 'test',
        AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE: 'VERIFIED_CONTEXT_REQUIRED',
        AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY: 'runtime-trusted-backend-secret',
        AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY: 'runtime-private-signing-secret',
        AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS: 'platform-poc:SESSION,platform-poc:API_KEY,platform-poc:SYSTEM',
        AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES: 'dep-runtime',
    });
    const start = performance.now();
    const logging = audit ? ['-Xlog:class+load=info:stdout:none'] : [];
    const proc = spawn('java', [...profiles[name][role].split(' '), ...logging, '-cp', cp, main], {env, cwd});
    children.add(proc);
    proc.once('close', () => children.delete(proc));
    let logs = '';
    const modules = new Map();
    let pending = '';
    for (const pipe of [proc.stdout, proc.stderr]) {
        pipe.on('data', chunk => {
            if (audit && pipe === proc.stdout) {
                const rows = (pending + chunk).split('\n');
                pending = rows.pop();
                for (const line of rows) {
                    const match = line.match(/^(\S+) source: file:.*\/([^/]+)\.jar$/);
                    if (match) {
                        const jar = match[2];
                        modules.set(jar, (modules.get(jar) ?? 0) + 1);
                    } else if (!line.includes(' source: ')) logs = (logs + line + '\n').slice(-32768);
                }
            } else logs = (logs + chunk).slice(-32768);
        });
    }
    while (!/Started AIFabric.*Application in/.test(logs)) {
        abort.signal.throwIfAborted();
        if (!children.has(proc) || performance.now() - start > 120000) throw Error(role + ' startup failed');
        await delay(250);
    }
    const port = logs.match(/Tomcat started on port (\d+)/)?.[1];
    if (!port) throw Error(role + ' port unknown');
    const url = 'http://127.0.0.1:' + port + '/actuator/health/readiness';
    await check(url);
    return {role, proc, url, modules, readyMs: Math.round(performance.now() - start)};
}

function snapshot({role, proc, readyMs, modules}) {
    if (!children.has(proc)) throw Error(role + ' exited during measurement');
    const ps = execFileSync('ps', ['-p', String(proc.pid), '-o', 'rss=', '-o', 'time='], {encoding: 'utf8'});
    const [rss, clock] = ps.trim().split(/\s+/);
    const cpuSeconds = clock.split(':').reduce((n, part) => n * 60 + Number(part), 0);
    const result = {role, readyMs, rssMiB: Number(rss) / 1024, cpuSeconds};
    if (audit) {
        if (!modules.size) throw Error('No class origins recorded');
        result.loadedClassesByJar = Object.fromEntries([...modules].sort());
        const threads = execFileSync('jcmd', [String(proc.pid), 'Thread.print'], {encoding: 'utf8'});
        result.quartzThreads = threads.split('\n').filter(line => /^"[^"]*quartz/i.test(line)).length;
        // The live histogram can trigger GC. Use on the disposable pair only, never for timing.
        const live = execFileSync('jcmd', [String(proc.pid), 'GC.class_histogram'],
            {encoding: 'utf8', maxBuffer: 16 * 1024 * 1024});
        result.liveObjects = Object.fromEntries([
            'org.springframework.data.jpa.repository.support.SimpleJpaRepository',
            'com.fasterxml.jackson.databind.ObjectMapper', 'com.fasterxml.jackson.dataformat.yaml.YAMLFactory',
            'com.ai.fabric.runtime.documents.DocumentEvaluationModels', 'com.ai.fabric.runtime.evaluation.RagasWorker',
        ].map(type => [type, 0]));
        for (const line of live.split('\n')) {
            const [, count, , type] = line.trim().split(/\s+/, 4);
            if (Object.hasOwn(result.liveObjects, type)) result.liveObjects[type] = Number(count);
        }
    }
    return result;
}

async function run(name) {
    const cwd = mkdtempSync(join(tmpdir(), 'brain-jvm-lab-'));
    try {
        const pair = [];
        for (const role of Object.keys(applications)) pair.push(await launch(cwd, name, role));
        await delay(4000);
        const readings = pair.map(snapshot);
        for (const [i, app] of pair.entries()) {
            const timings = [];
            await Promise.all(Array.from({length: 8}, async () => {
                for (let n = 0; n < 25; n++) {
                    abort.signal.throwIfAborted();
                    const start = performance.now();
                    await check(app.url);
                    timings.push(performance.now() - start);
                }
            }));
            readings[i].readinessP95Ms = timings.sort((a, b) => a - b)[189];
        }
        console.log(JSON.stringify({name, ...(omitReflection && {omitted: 'kotlin-reflect'}), readings}));
    } finally {
        for (const child of children) child.kill('SIGTERM');
        for (let i = 0; children.size && i < 40; i++) await delay(250);
        for (const child of children) child.kill('SIGKILL');
        rmSync(cwd, {recursive: true, force: true});
    }
}

for (const name of names) await run(name);
