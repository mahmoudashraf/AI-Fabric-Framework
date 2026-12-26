import {createHash,createPrivateKey,createPublicKey,X509Certificate} from 'node:crypto';
import {chmodSync,existsSync,lstatSync,mkdirSync,mkdtempSync,readFileSync,renameSync,rmdirSync} from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {isDeepStrictEqual} from 'node:util';
import {directory,envText,fail,json,privateWrite,readEnv,run,runtime} from '../lib.mjs';
import {proxyModel} from '../ingress.mjs';
import {ownedLab} from './owned.mjs';
import {assertTlsBinding,tlsNames} from './tls-policy.mjs';

const hash=value=>createHash('sha256').update(value).digest('hex');
const publicDer=key=>key.export({type:'spki',format:'der'});
function privateDirectory(folder) {
  if(!existsSync(folder))mkdirSync(folder,{mode:0o700});
  const entry=lstatSync(folder);fail(entry.isDirectory()&&!entry.isSymbolicLink()&&(entry.mode&0o077)===0,'TLS directory must be private and not redirected');
}
function regular(file,privateMode=true) {
  const entry=lstatSync(file);fail(entry.isFile()&&!entry.isSymbolicLink()&&(!privateMode||(entry.mode&0o077)===0),'TLS inputs must be regular, private files');
  return readFileSync(file);
}
export function certificateInfo(folder,suffix) {
  const names=tlsNames(suffix),ca=new X509Certificate(regular(path.join(folder,'ca.pem'))),leaf=new X509Certificate(regular(path.join(folder,'leaf.pem')));
  const key=createPublicKey(createPrivateKey(regular(path.join(folder,'leaf-key.pem'))));
  fail(ca.ca && ca.verify(ca.publicKey) && !leaf.ca && leaf.verify(ca.publicKey) && leaf.checkIssued(ca),'Leaf certificate is not issued by the installation CA');
  fail(publicDer(key).equals(publicDer(leaf.publicKey)),'Leaf certificate and key differ');
  fail(leaf.subjectAltName===names.sans.map(name=>'DNS:'+name).join(', '),'Unexpected leaf DNS names');
  fail(leaf.checkHost('probe.'+suffix) && leaf.checkHost('probe.'+names.appsDomain),'Certificate does not cover both native zones');
  const now=Date.now();
  for(const cert of [ca,leaf])fail(Date.parse(cert.validFrom)<=now && Date.parse(cert.validTo)>now+86400000,'TLS certificate expired or expires within one day; explicit renewal required');
  const spkiSha256=createHash('sha256').update(publicDer(leaf.publicKey)).digest('base64');
  return {...names,spkiSha256,leafFingerprint256:leaf.fingerprint256,caFingerprint256:ca.fingerprint256};
}

