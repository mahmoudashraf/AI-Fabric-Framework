import {existsSync, readFileSync} from 'node:fs';
import {lookup} from 'node:dns/promises';
import path from 'node:path';
import {envText,fail, json, privateWrite, readEnv, release} from './lib.mjs';
import {readLabTls} from './lab/tls-policy.mjs';
import {bindControllerCallback} from './controller-callback.mjs';

const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
export function registrationRequest(config,observed,{labTlsEnabled=false}={}) {
  return {...observed,runtimeDatabaseImage:release.images.postgres,
    allowEmbeddedConnector:config.allowEmbeddedConnector===true,
    forceHttps:config.mode==='server' && (config.isolatedLab!==true||labTlsEnabled)};
}
export async function request(rt, base, resource, {method='GET',body,headers={}}={}) {
  fail(resource.startsWith('/') && !resource.startsWith('//'),'Relative API path required');
  const response=await fetch(base+resource,{method,redirect:'error',signal:AbortSignal.timeout(60000),
    headers:{Accept:'application/json','Content-Type':'application/json',...headers},...(body===undefined?{}:{body:JSON.stringify(body)})});
  const raw=await response.text();
  fail(raw.length<2*1024*1024,'Oversized API response');
  let value;try{value=JSON.parse(raw);}catch{value=raw.trim();}
  if(!response.ok){
    privateWrite(rt.state,'api-error.private.json',json({resource,status:response.status,body:value}));
    throw Error(`Local API ${resource} returned ${response.status}; details retained privately. No write was retried.`);
  }
  return {value,response};
}
export const platformBase=rt=>`http://127.0.0.1:${rt.config.ports.api}`;
export async function bootstrap(rt) {
  const summary=(await request(rt,platformBase(rt),'/api/platform/installation')).value;
  fail(summary.mode==='SELF_HOSTED' && summary.customerIdentityProvider==='LOCAL','Backend does not expose the confirmed self-hosted identity contract');
  if(!summary.setupRequired) {
    fail(existsSync(path.join(rt.state,'bootstrap-response.private.json')),'Setup is already closed without a local bootstrap response; inspect ownership instead of creating or resetting users');
    console.log('Existing one-time installation setup remains closed. No users or passwords changed.');return;
  }
  const credentials=JSON.parse(readFileSync(path.join(rt.state,'first-admin.private.json'),'utf8'));
  const body={adminEmail:credentials.email,adminDisplayName:'Installation administrator',adminPassword:credentials.password,
    ownerEmail:credentials.ownerEmail,ownerDisplayName:'Workspace owner',ownerPassword:credentials.ownerPassword,workspaceName:credentials.workspaceName};
  const result=(await request(rt,platformBase(rt),'/api/platform/installation/bootstrap',{method:'POST',body,headers:{'X-LoomAI-Setup-Token':credentials.installToken}})).value;
  fail(result.adminUserId && result.ownerUserId && result.adminUserId!==result.ownerUserId && result.customerId,'Bootstrap response is missing distinct owned identity records');
  privateWrite(rt.state,'bootstrap-response.private.json',json(result));
  console.log(json({bootstrap:'OBSERVED',adminAndOwnerSeparate:true,workspaceCreated:true}).trim());
}

