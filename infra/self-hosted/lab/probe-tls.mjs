import {randomBytes} from 'node:crypto';
import {lstatSync,readFileSync} from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {fail,json,privateWrite} from '../lib.mjs';
import {ownedLab} from './owned.mjs';
import {assertTlsBinding,tlsNames} from './tls-policy.mjs';

const inner='/var/lib/loomai-install/state',marker='\n__LOOMAI_TLS_PROBE__';
function origin(value) {
  const url=new URL(value);
  fail(url.protocol==='https:'&&!url.username&&!url.password&&!url.port&&url.pathname==='/'&&!url.search&&!url.hash,'TLS probes require exact HTTPS origins on port 443');
  return url.origin;
}
const oneLabel=(host,zone)=>host.endsWith('.'+zone)&&/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(host.slice(0,-zone.length-1));

export function probePlan(suffix,input={}) {
  const {appsDomain}=tlsNames(suffix),api='https://api.'+suffix;
  fail(Object.keys(input).every(key=>['runtimeUrl','appOrigin','installationId'].includes(key)),'Unknown TLS probe input');
  const plan=[{name:'api',url:api+'/api/platform/installation'},
    {name:'console',url:'https://console.'+suffix+'/health'},
    {name:'engage',url:'https://'+appsDomain+'/health'}];
  if(input.runtimeUrl) {
    const runtime=origin(input.runtimeUrl),host=new URL(runtime).hostname;
    fail(oneLabel(host,suffix)&&!['api','console','apps','engage'].includes(host.slice(0,-suffix.length-1)),'Runtime URL must be an actual runtime hostname under the owned native suffix');
    plan.push({name:'runtime',url:runtime+'/actuator/health/readiness'});
  }
  fail(Boolean(input.appOrigin)===Boolean(input.installationId),'App origin and actual public installation ID must be supplied together');
  if(input.appOrigin) {
    const app=origin(input.appOrigin);
    fail(oneLabel(new URL(app).hostname,appsDomain),'App origin must be exactly one app label under the owned apps namespace');
    fail(/^awi_pub_[a-f0-9]{32}$/.test(input.installationId),'Use the actual public installation ID from the app workflow');
    plan.push({name:'app-shell',url:app+'/health'},
      {name:'app-runtime-config',url:app+'/runtime-config.js',expectedApi:api},
      {name:'app-bootstrap',url:api+'/api/public/ai-workspace/apps/bootstrap',requestOrigin:app,installationId:input.installationId},
      {name:'unknown-app',url:api+'/api/public/ai-workspace/apps/bootstrap',requestOrigin:'https://unregistered-'+randomBytes(8).toString('hex')+'.'+appsDomain});
  }
  return plan;
}

export function curlArguments(probe) {
  const url=new URL(probe.url);
  fail(url.protocol==='https:'&&!url.username&&!url.password&&!url.port&&!url.search&&!url.hash,'Unexpected TLS probe URL');
  return ['--silent','--show-error','--http1.1','--connect-timeout','5','--max-time','20','--max-filesize','1048576',
    '--proto','=https','--noproxy','*','--cacert',inner+'/lab-tls/ca.pem','--resolve',url.hostname+':443:127.0.0.1',
    '--include','--write-out',marker+'%{json}',...(probe.requestOrigin?['--header','Origin: '+origin(probe.requestOrigin)]:[]),probe.url];
}

export function parseCurlResponse(raw) {
  const at=raw.lastIndexOf(marker);fail(at>=0,'TLS curl metadata is missing');
  const metadata=JSON.parse(raw.slice(at+marker.length)),response=raw.slice(0,at),split=response.indexOf('\r\n\r\n');
  fail(metadata.ssl_verify_result===0&&metadata.remote_ip==='127.0.0.1'&&split>=0,'TLS chain verification or fixed owned-server connection failed');
  const lines=response.slice(0,split).split('\r\n');
  const statusLine=/^HTTP\/1\.[01] (\d{3})(?: |$)/.exec(lines.shift());
  fail(statusLine&&Number(statusLine[1])===metadata.http_code,'Unexpected proxy HTTP response');
  const headers=Object.fromEntries(lines.map(line=>{const colon=line.indexOf(':');fail(colon>0,'Malformed response header');return [line.slice(0,colon).toLowerCase(),line.slice(colon+1).trim()];}));
  return {status:metadata.http_code,headers,body:response.slice(split+4)};
}