export function ensureCertificates(folder,binding) {
  tlsNames(binding.suffix);
  if(existsSync(folder)) {
    privateDirectory(folder);
    const previous=JSON.parse(regular(path.join(folder,'binding.json')));
    fail(isDeepStrictEqual(previous,binding),'Existing CA belongs to different lab inputs; no keys were replaced');
    const info=certificateInfo(folder,binding.suffix);
    const ca=new X509Certificate(regular(path.join(folder,'ca.pem')));
    fail(publicDer(createPublicKey(createPrivateKey(regular(path.join(folder,'ca-key.pem'))))).equals(publicDer(ca.publicKey)),'CA certificate and key differ');
    return info;
  }
  const stage=mkdtempSync(path.join(path.dirname(folder),'.loomai-tls-'));chmodSync(stage,0o700);
  privateWrite(stage,'binding.json',json(binding));
  const extensions=['[v3_ca]','basicConstraints=critical,CA:TRUE,pathlen:0','keyUsage=critical,keyCertSign,cRLSign',
    'subjectKeyIdentifier=hash','[v3_leaf]','basicConstraints=critical,CA:FALSE','keyUsage=critical,digitalSignature,keyEncipherment',
    'extendedKeyUsage=serverAuth','subjectAltName='+tlsNames(binding.suffix).sans.map(name=>'DNS:'+name).join(',')].join('\n')+'\n';
  privateWrite(stage,'extensions.cnf',extensions);
  const openssl=(...args)=>run('openssl',args,{cwd:stage});
  openssl('genrsa','-out','ca-key.pem','3072');chmodSync(path.join(stage,'ca-key.pem'),0o600);
  openssl('req','-new','-x509','-sha256','-days','3650','-key','ca-key.pem','-out','ca.pem',
    '-subj','/CN=LoomAI isolated lab '+binding.installationId,'-extensions','v3_ca','-config','extensions.cnf');
  openssl('genrsa','-out','leaf-key.pem','2048');chmodSync(path.join(stage,'leaf-key.pem'),0o600);
  openssl('req','-new','-sha256','-key','leaf-key.pem','-out','leaf.csr','-subj','/CN=*.'+binding.suffix);
  openssl('x509','-req','-sha256','-days','365','-in','leaf.csr','-CA','ca.pem','-CAkey','ca-key.pem','-CAcreateserial',
    '-out','leaf.pem','-extfile','extensions.cnf','-extensions','v3_leaf');
  for(const name of ['ca.pem','leaf.pem','leaf.csr','ca.srl'])chmodSync(path.join(stage,name),0o600);
  const info=certificateInfo(stage,binding.suffix);renameSync(stage,folder);return info;
}

export function proxyCertificateLocation(proxy,short) {
  fail(proxy.State.Running && proxy.State.Health?.Status==='healthy' && ['', '0', 'root','0:0'].includes(proxy.Config.User??''),'Native Traefik must be healthy and run as root to read the private leaf key');
  const args=proxy.Config.Cmd??[];
  fail(args.includes('--providers.file.directory=/traefik/dynamic/') && args.includes('--providers.file.watch=true'),'Native Traefik file-provider watch has not been validated');
  const mount=proxy.Mounts.find(m=>m.Type==='bind'&&m.Destination==='/traefik'&&m.RW);
  fail(mount && mount.Source==='/data/coolify/proxy','Only the native /data/coolify/proxy bind is supported');
  fail(/^[a-f0-9]{12}$/.test(short),'Invalid installation certificate name');
  const name='loomai-'+short+'-lab-tls';
  const certificate={certFile:'/traefik/'+name+'/leaf.pem',keyFile:'/traefik/'+name+'/leaf-key.pem'};
  return {folder:path.join(mount.Source,name),dynamic:path.join(mount.Source,'dynamic',name+'.toml'),
    model:{tls:{certificates:[certificate]}},
    configurationText:'[[tls.certificates]]\ncertFile = '+JSON.stringify(certificate.certFile)+'\nkeyFile = '+JSON.stringify(certificate.keyFile)+'\n'};
}

export function tlsEnvironment(backend,engage,record) {
  const {suffix,appsDomain}=tlsNames(record.suffix),api='https://api.'+suffix,consoleOrigin='https://console.'+suffix;
  const marker='-Djavax.net.ssl.trustStore=/run/loomai-lab-cacerts';
  const options=backend.JAVA_TOOL_OPTIONS??'';
  fail(!/javax\.net\.ssl\.trustStore/.test(options)||options.split(/\s+/).includes(marker),'An operator truststore is already configured; refusing to replace it');
  fail(!/trustAll|disableHostnameVerification|jdk.internal.httpclient.disableHostnameVerification=true/i.test(options),'Global TLS relaxations are not supported');
  const append=(current,value)=>[...new Set((current??'').split(',').map(v=>v.trim()).filter(Boolean).concat(value))].join(',');
  return {backend:{...backend,JAVA_TOOL_OPTIONS:options.split(/\s+/).includes(marker)?options:[options,marker,'-Djavax.net.ssl.trustStorePassword=changeit'].filter(Boolean).join(' '),
    PLATFORM_PUBLIC_BASE_URL:api,LOOMAI_APP_DOMAIN:appsDomain,PLATFORM_AI_WORKSPACE_STANDALONE_BASE_DOMAIN:appsDomain,
    LOOMAI_ENGAGE_BASE_URL:'https://'+appsDomain,PLATFORM_AI_WORKSPACE_STANDALONE_SHELL_BASE_URL:'https://'+appsDomain,
    PLATFORM_CORS_ALLOWED_ORIGINS:append(backend.PLATFORM_CORS_ALLOWED_ORIGINS,consoleOrigin)},
    engage:{...engage,PLATFORM_API_BASE_URL:api,CONSOLE_FRAME_ANCESTORS:append(engage.CONSOLE_FRAME_ANCESTORS,consoleOrigin)}};
}

