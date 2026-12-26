import assert from 'node:assert/strict';
import {existsSync,readFileSync,writeFileSync} from 'node:fs';
import path from 'node:path';

export async function verify({privateDir,compose,exec,run,container,context}){
  const controller=container('coolify'), worker=container('worker');
  for(const id of [controller,worker]){
    const info=JSON.parse(run('docker',['--context',context,'inspect',id]))[0];
    assert.equal(info.Config.Labels['com.docker.compose.project'],'loomai-host-lab');
    assert(!info.Mounts.some(m=>m.Destination==='/var/run/docker.sock'),'Laptop Docker socket must not be mounted');
    if(id===controller){
      const bindings=info.NetworkSettings.Ports['8080/tcp'];
      assert.equal(bindings?.length,1);
      assert.equal(bindings[0].HostIp,'127.0.0.1');
      assert.equal(bindings[0].HostPort,'18800');
    }
  }
  const tokenFile=path.join(privateDir,'api-token.private.json');
  let token;
  if(existsSync(tokenFile))token=JSON.parse(readFileSync(tokenFile,'utf8')).token;
  else{
    const raw=exec('coolify',['php','artisan','tinker','--execute',String.raw`
      $u=App\Models\User::where('email','host-lab@localhost.test')->firstOrFail();
      $settings=App\Models\InstanceSettings::firstOrFail();
      $settings->is_api_enabled=true; $settings->save();
      session(['currentTeam'=>$u->teams()->firstOrFail()]);
      $t=$u->createToken('loomai-host-lab',['*']);
      $t->accessToken->forceFill(['team_id'=>$u->teams()->firstOrFail()->id])->save();
      echo json_encode(['token'=>$t->plainTextToken]);
    `],{quiet:true});
    token=JSON.parse(raw).token;
    writeFileSync(tokenFile,JSON.stringify({token}),{mode:0o600,flag:'wx'});
  }
  const api=async(method,resource,body)=>{
    assert(/^\/[a-zA-Z0-9/_?=&.-]+$/.test(resource));
    const response=await fetch('http://127.0.0.1:18800/api/v1'+resource,{
      method,redirect:'error',signal:AbortSignal.timeout(60000),
      headers:{Authorization:'Bearer '+token,Accept:'application/json','Content-Type':'application/json'},
      ...(body===undefined?{}:{body:JSON.stringify(body)}),
    });
    const raw=await response.text();
    let value;try{value=JSON.parse(raw);}catch{value=resource==='/version'?raw.trim():{message:'Non-JSON response'};}
    if(!response.ok){
      const safe={method,resource,status:response.status,message:value.message,fields:Object.keys(value.errors??{})};
      if(resource==='/servers')safe.roleErrors=value.errors?.server_role;
      throw Error('LOCAL_COOLIFY_API:'+JSON.stringify(safe));
    }
    return value;
  };
  const version=await api('GET','/version');
  console.log(JSON.stringify({check:'real-coolify-api',version}));
  const keyName='LoomAI isolated lab worker';
  const keys=await api('GET','/security/keys');
  let key=keys.find(k=>k.name===keyName);
  if(!key)key=await api('POST','/security/keys',{name:keyName,private_key:readFileSync(path.join(privateDir,'worker-key'),'utf8')});
  const workerInfo=JSON.parse(run('docker',['--context',context,'inspect',worker]))[0];
  const addresses=Object.values(workerInfo.NetworkSettings.Networks).map(n=>n.IPAddress);
  assert.equal(addresses.length,1);
  const hostKey=exec('worker',['cat','/etc/ssh/ssh_host_ed25519_key.pub']);
  const servers=await api('GET','/servers');
  let server=servers.find(s=>s.name==='loomai-host-lab-worker');
  if(server)assert.equal(server.ip,addresses[0],'Existing lab server must match worker address');
  else server=await api('POST','/servers',{
    name:'loomai-host-lab-worker',ip:addresses[0],port:22,user:'loomops',
    private_key_uuid:key.uuid,server_role:'both',instant_validate:false,ssh_host_key:hostKey,
  });
  await api('POST',`/servers/${server.uuid}/validate`,{install:false});
  let detail;
  const deadline=Date.now()+180000;
  for(;;){
    detail=await api('GET',`/servers/${server.uuid}`);
    if(detail.settings?.is_reachable&&detail.settings?.is_usable)break;
    if(Date.now()>deadline){
      writeFileSync(path.join(privateDir,'server-validation.private.json'),JSON.stringify(detail,null,2),{mode:0o600});
      throw Error('LOCAL_SERVER_VALIDATION_NOT_READY; details retained privately');
    }
    await new Promise(resolve=>setTimeout(resolve,3000));
  }
  console.log(JSON.stringify({check:'worker-ssh-and-docker-validation',result:'passed',serverUuid:server.uuid}));
  const destinations=await api('GET',`/servers/${server.uuid}/destinations`);
  const values=Array.isArray(destinations)?destinations:destinations.destinations;
  assert(values?.length,'Native destination required');
  const destination=values.find(d=>d.network==='coolify')??values[0];
  assert(destination.uuid,'Destination identity required');
  const projects=await api('GET','/projects');
  let project=projects.find(p=>p.name==='LoomAI host lab');
  if(!project)project=await api('POST','/projects',{name:'LoomAI host lab',description:'Isolated deployment-host qualification'});
  const environments=await api('GET',`/projects/${project.uuid}/environments`);
  const environment=(Array.isArray(environments)?environments:environments.environments).find(e=>e.name==='production');
  assert(environment,'Native project environment required');
  const target={id:'dtp-coolify-local-host-lab',name:'Local deployment-host qualification',providerType:'COOLIFY',
    environmentName:'production',active:false,credentialRefId:'LOCAL_LAB_ONLY',
    providerConfig:{baseUrl:'http://127.0.0.1:18800',projectUuid:project.uuid,environmentName:environment.name,
      environmentUuid:environment.uuid,serverUuid:server.uuid,destinationUuid:destination.uuid,
      apiVersionPinned:'4.7.9',forceHttps:false,autogenerateDomain:false},
    resourceDefaults:{runtimeLimitsMemory:'1g',connectorLimitsMemory:'768m',customerProjectGroupingEnabled:true}};
  writeFileSync(path.join(privateDir,'target-profile.private.json'),JSON.stringify(target,null,2),{mode:0o600});
  console.log(JSON.stringify({check:'native-destination-and-target-manifest',result:'passed',destinationUuid:destination.uuid}));
  // The remaining deployment probe deliberately uses a public, non-AI image and no customer data.
  const apps=await api('GET','/applications');
  let app=apps.find(a=>a.name==='loomai-host-lab-smoke');
  if(!app)app=await api('POST','/applications/dockerimage',{
    project_uuid:project.uuid,server_uuid:server.uuid,environment_name:environment.name,
    environment_uuid:environment.uuid,destination_uuid:destination.uuid,
    name:'loomai-host-lab-smoke',docker_registry_image_name:'nginx',docker_registry_image_tag:'1.27-alpine',
    ports_exposes:'80',limits_memory:'64M',limits_cpus:'0.5',instant_deploy:false,
    is_auto_deploy_enabled:false,is_force_https_enabled:false,
    domains:'http://host-lab.localhost',health_check_enabled:true,health_check_path:'/',health_check_port:'80',
  });
  writeFileSync(path.join(privateDir,'resources.private.json'),JSON.stringify({serverUuid:server.uuid,
    destinationUuid:destination.uuid,projectUuid:project.uuid,environmentUuid:environment.uuid,appUuid:app.uuid},null,2),{mode:0o600});
  console.log(JSON.stringify({check:'application-created-on-selected-worker',result:'passed',appUuid:app.uuid}));
  const currentApp=await api('GET','/applications/'+app.uuid);
  const dispatch=currentApp.status==='running:healthy'?{}:await api('POST','/deploy?uuid='+app.uuid+'&force=false');
  const jobId=dispatch.deployments?.[0]?.deployment_uuid;
  const appDeadline=Date.now()+240000;
  for(;;){
    const observed=await api('GET','/applications/'+app.uuid);
    if(observed.status==='running:healthy')break;
    if(jobId){
      const job=await api('GET','/deployments/'+jobId);
      if(['failed','cancelled'].includes(job.status)){
        writeFileSync(path.join(privateDir,'failed-deployment.private.json'),JSON.stringify(job,null,2),{mode:0o600});
        throw Error('LOCAL_DEPLOYMENT_FAILED; actual native job retained privately');
      }
    }
    if(Date.now()>appDeadline)throw Error('LOCAL_APP_DEPLOYMENT_NOT_HEALTHY');
    await new Promise(resolve=>setTimeout(resolve,4000));
  }
  const nestedIds=exec('worker',['docker','ps','-q','--filter','name='+app.uuid]).split('\n').filter(Boolean);
  assert.equal(nestedIds.length,1,'One exact lab application container required');
  const nested=JSON.parse(exec('worker',['docker','inspect',nestedIds[0]]));
  assert(nested[0].Name.startsWith('/'+app.uuid+'-')||nested[0].Name==='/'+app.uuid);
  assert.equal(nested[0].HostConfig.Memory,64*1024*1024);
  console.log(JSON.stringify({check:'real-worker-image-deployment-and-memory-limit',result:'passed'}));

  const sshPolicy=exec('worker',['/usr/sbin/sshd','-T']);
  assert(sshPolicy.split('\n').includes('passwordauthentication no'));
  assert(sshPolicy.split('\n').includes('permitrootlogin no'));
  const planAgain=JSON.parse(exec('worker',['python3','/usr/local/lib/loomai/host_baseline.py','render','--config','/run/lab/host.json','--root','/']));
  assert.deepEqual(planAgain.rendered,[]);
  console.log(JSON.stringify({check:'hardened-ssh-and-idempotent-baseline',result:'passed'}));

  const pausedName='loomai-lab-intentionally-paused';
  const existingPause=exec('worker',['docker','ps','-aq','--filter','name=^/'+pausedName+'$']);
  if(!existingPause)exec('worker',['docker','create','--name',pausedName,'--label','loomai.host-lab=true','--restart=no','nginx:1.27-alpine']);
  exec('worker',['docker','update','--restart=unless-stopped',nestedIds[0]]);
  const keyBefore=exec('worker',['cat','/etc/ssh/ssh_host_ed25519_key.pub']);
  run('docker',['--context',context,'restart','--time','30',worker]);
  const restartDeadline=Date.now()+90000;
  for(;;){
    const state=JSON.parse(run('docker',['--context',context,'inspect',worker]))[0].State;
    if(state.Health?.Status==='healthy')break;
    if(Date.now()>restartDeadline)throw Error('LOCAL_WORKER_RESTART_NOT_HEALTHY');
    await new Promise(resolve=>setTimeout(resolve,2000));
  }
  assert.equal(exec('worker',['cat','/etc/ssh/ssh_host_ed25519_key.pub']),keyBefore);
  const paused=JSON.parse(exec('worker',['docker','inspect',pausedName]))[0];
  assert.equal(paused.State.Running,false);
  assert.equal(paused.HostConfig.RestartPolicy.Name,'no');
  const resumed=JSON.parse(exec('worker',['docker','inspect',nestedIds[0]]))[0];
  assert.equal(resumed.State.Running,true);
  assert.equal(resumed.HostConfig.Memory,64*1024*1024);
  const http=exec('coolify',['curl','--fail','--silent','--show-error','--retry','8','--retry-delay','2',
    '--retry-all-errors','--max-time','5','--header','Host: host-lab.localhost','http://'+addresses[0]+'/']);
  assert(http.includes('Welcome to nginx!'));
  console.log(JSON.stringify({check:'worker-restart-proxy-http-and-paused-container-policy',result:'passed'}));
  const report={observedAt:new Date().toISOString(),kind:'local-docker-lab',coolifyVersion:version,
    dockerVersion:exec('worker',['docker','version','--format','{{.Server.Version}}']),
    ubuntuVersion:exec('worker',['sh','-c','. /etc/os-release; printf "%s" "$VERSION_ID"']),
    checks:['real-coolify-api','worker-ssh-validation','native-destination',
      'image-deployment','memory-limit-enforced','ssh-password-and-root-disabled',
      'baseline-idempotence','worker-restart','stable-ssh-host-key','paused-container-not-started','proxy-http'],
    realBrainChatTested:false,publicDnsTlsTested:false,systemdBootAndFirewallTested:false,
    productionChanged:false,serverUuid:server.uuid,destinationUuid:destination.uuid,appUuid:app.uuid};
  writeFileSync(path.join(privateDir,'qualification.json'),JSON.stringify(report,null,2)+'\n',{mode:0o600});
  console.log(JSON.stringify({check:'qualification-report',result:'saved-private',checks:report.checks.length}));
}
