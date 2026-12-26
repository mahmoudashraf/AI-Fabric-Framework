import {existsSync,lstatSync,mkdirSync,readFileSync,rmdirSync} from 'node:fs';
import path from 'node:path';
import {isDeepStrictEqual} from 'node:util';
import {envText,fail,immutableImage,json,normalizeConfig,privateWrite,readEnv,readInstallation} from '../lib.mjs';
import {proxyModel} from '../ingress.mjs';
import {readLabTls} from './tls-policy.mjs';

export function engageConfig(input,image,url) {
  const config=normalizeConfig(input);
  fail(config.mode==='lab'||config.isolatedLab===true,'Engage configuration helper is local-lab only');
  fail(immutableImage(image,true),'Engage needs an immutable cached image ID or manifest reference, not a mutable tag');
  const parsed=new URL(url);
  fail(parsed.protocol==='http:' && ['127.0.0.1','localhost'].includes(parsed.hostname) && !parsed.username && !parsed.password
    && parsed.pathname==='/' && !parsed.search && !parsed.hash && Number(parsed.port)===config.ports.engage,
    'Engage URL must be loopback HTTP on the already configured Engage port');
  if(config.profiles.includes('engage'))fail(config.images.engage===image && config.engageUrl===parsed.origin,
    'Engage is already configured with different inputs; a reviewed profile update is required');
  return normalizeConfig({...config,profiles:config.profiles.includes('engage')?config.profiles:[...config.profiles,'engage'],
    images:{...config.images,engage:image},engageUrl:parsed.origin});
}
function writeChanges(state,files) {
  const changed=[];
  // Validate every destination before the first write, so a redirected file cannot partially reconfigure the profile.
  for(const name of Object.keys(files))if(existsSync(path.join(state,name))) {
    const entry=lstatSync(path.join(state,name));
    fail(entry.isFile()&&!entry.isSymbolicLink()&&(entry.mode&0o077)===0,'Profile metadata must be private regular files');
  }
  for(const [name,value] of Object.entries(files))if(!existsSync(path.join(state,name))||readFileSync(path.join(state,name),'utf8')!==value) {
    privateWrite(state,name,value);changed.push(name);
  }
  return changed;
}
const addOrigin=(current,value)=>[...new Set([...(current??'').split(',').map(o=>o.trim()).filter(Boolean),value])].join(',');

export function configureEngage(state,image,url) {
  const lock=path.join(state,'.command-lock');
  fail(!existsSync(lock),'An installer command is active; Engage configuration was not changed');
  mkdirSync(lock,{mode:0o700});
  try {
    const identity=readInstallation(state);
    fail(identity.config.isolatedLab===true,'Engage activation requires the owned whole-server lab');
    const config=engageConfig(identity.config,image,url);
    const compose=readEnv(path.join(state,'compose.env')),backend=readEnv(path.join(state,'backend.env'));
    const consoleEnv=readEnv(path.join(state,'console.env')),engage=readEnv(path.join(state,'engage.env'));
    const files={
      'compose.env':envText({...compose,ENGAGE_IMAGE:image,ENGAGE_PORT:config.ports.engage}),
      'backend.env':envText({...backend,LOOMAI_ENGAGE_BASE_URL:config.engageUrl}),
      'console.env':envText({...consoleEnv,PLATFORM_UI_ENGAGE_FRAME_ORIGINS:addOrigin(consoleEnv.PLATFORM_UI_ENGAGE_FRAME_ORIGINS,config.engageUrl)}),
      'engage.env':envText({...engage,PLATFORM_API_BASE_URL:config.apiUrl,CONSOLE_FRAME_ANCESTORS:addOrigin(engage.CONSOLE_FRAME_ANCESTORS,config.consoleUrl)}),
      'installation.json':json({...identity,config}),
    };
    const nativeFile=path.join(state,'native-ingress.private.json'),registrationFile=path.join(state,'coolify-registration.private.json');
    fail(existsSync(nativeFile)===existsSync(registrationFile),'Finish native ingress registration before configuring Engage');
    if(existsSync(nativeFile)) {
      const native=JSON.parse(readFileSync(nativeFile,'utf8')),registration=JSON.parse(readFileSync(registrationFile,'utf8'));
      fail(native.sameDockerDaemonVerified===true && native.serverUuid===registration.serverUuid && native.destinationUuid===registration.destinationUuid,
        'Existing native ingress does not match the registered local target');
      const tls=readLabTls(state,identity,registration);
      const selected=proxyModel({identity,config,network:native.dockerNetwork,suffix:registration.publicDomainSuffix,
        certificateResolver:tls?null:native.certificateResolver,localTls:!!tls});
      if(tls) {
        selected.model.services.api.volumes=[{type:'bind',source:path.join(state,'lab-tls/cacerts'),target:'/run/loomai-lab-cacerts',read_only:true}];
        files['backend.env']=envText(backend);files['engage.env']=envText(engage);
      }
      fail(selected.alias===native.privateApiAlias,'Existing private API alias differs from this installation');
      files['proxy.compose.json']=json(selected.model);
      if(!identity.config.profiles.includes('engage')||!isDeepStrictEqual(native.origins,selected.origins)) {
        const {checkedAt,...previous}=native;
        files['native-ingress.private.json']=json({...previous,origins:selected.origins,routeHttpVerified:false,publicDnsTlsVerified:false,
          configurationPending:true,pendingServices:['engage']});
      }
    }
    const changedFiles=writeChanges(state,files);
    return {installationId:identity.installationId,config,changedFiles,configurationOnly:true,servicesStarted:false};
  } finally {rmdirSync(lock);}
}

export function synchronizeHostEngage(state,installed) {
  const current=normalizeConfig(JSON.parse(readFileSync(path.join(state,'input.json'),'utf8')));
  const installedConfig=installed.config;
  fail(current.mode==='lab' && installed.configurationOnly===true && installedConfig?.mode==='server' && installedConfig.isolatedLab===true,
    'Expected an actual configuration-only result from the owned whole-server lab');
  const config=engageConfig(current,installedConfig.images.engage,installedConfig.engageUrl);
  for(const field of ['project','adminEmail','ownerEmail','workspaceName','apiUrl','consoleUrl','publicDomainSuffix','ports'])
    fail(isDeepStrictEqual(config[field],installedConfig[field]),'Outer and installed configuration disagree; reconcile before enabling Engage');
  for(const field of ['backend','console'])fail(config.images[field]===installedConfig.images[field],'Application image metadata disagree');
  const owner=JSON.parse(readFileSync(path.join(state,'outer-identity.json'),'utf8'));
  fail(owner.project===config.project+'-server-lab','Outer lab identity does not match its configuration');
  return writeChanges(state,{'input.json':json(config),'inner-config.private.json':json(installedConfig)});
}
