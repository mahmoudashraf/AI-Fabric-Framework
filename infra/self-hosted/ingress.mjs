import {existsSync,readFileSync} from 'node:fs';
import {request as httpRequest} from 'node:http';
import {request as httpsRequest} from 'node:https';
import path from 'node:path';
import {envText,fail,json,privateWrite,readEnv,run} from './lib.mjs';
import {readLabTls,tlsNames} from './lab/tls-policy.mjs';

export function proxyModel({identity,config,network,suffix,certificateResolver,localTls=false}) {
  fail(typeof network==='string' && /^[a-zA-Z0-9_.-]+$/.test(network),'A native destination Docker network is required');
  fail(!certificateResolver || /^[a-zA-Z0-9_-]+$/.test(certificateResolver),'Invalid native proxy certificate resolver');
  const short=identity.installationId.replaceAll('-','').slice(0,12);
  const alias='loomai-platform-api-'+short;
  const local=config.isolatedLab===true;
  fail(!localTls||local,'Private CA routing is local-lab only');
  const scheme=localTls?'https':'http';
  const origins={api:local?scheme+'://api.'+suffix:config.apiUrl,console:local?scheme+'://console.'+suffix:config.consoleUrl};
  if(config.profiles.includes('engage'))origins.engage=local?scheme+'://'+(localTls?'apps.':'engage.')+suffix:config.engageUrl;
  fail(new Set(Object.values(origins).map(o=>new URL(o).hostname)).size===Object.keys(origins).length,'Native core ingress requires distinct API, Console and Engage hostnames');
  const services={};
  for(const [service,origin] of Object.entries(origins)) {
    const url=new URL(origin),id='loomai-'+short+'-'+service;
    const labels={'traefik.enable':'true','traefik.docker.network':network,
      [`traefik.http.services.${id}.loadbalancer.server.port`]:String({api:8088,console:3000,engage:8080}[service]),
      [`traefik.http.routers.${id}.rule`]:'Host(`'+url.hostname+'`)',[`traefik.http.routers.${id}.entrypoints`]:'http',
      [`traefik.http.routers.${id}.service`]:id,[`traefik.http.routers.${id}.priority`]:'100'};
    if(url.protocol==='https:') {
      labels[`traefik.http.routers.${id}.middlewares`]=id+'-https-redirect';
      labels[`traefik.http.middlewares.${id}-https-redirect.redirectscheme.scheme`]='https';
      labels[`traefik.http.middlewares.${id}-https-redirect.redirectscheme.permanent`]='true';
      for(const [key,value] of Object.entries({rule:'Host(`'+url.hostname+'`)',entrypoints:'https',service:id,tls:'true'}))labels[`traefik.http.routers.${id}-tls.${key}`]=value;
      labels[`traefik.http.routers.${id}-tls.priority`]='100';
      if(certificateResolver)labels[`traefik.http.routers.${id}-tls.tls.certresolver`]=certificateResolver;
    }
    if(service==='engage') {
      const escaped=tlsNames(suffix).appsDomain.replaceAll('.','\\.');
      const rule='HostRegexp(`^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.'+escaped+'$`)';
      for(const [key,value] of Object.entries({rule,entrypoints:'http',service:id,priority:'10'}))labels[`traefik.http.routers.${id}-apps.${key}`]=value;
      if(url.protocol==='https:') {
        labels[`traefik.http.routers.${id}-apps.middlewares`]=id+'-https-redirect';
        for(const [key,value] of Object.entries({rule,entrypoints:'https',service:id,priority:'10',tls:'true'}))labels[`traefik.http.routers.${id}-apps-tls.${key}`]=value;
        // Wildcard delivery needs an operator certificate (or separately qualified DNS-01), not HTTP-01 ACME.
      }
    }
    services[service]={networks:{proxy:service==='api'?{aliases:[alias]}:{}},labels};
  }
  return {model:{services,networks:{proxy:{external:true,name:network}}},alias,origins};
}

