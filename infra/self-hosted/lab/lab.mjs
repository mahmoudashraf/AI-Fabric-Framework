import {randomUUID} from 'node:crypto';
import {chmodSync,existsSync,mkdirSync,readFileSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {isDeepStrictEqual} from 'node:util';
import {directory,fail,immutableImage,json,normalizeConfig,privateWrite,release,run,safeState} from '../lib.mjs';
import {transfer} from './transfer.mjs';

const argv=process.argv.slice(2),command=argv.shift()??'status';
fail(['prepare','start','images','transfer','registry','run','status','stop','export-owner','update-local-images','refresh-fixture','refresh-console','enable-engage'].includes(command),'Unknown whole-server lab command');
const at=argv.indexOf('--state');
const state=safeState(at>=0?argv.splice(at,2)[1]:path.join(os.homedir(),'.codex/private/loomai-self-hosted-single-server'));
const docker=(...args)=>run('docker',['--context','desktop-linux',...args],{...(existsSync(state)?{state}:{})});
const compose=(...args)=>docker('compose','-p',JSON.parse(readFileSync(path.join(state,'outer-identity.json'),'utf8')).project,'-f',path.join(state,'outer-compose.json'),...args);
const owned=()=>{
  const ids=compose('ps','-aq','server').split('\n').filter(Boolean);fail(ids.length===1,'One isolated server required');
  const info=JSON.parse(docker('inspect',ids[0]))[0];
  const identity=JSON.parse(readFileSync(path.join(state,'outer-identity.json'),'utf8'));
  fail(info.Config.Labels['loomai.installation']===identity.installationId,'Outer lab ownership mismatch');
  fail(!info.Mounts.some(v=>v.Destination==='/var/run/docker.sock'),'The lab must never use the laptop Docker socket');
  return info;
};
const exec=(...args)=>docker('exec','-i',owned().Id,...args);
if(command==='prepare') {
  fail(argv[0]==='--config' && argv[1] && argv.length===2,'prepare requires --config /absolute/private/config.json');
  const config=normalizeConfig(JSON.parse(readFileSync(argv[1],'utf8')));fail(config.mode==='lab','Use lab config for this local fixture');
  if(existsSync(state)) {
    fail(isDeepStrictEqual(normalizeConfig(JSON.parse(readFileSync(path.join(state,'input.json'),'utf8'))),config),'Lab input changed; existing data and credentials were preserved');
    console.log('Existing whole-server lab preparation retained.');
  } else {
    mkdirSync(state,{mode:0o700});
    const save=(name,value)=>privateWrite(state,name,value,true);
    const installationId=randomUUID();
    run('ssh-keygen',['-q','-t','ed25519','-N','','-C','loomai-whole-server-lab','-f',path.join(state,'installer-key')]);chmodSync(path.join(state,'installer-key.pub'),0o600);
    save('host.json',json({schemaVersion:1,hostName:'loomai-self-hosted-server',user:'loomops',sshPort:22,sshAllowedCidrs:['172.16.0.0/12'],
      authorizedKeys:[readFileSync(path.join(state,'installer-key.pub'),'utf8').trim()],dockerVersion:'27.5.1',dockerAddressPool:'172.30.0.0/16',dockerSubnetSize:24}));
    save('input.json',json(config));save('outer-identity.json',json({schemaVersion:1,installationId,project:config.project+'-server-lab',createdAt:new Date().toISOString()}));
    const image='loomai-self-hosted-server-lab:local';
    docker('build','--pull=false','-t',image,'-f',path.join(directory,'lab/Dockerfile'),path.resolve(directory,'../..'));
    const imageId=JSON.parse(docker('image','inspect',image))[0].Id;
    const labels={'loomai.installation':installationId,'loomai.package':'self-hosted-single-server-lab'};
    save('outer-compose.json',json({services:{server:{image:imageId,privileged:true,restart:'no',mem_limit:'6g',cpus:3,environment:{LOOMAI_ISOLATED_LAB:'true',DOCKER_DRIVER:'overlay2'},labels,
      volumes:[state+'/host.json:/run/lab/host.json:ro',state+'/installer-key:/run/lab/installer-key:ro','server-docker:/var/lib/docker','server-coolify:/data/coolify','installation:/var/lib/loomai-install'],
      ports:Object.values(config.ports).map(p=>`127.0.0.1:${p}:${p}`),
      healthcheck:{test:['CMD-SHELL','docker info >/dev/null && /usr/sbin/sshd -t'],interval:'5s',timeout:'3s',retries:40},
      logging:{driver:'json-file',options:{'max-size':'10m','max-file':'3'}}}},volumes:{'server-docker':{labels},'server-coolify':{labels},installation:{labels}}}));
    console.log('Prepared one isolated local server. It has no laptop Docker socket or live credentials.');
  }
} else {
  fail(existsSync(path.join(state,'outer-identity.json')),'Prepare this local lab first');
  const config=JSON.parse(readFileSync(path.join(state,'input.json'),'utf8'));
  if(command==='refresh-fixture') {
    owned();fail(argv.length===0,'No extra fixture refresh options are accepted');
    docker('build','--pull=false','-t','loomai-self-hosted-server-lab:local','-f',path.join(directory,'lab/Dockerfile'),path.resolve(directory,'../..'));
    const imageId=JSON.parse(docker('image','inspect','loomai-self-hosted-server-lab:local'))[0].Id;
    const model=JSON.parse(readFileSync(path.join(state,'outer-compose.json'),'utf8'));
    model.services.server.image=imageId;model.services.server.environment.DOCKER_DRIVER='overlay2';
    model.services.server.ports=Object.values(normalizeConfig(config).ports).map(p=>`127.0.0.1:${p}:${p}`);
    privateWrite(state,'outer-compose.json',json(model));
    compose('up','-d','--no-build','--wait','--wait-timeout','240');
    const driver=exec('docker','info','--format','{{.Driver}}');fail(driver==='overlay2','The isolated daemon did not enable overlay2; bulk copying is still blocked');
    console.log('Refreshed only the owned lab wrapper; actual nested driver is overlay2. All named volumes retained.');
  } else if(command==='start') {
    const empty=argv.length===1&&argv[0]==='--empty';
    fail(!argv.length||empty,'Only --empty is supported on start');
    const prior=compose('ps','-aq','server');if(prior)owned();
    compose('up','-d','--no-build','--wait','--wait-timeout','240');
    const info=owned();
    const hostKey=exec('cat','/etc/ssh/ssh_host_ed25519_key.pub');
    const addresses=Object.values(info.NetworkSettings.Networks).map(n=>n.IPAddress);fail(addresses.length===1,'One outer lab network required');
    const inner={...config,mode:'server',isolatedLab:true,dockerContext:'default',server:{address:addresses[0],user:'loomops',port:22,privateKeyFile:'/run/lab/installer-key',hostKey}};
    delete inner.images.worker;
    privateWrite(state,'inner-config.private.json',json(inner));
    docker('cp',path.join(state,'inner-config.private.json'),info.Id+':/run/lab/install.json');
    if(empty) {
      exec('test','!','-e','/var/lib/loomai-install/state');
      console.log('Empty isolated server ready for registry installation.');process.exit(0);
    }
    exec('node','/opt/loomai/loomai.mjs','prepare','--config','/run/lab/install.json','--state','/var/lib/loomai-install/state');
    console.log('Whole-server lab is up; next load images, then run the installer inside it.');
  } else if(command==='enable-engage') {
    fail(argv.length===4 && argv[0]==='--image' && argv[2]==='--url','Use enable-engage --image IMMUTABLE_IMAGE --url http://127.0.0.1:19882');
    fail(immutableImage(argv[1],true),'Use an immutable cached image ID or manifest reference');
    const {engageConfig,synchronizeHostEngage}=await import('./engage.mjs');
    const server=owned(),port=normalizeConfig(config).ports.engage,bindings=server.HostConfig.PortBindings?.[port+'/tcp'];
    fail(bindings?.length===1 && bindings[0].HostIp==='127.0.0.1' && bindings[0].HostPort===String(port),
      'The existing outer lab must already expose the exact Engage port on loopback; no server recreation is attempted');
    const image=JSON.parse(docker('image','inspect',argv[1]))[0];fail(immutableImage(image.Id,true),'Cached image has no immutable payload identity');
    engageConfig(config,image.Id,argv[3]);
    docker('cp',directory+'/.',server.Id+':/opt/loomai/');
    const installed=JSON.parse(exec('node','--input-type=module','-e',
      "import {configureEngage} from '/opt/loomai/lab/engage.mjs';console.log(JSON.stringify(configureEngage(process.argv[1],process.argv[2],process.argv[3])));",
      '/var/lib/loomai-install/state',image.Id,argv[3]));
    const changedHostFiles=synchronizeHostEngage(state,installed);
    docker('cp',path.join(state,'inner-config.private.json'),server.Id+':/run/lab/install.json');
    console.log(json({configured:true,configurationOnly:true,servicesStarted:false,installationId:installed.installationId,
      imageId:image.Id,url:installed.config.engageUrl,changedInnerFiles:installed.changedFiles,changedHostFiles,
      next:'Transfer the cached image, then explicitly start/reload the owned stack after the Brain workflow is stable.'}).trim());
  } else if(command==='refresh-console') {
    fail(argv.length===0,'No extra Console refresh options are accepted');
    docker('cp',directory+'/.',owned().Id+':/opt/loomai/');
    console.log(exec('node','--input-type=module','-e',"import {runtime} from '/opt/loomai/lib.mjs';const r=runtime('/var/lib/loomai-install/state');r.ownership();r.compose('up','-d','--no-build','--no-deps','--wait','--wait-timeout','120','console');console.log('Refreshed only the owned Console.');"));
  } else if(command==='registry') {
    fail(argv[0]==='--image' && argv[1] && argv.length>=2,'Use registry --image LOCAL_IMAGE [--repository runtime] [--tag local]');
    const options={image:argv[1]};for(let i=2;i<argv.length;i+=2) {
      fail(['--repository','--tag'].includes(argv[i]) && argv[i+1],'Unknown registry option');options[argv[i].slice(2)]=argv[i+1];
    }
    const {registry}=await import('./registry.mjs');await registry({state,docker,serverId:owned().Id,...options});
  } else if(command==='transfer') {
    fail(argv[0]==='--image' && argv[1] && argv.length===2,'Use transfer --image LOCAL_IMAGE');
    const id=JSON.parse(docker('image','inspect',argv[1]))[0].Id;
    await transfer({images:[id],state,docker,serverId:owned().Id});console.log('Transferred and verified one cached local image: '+id);
  } else if(command==='images') {
    fail(argv.length===0 || argv.length===1 && argv[0]==='--infrastructure-only','Only --infrastructure-only is accepted for images');
    const images=[...(argv.includes('--infrastructure-only')?[]:[config.images.backend,config.images.console]),release.images.coolify,release.images.coolifyPostgres,release.images.postgres,release.images.redis,
      ...config.profiles.map(p=>p==='engage'?config.images.engage:release.images[p])];
    for(const ref of images) {
      try{docker('image','inspect',ref);}catch{fail(ref.includes('@sha256:'),'Local application image missing');docker('pull',ref);}
    }
    const inventory=await transfer({images,state,docker,serverId:owned().Id});
    docker('cp',directory+'/.',owned().Id+':/opt/loomai/');
    exec('node','--input-type=module','-e',"import {useTransferredImages} from '/opt/loomai/lib.mjs';useTransferredImages(process.argv[1],JSON.parse(process.argv[2]));",'/var/lib/loomai-install/state',JSON.stringify(inventory));
    console.log('Transferred and checked local payload image IDs. Registry manifest pins remain recorded as source references, not fabricated on load.');
  } else if(command==='update-local-images') {
    fail(argv[0]==='--backend' && argv[1] && argv[2]==='--console' && argv[3] && argv.length===4,'Use --backend LOCAL_IMAGE --console LOCAL_IMAGE');
    const backend=JSON.parse(docker('image','inspect',argv[1]))[0].Id,consoleImage=JSON.parse(docker('image','inspect',argv[3]))[0].Id;
    // Development-only, explicit artifact replacement. Installation identity, keys and databases are untouched.
    docker('cp',directory+'/.',owned().Id+':/opt/loomai/');
    exec('node','--input-type=module','-e',"import {replaceLocalImages} from '/opt/loomai/lib.mjs';replaceLocalImages(process.argv[1],process.argv[2],process.argv[3]);",'/var/lib/loomai-install/state',backend,consoleImage);
    config.images.backend=backend;config.images.console=consoleImage;privateWrite(state,'input.json',json(config));
    const inner=JSON.parse(readFileSync(path.join(state,'inner-config.private.json'),'utf8'));inner.images.backend=backend;inner.images.console=consoleImage;
    privateWrite(state,'inner-config.private.json',json(inner));docker('cp',path.join(state,'inner-config.private.json'),owned().Id+':/run/lab/install.json');
    console.log('Updated only local application image IDs. Run images to transfer them, then run install with the fixed config inside the server.');
  } else if(command==='export-owner') {
    const credentials=JSON.parse(exec('cat','/var/lib/loomai-install/state/first-admin.private.json'));
    const receipt=JSON.parse(exec('cat','/var/lib/loomai-install/state/bootstrap-response.private.json'));
    fail(receipt.ownerUserId && receipt.customerId,'Observed bootstrap response required');
    const folder=path.join(state,'owner-browser');if(!existsSync(folder))mkdirSync(folder,{mode:0o700});
    privateWrite(folder,'first-admin.private.json',json({ownerEmail:credentials.ownerEmail,ownerPassword:credentials.ownerPassword}));
    privateWrite(folder,'bootstrap-response.private.json',json(receipt));
    console.log('Exported owner-only browser fixture and actual bootstrap response to '+folder);
  } else if(command==='run') {
    fail(argv.length>0 && !argv.some(v=>['--state','--config'].includes(v)),'Pass installer command only; state and configuration are fixed inside the lab');
    docker('cp',directory+'/.',owned().Id+':/opt/loomai/');
    const args=argv[0]==='install'?[...argv,'--config','/run/lab/install.json']:argv;
    console.log(exec('node','/opt/loomai/loomai.mjs',...args,'--state','/var/lib/loomai-install/state'));
  } else if(command==='status') {owned();console.log(compose('ps','-a'));}
  else if(command==='stop') {owned();console.log(compose('stop','--timeout','45'));}
}