export function configureTls(state,outerInstallationId) {
  const lock=path.join(state,'.command-lock');mkdirSync(lock,{mode:0o700});
  try {
    const rt=runtime(state);rt.ownership();
    fail(rt.config.profiles.includes('engage'),'Configure the current Engage profile before lab TLS');
    const registration=JSON.parse(regular(path.join(state,'coolify-registration.private.json')));
    const native=JSON.parse(regular(path.join(state,'native-ingress.private.json')));
    const folder=path.join(state,'lab-tls');privateDirectory(folder);
    const binding=assertTlsBinding(JSON.parse(regular(path.join(folder,'binding.json'))),rt.identity,registration);
    fail(binding.outerInstallationId===outerInstallationId && native.sameDockerDaemonVerified===true
      && native.serverUuid===registration.serverUuid && native.destinationUuid===registration.destinationUuid,'Native TLS placement does not match this lab');
    const info=certificateInfo(folder,binding.suffix),short=rt.identity.installationId.replaceAll('-','').slice(0,12);
    const proxy=JSON.parse(rt.docker('inspect','coolify-proxy'))[0];
    fail(proxy.NetworkSettings.Networks[native.dockerNetwork],'Native proxy is not on the registered destination');
    const location=proxyCertificateLocation(proxy,short);
    // Copy the image's real default trust roots before adding only this installation CA.
    const api=rt.container('api'),truststore=path.join(folder,'cacerts'),cache=path.join(folder,'truststore.private.json');
    const trustIdentity={imageId:api.Image,caFingerprint256:info.caFingerprint256};
    if(!existsSync(cache)||!existsSync(truststore)||JSON.stringify(JSON.parse(regular(cache)))!==JSON.stringify(trustIdentity)) {
      const temp='/tmp/loomai-'+short+'-tls';
      if(existsSync(truststore))regular(truststore,false);
      rt.exec('api',['mkdir','-p',temp]);
      rt.docker('cp',path.join(folder,'ca.pem'),api.Id+':'+temp+'/ca.pem');
      rt.docker('exec','--user','0',api.Id,'chmod','644',temp+'/ca.pem');
      rt.exec('api',['sh','-eu','-c','cp "$JAVA_HOME/lib/security/cacerts" "$1/cacerts"; keytool -importcert -noprompt -alias "$2" -file "$1/ca.pem" -keystore "$1/cacerts" -storepass changeit',
        'loomai-lab-tls',temp,'loomai-lab-'+short]);
      rt.docker('cp',api.Id+':'+temp+'/cacerts',truststore);chmodSync(truststore,0o444);
      rt.exec('api',['rm','-f',temp+'/ca.pem',temp+'/cacerts']);
      privateWrite(folder,'truststore.private.json',json(trustIdentity));
    }
    regular(truststore,false);
    const record={...binding,...info,configured:true,truststoreImageId:api.Image,truststoreSha256:hash(readFileSync(truststore)),
      nativeCertificateFile:location.dynamic,routeTlsVerified:false,publicDnsTlsVerified:false};
    const environment=tlsEnvironment(readEnv(path.join(state,'backend.env')),readEnv(path.join(state,'engage.env')),record);
    const selected=proxyModel({identity:rt.identity,config:rt.config,network:native.dockerNetwork,suffix:binding.suffix,certificateResolver:null,localTls:true});
    fail(selected.alias===native.privateApiAlias,'Private API alias changed unexpectedly');
    selected.model.services.api.volumes=[{type:'bind',source:truststore,target:'/run/loomai-lab-cacerts',read_only:true}];
    privateDirectory(location.folder);
    const dynamicFolder=path.dirname(location.dynamic);
    fail(lstatSync(dynamicFolder).isDirectory()&&!lstatSync(dynamicFolder).isSymbolicLink(),'Native dynamic configuration directory is redirected');
    for(const name of ['leaf.pem','leaf-key.pem'])privateWrite(location.folder,name,regular(path.join(folder,name)));
    privateWrite(dynamicFolder,path.basename(location.dynamic),location.configurationText);
    privateWrite(state,'backend.env',envText(environment.backend));privateWrite(state,'engage.env',envText(environment.engage));
    privateWrite(state,'proxy.compose.json',json(selected.model));
    privateWrite(state,'lab-tls.private.json',json(record));
    privateWrite(state,'native-ingress.private.json',json({...native,origins:selected.origins,routeHttpVerified:false,routeTlsVerified:false,
      publicDnsTlsVerified:false,configurationPending:true,pendingServices:['api','engage']}));
    return record;
  } finally {rmdirSync(lock);}
}