export async function provisioner(rt) {
  const local=`http://127.0.0.1:${rt.config.ports.coolify}`;
  const php=code=>rt.exec('coolify',['php','artisan','tinker','--execute',code]);
  const tokenName='loomai-installer-'+rt.identity.installationId;
  const tokenFile=path.join(rt.state,'coolify-admin-token.private.json');
  let adminToken;
  if(existsSync(tokenFile))adminToken=JSON.parse(readFileSync(tokenFile,'utf8')).token;
  else {
    const code=String.raw`$u=App\Models\User::where('email',${JSON.stringify(rt.config.adminEmail)})->firstOrFail();
      $team=$u->teams()->firstOrFail(); session(['currentTeam'=>$team]);
      $s=App\Models\InstanceSettings::firstOrFail(); $s->is_api_enabled=true; $s->save();
      if($u->tokens()->where('name',${JSON.stringify(tokenName)})->exists())throw new Exception('Recover existing private token; refusing credential regeneration');
      $t=$u->createToken(${JSON.stringify(tokenName)},['root']);
      $t->accessToken->forceFill(['team_id'=>$team->id])->save(); echo json_encode(['token'=>$t->plainTextToken]);`;
    const value=JSON.parse(php(code));adminToken=value.token;
    fail(typeof adminToken==='string' && adminToken.length>30,'Coolify did not issue a native token');
    privateWrite(rt.state,'coolify-admin-token.private.json',json(value),true);
  }
  const api=async(method,resource,body,token=adminToken)=>(await request(rt,local,'/api/v1'+resource,{method,body,headers:{Authorization:'Bearer '+token}})).value;
  const version=await api('GET','/version'); fail(version===release.coolifyVersion,'Installed controller version differs from package pin');
  const name='loomai-'+rt.identity.installationId;
  const keys=await api('GET','/security/keys');
  let key=keys.find(k=>k.name===name);
  if(!key)key=await api('POST','/security/keys',{name,private_key:readFileSync(path.join(rt.state,'worker-key'),'utf8')});
  let address,hostKey,user,port;
  if(rt.config.mode==='lab') {
    const worker=rt.container('worker');
    const networks=Object.values(worker.NetworkSettings.Networks);fail(networks.length===1,'Worker must use its isolated control network');
    address=networks[0].IPAddress;hostKey=rt.exec('worker',['cat','/etc/ssh/ssh_host_ed25519_key.pub']);user='loomops';port=22;
  } else ({address,hostKey,user,port}=rt.config.server);
  const servers=await api('GET','/servers');let server=servers.find(s=>s.name===name);
  const newServer=!server;
  if(server)fail(server.ip===address && server.user===user && Number(server.port)===port,'Existing native server has different SSH placement');
  else server=await api('POST','/servers',{name,ip:address,user,port,private_key_uuid:key.uuid,server_role:'both',instant_validate:false,ssh_host_key:hostKey});
  server=await api('GET','/servers/'+server.uuid);
  const controllerCallback=await bindControllerCallback({config:rt.config,installationId:rt.identity.installationId,server,api});
  privateWrite(rt.state,'controller-callback.private.json',json({observedAt:new Date().toISOString(),...controllerCallback}));
  await api('POST',`/servers/${server.uuid}/validate`,{install:false});
  const deadline=Date.now()+180000;
  for(;;) {
    const observed=await api('GET','/servers/'+server.uuid);
    if(observed.settings?.is_reachable && observed.settings?.is_usable)break;
    fail(Date.now()<deadline,'Native server validation did not become usable; no target receipt was created');await delay(3000);
  }
  const rawDestinations=await api('GET',`/servers/${server.uuid}/destinations`);
  const destinations=Array.isArray(rawDestinations)?rawDestinations:rawDestinations.destinations;
  const destination=destinations?.find(d=>d.network==='coolify');fail(destination?.uuid,'Validated server has no native coolify destination');
  let project=(await api('GET','/projects')).find(p=>p.name===name);
  if(!project)project=await api('POST','/projects',{name,description:'This installation, owned by '+rt.identity.installationId});
  const environments=()=>api('GET',`/projects/${project.uuid}/environments`).then(v=>Array.isArray(v)?v:v.environments);
  let list=await environments();
  for(const environment of ['staging','production']) if(!list.some(e=>e.name===environment)) await api('POST',`/projects/${project.uuid}/environments`,{name:environment});
  list=await environments();const staging=list.find(e=>e.name==='staging'),production=list.find(e=>e.name==='production');
  fail(staging?.uuid && production?.uuid && staging.uuid!==production.uuid,'Distinct observed native environment IDs required');
  const managedFile=path.join(rt.state,'coolify-managed-token.private.json');let token;
  if(existsSync(managedFile))token=JSON.parse(readFileSync(managedFile,'utf8')).token;
  else {
    const managedName='loomai-platform-'+rt.identity.installationId;
    const code=String.raw`$u=App\Models\User::where('email',${JSON.stringify(rt.config.adminEmail)})->firstOrFail();
      $team=$u->teams()->firstOrFail(); session(['currentTeam'=>$team]);
      if($u->tokens()->where('name',${JSON.stringify(managedName)})->exists())throw new Exception('Recover existing platform token');
      $t=$u->createToken(${JSON.stringify(managedName)},['read','read:sensitive','write','write:sensitive','deploy','delete']);
      $t->accessToken->forceFill(['team_id'=>$team->id,'scopes'=>null])->save();
      echo json_encode(['token'=>$t->plainTextToken]);`;
    const value=JSON.parse(php(code));token=value.token;
    privateWrite(rt.state,'coolify-managed-token.private.json',json(value),true);
  }
  // Use the actual managed credential, not the installer's root token, to observe its preflight visibility.
  await api('GET',`/projects/${project.uuid}`,undefined,token);
  await api('GET',`/servers/${server.uuid}`,undefined,token);
  let suffix=rt.config.publicDomainSuffix;
  if(rt.config.isolatedLab && suffix==='localhost') {
    suffix=address.replaceAll('.','-')+'.sslip.io';
    const resolved=await lookup('qualification.'+suffix,{family:4});
    fail(resolved.address===address,'Local runtime domain does not resolve to the observed isolated server');
  }
  const observed={baseUrl:'http://coolify:8080',apiToken:token,projectUuid:project.uuid,serverUuid:server.uuid,destinationUuid:destination.uuid,
    stagingEnvironmentUuid:staging.uuid,productionEnvironmentUuid:production.uuid,apiVersionPinned:version,publicDomainSuffix:suffix,
  };
  const tls=readLabTls(rt.state,rt.identity,observed);
  const registration=registrationRequest(rt.config,observed,{labTlsEnabled:!!tls});
  privateWrite(rt.state,'coolify-registration.private.json',json(registration));
  privateWrite(rt.state,'provisioner-observation.private.json',json({observedAt:new Date().toISOString(),coolifyVersion:version,serverValidation:'NATIVE_REACHABLE_AND_USABLE',
    controllerCallback,
    serverUuid:server.uuid,destinationUuid:destination.uuid,projectUuid:project.uuid,stagingEnvironmentUuid:staging.uuid,productionEnvironmentUuid:production.uuid,
    managementTokenScope:'installation-owned-team; read/read-sensitive/write/write-sensitive/deploy/delete; no root',platformRegistration:'NOT_YET_OBSERVED',brainDeployment:'NOT_TESTED'}));
  const backend=readEnv(path.join(rt.state,'backend.env'));
  const updated={...backend};
  updated.AI_FABRIC_FRAMEWORK_VERSION=release.aiFabricFrameworkVersion;
  for(const environment of ['STAGING','PRODUCTION']) {
    updated[`PLATFORM_CUSTOMER_SELF_SERVICE_${environment}_SERVER_UUID`]=server.uuid;
    updated[`PLATFORM_CUSTOMER_SELF_SERVICE_${environment}_SERVER_ADDRESS`]=address;
    updated[`PLATFORM_CUSTOMER_SELF_SERVICE_${environment}_SERVER_REPORTED_ADDRESS`]=address;
  }
  if(rt.config.isolatedLab&&!tls)updated.PLATFORM_PUBLIC_BASE_URL=`http://${address}:${rt.config.ports.api}`;
  if(JSON.stringify(updated)!==JSON.stringify(backend)) {
    privateWrite(rt.state,'backend.env',envText(updated));
  }
  const {configureIngress,verifyIngress}=await import('./ingress.mjs');
  const ingress=await configureIngress(rt,{api,server,destination,address,suffix,newServer});
  const needsRefresh=ingress.changed||JSON.stringify(updated)!==JSON.stringify(backend);
  if(needsRefresh) {
    const apps=['api','console',...(rt.config.profiles.includes('engage')?['engage']:[])].filter(service=>rt.compose('ps','-q',service));
    if(apps.length)rt.compose('up','-d','--no-build','--no-deps','--wait','--wait-timeout','300',...apps);
  }
  if(ingress.qualified && rt.compose('ps','-q','api'))await verifyIngress(rt);
  console.log(json({provisioner:'NATIVE_SERVER_AND_ENVIRONMENTS_OBSERVED',registrationFile:path.join(rt.state,'coolify-registration.private.json'),brainDeployment:'NOT_TESTED'}).trim());
}
export async function register(rt) {
  const observed=JSON.parse(readFileSync(path.join(rt.state,'coolify-registration.private.json'),'utf8'));
  const body=registrationRequest(rt.config,observed,{labTlsEnabled:!!readLabTls(rt.state,rt.identity,observed)});
  privateWrite(rt.state,'coolify-registration.private.json',json(body));
  const env=readEnv(path.join(rt.state,'backend.env'));
  const result=(await request(rt,platformBase(rt),'/api/self-hosted/coolify',{method:'POST',body,headers:{'X-PLATFORM-API-KEY':env.PLATFORM_ADMIN_API_KEY}})).value;
  fail(result.verificationStatus==='PASSED' && result.targetProfileIds?.includes('dtp-self-hosted-staging') && result.targetProfileIds?.includes('dtp-self-hosted-production'),'Backend did not return both verified local target registrations');
  privateWrite(rt.state,'registration-response.private.json',json(result));
  await verifyTargetDefaults(rt);
  console.log(json({targetRegistration:'NATIVE_PREFLIGHT_PASSED',targetProfileIds:result.targetProfileIds,brainDeployment:'NOT_TESTED'}).trim());
}

