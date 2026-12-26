#!/usr/bin/env node
// Offline operator tool. Never install the private key on the API, controller or worker.
import { createHash, createPrivateKey, createPublicKey, generateKeyPairSync, sign } from 'node:crypto'
import { lstatSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'
import assert from 'node:assert/strict'

const [, , env, purpose, file] = process.argv
assert(['staging','production'].includes(env))
assert(['init','public','observation','release','consumer'].includes(purpose))
process.umask(0o077)
const dir = join(homedir(), '.codex/private/loomai-fleet-review')
const keyFile = join(dir,env+'.pem')
function protectedPath(path, directory = false) {
  const stat=lstatSync(path)
  assert(stat.uid===process.getuid() && (stat.mode & 0o077)===0 && (directory ? stat.isDirectory():stat.isFile()))
}
if (purpose==='init') {
  mkdirSync(dir,{mode:0o700,recursive:true})
  protectedPath(dir,true)
  const {privateKey}=generateKeyPairSync('ed25519')
  writeFileSync(keyFile,privateKey.export({format:'pem',type:'pkcs8'}),{mode:0o600,flag:'wx'})
}
protectedPath(dir,true)
protectedPath(keyFile)
const key=createPrivateKey(readFileSync(keyFile))
assert.equal(key.asymmetricKeyType,'ed25519')
if (purpose==='public'||purpose==='init') {
  console.log(createPublicKey(key).export({format:'der',type:'spki'}).toString('base64'))
} else {
  protectedPath(file)
  const value=JSON.parse(readFileSync(file,'utf8'))
  assert.equal(value.environment,env)
  const now=Math.floor(Date.now()/1000)
  if (purpose==='consumer') {
    // FleetConsumerHandoff.Review binds the environment via its scope hash and signing key.
    delete value.environment
    const ids = ['itemId','customerId','tenantId','consumerId','sourceRelease','destinationRelease','operationKey']
    assert.deepEqual(Object.keys(value).sort(),
      [...ids, 'scopeHash', 'bindingRevision', 'revision', 'observedAt'].sort())
    for (const k of ids) assert(typeof value[k]==='string' && value[k].trim().length>0)
    assert(value.sourceRelease!==value.destinationRelease)
    for (const k of ['bindingRevision','revision']) assert(Number.isSafeInteger(value[k]) && value[k]>0)
    assert(/^[a-f0-9]{64}$/.test(value.scopeHash))
    assert(Number.isSafeInteger(value.observedAt) && value.observedAt<=now && value.observedAt>=now-300)
  } else if (purpose==='observation') {
    assert(value.observedAt<=now && value.observedAt>=now-300)
    assert(value.freeMiB>=value.requiredMiB && value.requiredMiB>0)
    assert(/^[a-f0-9]{64}$/.test(value.scopeHash))
    assert(/^sha256:[a-f0-9]{64}$/.test(value.checkDigest))
    assert(Array.isArray(value.checks) && value.checks.length>0 && new Set(value.checks).size===value.checks.length)
    if (value.phase === 'PREPARE') {
      // This operator observation supplements, never replaces, the server's own checks.
      const path = file + '.host.json'
      protectedPath(path)
      const report = JSON.parse(readFileSync(path, 'utf8'))
      for (const k of ['environment', 'deploymentId', 'targetId', 'releaseId']) {
        assert(typeof value[k] === 'string' && value[k] && report[k] === value[k], 'Different host review scope')
      }
      assert(/^[0-9a-f]{64}$/.test(report.apiContainer), 'Unknown serving API')
      assert(Number.isSafeInteger(report.observedAt) && report.observedAt <= now && report.observedAt >= now - 300,
        'Expired host review')
      value.checkDigest = 'sha256:' + createHash('sha256')
        .update(JSON.stringify([value.checkDigest, report])).digest('hex')
      value.observedAt = Math.min(value.observedAt, report.observedAt)
    }
  } else {
    assert(value.policy===1 && value.expiresAt>now && value.expiresAt<=now+86400)
    for (const image of ['api','console','runtime','connector']) {
      for (const field of ['index','platform','imageId']) assert(/^sha256:[a-f0-9]{64}$/.test(value[image][field]))
    }
  }
  const payload=JSON.stringify(value)
  assert(payload.length<=32768)
  const signature=sign(null,Buffer.from('loomai.fleet.v1:'+purpose+'\n'+payload),key).toString('base64')
  writeFileSync(file+'.signed.json',JSON.stringify({payload,signature}),{mode:0o600,flag:'wx'})
}