export async function main(argv=process.argv.slice(2)) {
  fail(argv.length===3 && argv[0]==='configure' && argv[1]==='--state' && path.isAbsolute(argv[2]),'Use tls.mjs configure --state /absolute/private/lab');
  const lab=ownedLab(argv[2]),inner='/var/lib/loomai-install/state';
  fail(lab.exec('sh','-c','test ! -e "$1/.command-lock" && echo IDLE','loomai',inner)==='IDLE','An installer command is active');
  const identity=JSON.parse(lab.exec('cat',inner+'/installation.json'));
  const registration=JSON.parse(lab.exec('cat',inner+'/coolify-registration.private.json'));
  const binding={schemaVersion:1,installationId:identity.installationId,outerInstallationId:lab.owner.installationId,
    serverUuid:registration.serverUuid,destinationUuid:registration.destinationUuid,suffix:registration.publicDomainSuffix};
  assertTlsBinding(binding,identity,registration);
  const folder=path.join(lab.state,'lab-tls'),info=ensureCertificates(folder,binding);
  // The CA signing key remains on the host. Only the public CA and serving leaf enter the server.
  lab.docker('cp',directory+'/.',lab.server.Id+':/opt/loomai/');
  lab.exec('install','-d','-m','0700',inner+'/lab-tls');
  for(const name of ['binding.json','ca.pem','leaf.pem','leaf-key.pem'])lab.docker('cp',path.join(folder,name),lab.server.Id+':'+inner+'/lab-tls/'+name);
  const record=JSON.parse(lab.exec('node','--input-type=module','-e',
    "import {configureTls} from '/opt/loomai/lab/tls.mjs';console.log(JSON.stringify(configureTls(process.argv[1],process.argv[2])));",inner,lab.owner.installationId));
  privateWrite(lab.state,'lab-tls.private.json',json(record));
  privateWrite(folder,'chromium.private.json',json({args:['--ignore-certificate-errors-spki-list='+info.spkiSha256],
    proxy:{server:'http://127.0.0.1:19890',bypass:'127.0.0.1,localhost'},ignoreHTTPSErrors:false,ownedLabOnly:true}));
  console.log(json({configured:true,servicesRestarted:false,spkiSha256:info.spkiSha256,appsDomain:info.appsDomain,
    next:'Explicitly start the owned stack, then run provisioner/register and real TLS/app delivery verification. Existing releases are not rewritten.'}).trim());
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href)main().catch(error=>{console.error(error.message);process.exitCode=1;});
