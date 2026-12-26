import {existsSync,lstatSync,readFileSync} from 'node:fs';
import path from 'node:path';
import {fail} from '../lib.mjs';

export function tlsNames(suffix) {
  fail(typeof suffix==='string' && suffix.length<=190 && suffix.includes('.')
    && suffix.split('.').every(label=>/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label)), 'A verified native DNS suffix is required');
  return {suffix,appsDomain:'apps.'+suffix,sans:['*.'+suffix,'*.apps.'+suffix]};
}

export function assertTlsBinding(record,identity,registration) {
  fail(identity.config.mode==='server' && identity.config.isolatedLab===true,'Private TLS is restricted to the whole-server lab');
  fail(record.schemaVersion===1 && record.installationId===identity.installationId
    && record.serverUuid===registration.serverUuid && record.destinationUuid===registration.destinationUuid
    && record.suffix===registration.publicDomainSuffix,'TLS files belong to another installation, server or destination');
  tlsNames(record.suffix);
  return record;
}

export function readLabTls(state,identity,registration) {
  const file=path.join(state,'lab-tls.private.json');
  if(!existsSync(file))return null;
  const entry=lstatSync(file);
  fail(entry.isFile()&&!entry.isSymbolicLink()&&(entry.mode&0o077)===0,'Lab TLS metadata must be private');
  const record=assertTlsBinding(JSON.parse(readFileSync(file,'utf8')),identity,registration);
  fail(record.configured===true,'Lab TLS preparation is incomplete');
  return record;
}

export function connectTarget(authority,{suffix,ports}) {
  const {appsDomain}=tlsNames(suffix);
  fail(typeof authority==='string' && authority.length<=255,'Invalid CONNECT authority');
  const match=/^([a-z0-9.-]+):([1-9][0-9]{0,4})$/.exec(authority);
  fail(match,'CONNECT requires a canonical hostname and explicit port');
  const [,host,rawPort]=match,port=Number(rawPort);
  const oneLabelUnder=zone=>host.endsWith('.'+zone)
    && /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(host.slice(0,-zone.length-1));
  if(host==='127.0.0.1') {
    fail(['api','console','engage'].some(key=>ports[key]===port),'Loopback CONNECT port is not an owned core service');
  } else fail([80,443].includes(port) && (oneLabelUnder(suffix)||oneLabelUnder(appsDomain)), 'CONNECT destination is outside the owned native zones');
  // Never resolve the client hostname or use it as the TCP destination.
  return {host:'127.0.0.1',port};
}