export async function verifyTargetDefaults(rt) {
  const installation=(await request(rt,platformBase(rt),'/api/platform/installation')).value;
  fail(installation.mode==='SELF_HOSTED','Distribution image pins can only be changed on this self-hosted installation');
  const registration=JSON.parse(readFileSync(path.join(rt.state,'coolify-registration.private.json'),'utf8'));
  const env=readEnv(path.join(rt.state,'backend.env'));
  const headers={'X-PLATFORM-API-KEY':env.PLATFORM_ADMIN_API_KEY};
  const targets=(await request(rt,platformBase(rt),'/api/deployment-provider/target-profiles',{headers})).value;
  const observations=[];
  for(const id of ['dtp-self-hosted-staging','dtp-self-hosted-production']) {
    const target=targets.find(t=>t.id===id);
    fail(target?.providerType==='COOLIFY' && target.credentialRefId==='self-hosted-coolify'
      && target.providerConfig.serverUuid===registration.serverUuid && target.providerConfig.destinationUuid===registration.destinationUuid
      && target.providerConfig.projectUuid===registration.projectUuid,'Refusing image-default changes outside the exact registered local targets');
    // The registrar owns reconciliation. The older generic admin PATCH cannot write these fields.
    fail(target.resourceDefaults?.runtimeDatabaseMode==='COOLIFY_POSTGRES' && target.resourceDefaults?.runtimeDatabaseImage===release.images.postgres,
      'Registered local target defaults are not distribution-pinned yet. Backend registration reconciliation is required; no PATCH or database bypass is attempted.');
    if(rt.config.allowEmbeddedConnector) {
      fail(target.resourceDefaults.allowEmbeddedConnector===true && ['runtime','connector'].every(role=>
        Number(target.resourceDefaults[role+'LimitsCpus']??target.resourceDefaults.limitsCpus)>0),
        'This installation requires embedded connector support and positive CPU limits on both roles. Review the target defaults.');
    }
    observations.push({targetId:id,allowEmbeddedConnector:target.resourceDefaults.allowEmbeddedConnector===true,runtimeDatabaseMode:target.resourceDefaults.runtimeDatabaseMode,runtimeDatabaseImage:target.resourceDefaults.runtimeDatabaseImage});
  }
  privateWrite(rt.state,'target-image-pins.private.json',json({observedAt:new Date().toISOString(),observations}));
  console.log('Observed both exact local targets using the distribution-pinned managed PostgreSQL image.');
}