export function validateResponse(probe,response) {
  const {status,headers,body}=response;
  if(probe.name==='unknown-app') {
    fail([403,404].includes(status)&&!headers['access-control-allow-origin'],'An unregistered app origin must be denied without CORS admission');return;
  }
  fail(status===200,'Owned TLS route '+probe.name+' did not return HTTP 200; redirects are not followed');
  if(probe.name==='app-runtime-config') {
    const source=body.trim(),prefix='window.__LOOMAI_ENGAGE_CONFIG__=';
    fail(source.startsWith(prefix)&&source.endsWith(';'),'Unexpected Engage runtime configuration format');
    fail(JSON.parse(source.slice(prefix.length,-1)).platformApiBaseUrl===probe.expectedApi,'App shell bootstrap API is not the exact owned HTTPS API');return;
  }
  const value=JSON.parse(body);
  if(probe.name==='api')fail(value.mode==='SELF_HOSTED'&&value.customerIdentityProvider==='LOCAL','TLS route did not reach the self-hosted installation API');
  else if(probe.name==='app-bootstrap') {
    fail(value.schemaVersion==='loomai-ai-workspace-app-bootstrap-v1'&&value.installationId===probe.installationId
      &&value.delivery?.mode==='standalone'&&value.delivery.appUrl===probe.requestOrigin,'App bootstrap does not match the actual standalone app binding');
    fail(headers['access-control-allow-origin']===probe.requestOrigin,'App bootstrap must admit only the exact app origin');
    fail(new URL(value.installer.url).origin===new URL(probe.url).origin,'App installer assets must use this owned HTTPS API');
  } else {
    fail(value.status==='UP','TLS service '+probe.name+' is not ready');
    if(['engage','app-shell'].includes(probe.name))fail(value.service==='loomai-engage-standalone-workspace','App wildcard did not route to the actual Engage shell');
  }
}

export async function main(argv=process.argv.slice(2)) {
  fail([2,4].includes(argv.length)&&argv[0]==='--state'&&path.isAbsolute(argv[1])
    &&(argv.length===2||argv[2]==='--input'&&path.isAbsolute(argv[3])),'Use probe-tls.mjs --state /absolute/private/lab [--input /absolute/private/probe.json]');
  let input={};
  if(argv[3]) {const file=lstatSync(argv[3]);fail(file.isFile()&&!file.isSymbolicLink()&&(file.mode&0o077)===0,'Probe inputs must be private regular files');input=JSON.parse(readFileSync(argv[3],'utf8'));}
  const lab=ownedLab(argv[1]);
  fail(lab.exec('sh','-c','test ! -e "$1/.command-lock" && echo IDLE','loomai',inner)==='IDLE','Finish the active installer command before TLS probing');
  const tls=JSON.parse(lab.exec('cat',inner+'/lab-tls.private.json'));
  const identity=JSON.parse(lab.exec('cat',inner+'/installation.json'));
  const registration=JSON.parse(lab.exec('node','--input-type=module','-e',
    "import {readFileSync} from 'node:fs';const {serverUuid,destinationUuid,publicDomainSuffix}=JSON.parse(readFileSync(process.argv[1],'utf8'));console.log(JSON.stringify({serverUuid,destinationUuid,publicDomainSuffix}));",
    inner+'/coolify-registration.private.json'));
  assertTlsBinding(tls,identity,registration);
  fail(tls.configured===true&&tls.outerInstallationId===lab.owner.installationId,'TLS configuration belongs to another owned server');
  const checks=[];
  try {
    for(const probe of probePlan(tls.suffix,input)) {
      const response=parseCurlResponse(lab.exec('curl',...curlArguments(probe)));validateResponse(probe,response);
      checks.push({name:probe.name,url:probe.url,status:response.status,chainAndHostnameVerified:true,...(probe.requestOrigin?{requestOrigin:probe.requestOrigin}:{})});
    }
    const report={observedAt:new Date().toISOString(),installationId:identity.installationId,
      result:input.appOrigin?'APP_BOOTSTRAP_TLS_OBSERVED':'CORE_TLS_ONLY',checks,
      appInstallationId:input.installationId??null,runtimeTls:input.runtimeUrl?'OBSERVED':'NOT_SUPPLIED',
      appDeliveryBootstrap:input.appOrigin?'OBSERVED':'PENDING_ACTUAL_APP_INPUT',browserConversationTested:false,
      backendJavaTruststoreTested:false,publicDnsTlsTested:false,productionChanged:false};
    privateWrite(lab.state,'tls-probe.private.json',json(report));console.log(json(report).trim());
  } catch(error) {
    privateWrite(lab.state,'tls-probe.private.json',json({observedAt:new Date().toISOString(),result:'FAILED',checks,error:error.message,
      browserConversationTested:false,backendJavaTruststoreTested:false,productionChanged:false}));throw error;
  }
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href)main().catch(error=>{console.error(error.message);process.exitCode=1;});