// A fresh controller also has a "localhost" row with no deployment key. Only
// start the proxy on the new, verified placement, never on that default row.
export function startInitialProxy(rt,server) {
  const name='loomai-'+rt.identity.installationId;
  fail(/^loomai-[a-f0-9-]{36}$/.test(name) && server.name===name && /^[a-zA-Z0-9_-]{8,64}$/.test(server.uuid??''),
    'Unexpected initial proxy server identity');
  if(rt.docker('ps','-aq','--filter','name=^/coolify-proxy$','--no-trunc'))return;
  const code=String.raw`$s=App\Models\Server::where("uuid","${server.uuid}")->where("name","${name}")->sole();
    if($s->id>0 && $s->isFunctional() && !$s->isProxyTransitionInProgress() && App\Actions\Proxy\CheckProxy::run($s)) {
      $s->markProxyTransitionStarted();
      try { App\Actions\Proxy\StartProxy::run($s, false); }
      finally { $s->markProxyTransitionFinished(); }
    }`;
  rt.exec('coolify',['php','artisan','tinker','--execute',code]);
}

// Observe asynchronous startup; never restart a stopped or unhealthy proxy.
export async function waitForProxy(rt,network,attempts=90,sleep=()=>new Promise(resolve=>setTimeout(resolve,2000))) {
  for(let attempt=0;attempt<attempts;attempt++) {
    const id=rt.docker('ps','-aq','--filter','name=^/coolify-proxy$','--no-trunc');
    if(id) {
      const native=JSON.parse(rt.docker('inspect',id))[0];
      fail(native.Name==='/coolify-proxy' && native.Id===id,'Unexpected native proxy identity');
      if(native.State.Running && native.State.Health?.Status==='healthy') {
        fail(native.NetworkSettings.Networks[network],'The native proxy must be healthy on the exact verified destination network');
        return;
      }
    }
    if(attempt+1<attempts)await sleep();
  }
  throw Error('Timed out waiting for the native Coolify proxy. Inspect its startup before resuming install.');
}

export async function configureIngress(rt,{api,server,destination,address,suffix,newServer=false}) {
  if(rt.config.mode!=='server')return {changed:false,qualified:false,reason:'separate-worker-debug-layout'};
  const known=path.join(rt.state,'server-known-hosts');
  const {port,user,hostKey}=rt.config.server;
  privateWrite(rt.state,'server-known-hosts',(port===22?address:`[${address}]:${port}`)+' '+hostKey.trim()+'\n');
  const ssh=command=>run('ssh',['-i',path.join(rt.state,'worker-key'),'-p',String(port),'-o','BatchMode=yes','-o','StrictHostKeyChecking=yes','-o','UserKnownHostsFile='+known,
    user+'@'+address,command],{state:rt.state});
  // Same-host execution is an installation boundary, not an assumption from matching IP labels.
  const localDocker=rt.docker('info','--format','{{.ID}}');
  fail(ssh("docker info --format '{{.ID}}'")===localDocker,'Registered server and local core must use the same Docker daemon');
  ssh('test -d /srv/loomai/document-sources || '+(user==='root'?'':'sudo -n ')+'install -d -m 0755 /srv/loomai/document-sources');
  const proxy=await api('GET',`/servers/${server.uuid}/proxy`);
  fail(String(proxy.proxy_type).toUpperCase()==='TRAEFIK','This package requires the native Traefik proxy; it never replaces another proxy type');
  const tls=readLabTls(rt.state,rt.identity,{serverUuid:server.uuid,destinationUuid:destination.uuid,publicDomainSuffix:suffix});
  const selected=proxyModel({identity:rt.identity,config:rt.config,network:destination.network,suffix,
    certificateResolver:tls?null:proxy.traefik_certificate_resolver,localTls:!!tls});
  if(tls)selected.model.services.api.volumes=[{type:'bind',source:path.join(rt.state,'lab-tls/cacerts'),target:'/run/loomai-lab-cacerts',read_only:true}];
  if(newServer)startInitialProxy(rt,server);
  // Inspect the actual native proxy and destination on this daemon before attaching core workloads.
  await waitForProxy(rt,destination.network);
  const file=path.join(rt.state,'proxy.compose.json'),next=json(selected.model);
  const changed=!existsSync(file)||readFileSync(file,'utf8')!==next;
  if(changed)privateWrite(rt.state,'proxy.compose.json',next);
  const backend=readEnv(path.join(rt.state,'backend.env'));
  const callback='http://'+selected.alias+':8088';
  const ingressAddress=rt.config.profiles.includes('engage')?address:'';
  const envChanged=backend.PLATFORM_ASSISTANT_PLATFORM_BASE_URL!==callback
    || backend.PLATFORM_INSTALLATION_ENGAGEINGRESSADDRESS!==ingressAddress;
  if(envChanged)privateWrite(rt.state,'backend.env',envText({...backend,PLATFORM_ASSISTANT_PLATFORM_BASE_URL:callback,
    PLATFORM_INSTALLATION_ENGAGEINGRESSADDRESS:ingressAddress}));
  privateWrite(rt.state,'native-ingress.private.json',json({observedAt:new Date().toISOString(),serverUuid:server.uuid,destinationUuid:destination.uuid,
    dockerNetwork:destination.network,sameDockerDaemonVerified:true,proxyType:proxy.proxy_type,certificateResolver:proxy.traefik_certificate_resolver??null,
    origins:selected.origins,privateApiAlias:selected.alias,assistantPlatformBaseUrl:callback,
    routeHttpVerified:false,publicDnsTlsVerified:false}));
  return {changed:changed||envChanged,qualified:true,...selected};
}

