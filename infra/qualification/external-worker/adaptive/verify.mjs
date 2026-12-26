import assert from "node:assert/strict";
import {execFileSync} from "node:child_process";
import {mkdtempSync, readFileSync, rmSync} from "node:fs";
import {tmpdir} from "node:os";
import {join, resolve} from "node:path";
import {fileURLToPath} from "node:url";
import {digest} from "./fixtures.mjs";

const here = fileURLToPath(new URL(".", import.meta.url));
const runtime = resolve(here, "../../../../ai-infrastructure-module/ai-fabric-runtime");
const worker = join(runtime,"src/main/java/com/ai/fabric/runtime/worker");
const contract = JSON.parse(readFileSync(join(here,"contract.json"),"utf8"));
const bytes = execFileSync(process.execPath,[join(here,"fixtures.mjs")]);
assert.equal(digest(bytes),contract.corpusDigest,"Unreviewed CR-01 corpus");
const file = JSON.parse(bytes);
assert.equal(contract.activation,false);
assert.equal(contract.version,file.version);
assert.deepEqual(file.routes.map(r => r.scope.route),contract.routes);
for (const {scope,messages} of file.routes) {
  assert.equal(scope.profile,contract.profile);
  const kinds = messages.filter(m => m.path.endsWith("/outcome")).map(m => JSON.parse(m.body).payload.kind);
  assert.deepEqual(new Set(kinds),new Set(contract.outcomes));
}

// Use compiled test dependencies without Maven downloads or a shared build directory.
const report = join(runtime,"target/surefire-reports/TEST-com.ai.fabric.runtime.worker.WorkerJsonTest.xml");
const cp = process.env.CR01_CLASSPATH || execFileSync("xmllint",
  ["--nonet","--xpath",'string(//property[@name="java.class.path"]/@value)',report], {encoding:"utf8"}).trim();
assert.ok(cp,"Supply the Runtime test classpath in CR01_CLASSPATH");
const out = mkdtempSync(join(tmpdir(),"loomai-cr01-"));
try {
  execFileSync("javac",["-proc:none","-cp",cp,"-d",out,join(worker,"WorkerChannel.java"),
    join(worker,"WorkerJson.java"),join(here,"AdaptiveFixtureCheck.java")], {stdio:"inherit"});
  execFileSync("java",["-cp",out+":"+cp,"com.ai.fabric.runtime.worker.AdaptiveFixtureCheck",contract.corpusDigest],
    {input:bytes,stdio:["pipe","inherit","inherit"]});
} finally {
  rmSync(out,{recursive:true,force:true});
}