export async function verifyIngress(rt) {
  const file=path.join(rt.state,'native-ingress.private.json');if(!existsSync(file))return false;
  const record=JSON.parse(readFileSync(file,'utf8'));
  const registration=JSON.parse(readFileSync(path.join(rt.state,'coolify-registration.private.json'),'utf8'));
  fail(record.serverUuid===registration.serverUuid && record.destinationUuid===registration.destinationUuid,'Ingress identity differs from native registration');
  const address=rt.config.server.address;
  const tls=readLabTls(rt.state,rt.identity,registration);
  for(const [service,origin] of Object.entries(record.origins)) {
    const url=new URL(origin),pathName=service==='api'?'/api/platform/installation':'/health';
    let response;
    for(let attempt=0;attempt<20;attempt++) {
      response=await new Promise((resolve,reject)=>{
        const req=httpRequest({hostname:address,port:80,path:pathName,headers:{Host:url.hostname}},res=>{
          let body='';res.setEncoding('utf8');res.on('data',chunk=>{body+=chunk;if(body.length>1024*1024)res.destroy(Error('Oversized native proxy response'));});
          res.on('end',()=>resolve({status:res.statusCode,headers:res.headers,body}));res.on('error',reject);
        });
        req.on('error',reject);req.setTimeout(10000,()=>req.destroy(Error('Native proxy request timed out')));req.end();
      });
      if(response.status>=200 && response.status<300 || url.protocol==='https:' && [301,302,307,308].includes(response.status))break;
      await new Promise(resolve=>setTimeout(resolve,1000));
    }
    if(url.protocol==='https:')fail([301,302,307,308].includes(response.status) && response.headers.location?.startsWith(origin),'Native HTTPS redirect is missing');
    else {
      fail(response.status>=200 && response.status<300,'Native core proxy route did not become healthy');const body=JSON.parse(response.body);
      fail(service==='api'?body.mode==='SELF_HOSTED':body.status==='UP','Native proxy returned a different service');
    }
    if(tls) {
      const secure=await new Promise((resolve,reject)=>{
        const req=httpsRequest({hostname:address,port:443,servername:url.hostname,path:pathName,headers:{Host:url.hostname},
          ca:readFileSync(path.join(rt.state,'lab-tls/ca.pem')),rejectUnauthorized:true},res=>{
          let body='';res.setEncoding('utf8');res.on('data',chunk=>{body+=chunk;if(body.length>1024*1024)res.destroy(Error('Oversized TLS route response'));});
          res.on('end',()=>resolve({status:res.statusCode,body}));res.on('error',reject);
        });req.on('error',reject);req.setTimeout(10000,()=>req.destroy(Error('Native TLS route timed out')));req.end();
      });
      fail(secure.status>=200&&secure.status<300,'Native TLS core route failed');
      const body=JSON.parse(secure.body);fail(service==='api'?body.mode==='SELF_HOSTED':body.status==='UP','TLS proxy returned a different service');
    }
  }
  privateWrite(rt.state,'native-ingress.private.json',json({...record,checkedAt:new Date().toISOString(),routeHttpVerified:true,routeTlsVerified:!!tls}));
  return true;
}
