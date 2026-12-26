import {existsSync,readFileSync} from 'node:fs';
import path from 'node:path';
import {fail,json,privateWrite,readEnv} from './lib.mjs';
import {request,platformBase} from './provisioner.mjs';
import {verifyIngress} from './ingress.mjs';

export async function verify(rt,{infrastructureOnly=false,login=true}={}) {
  const checks=[];const model=JSON.parse(rt.compose('config','--format','json'));
  for(const service of Object.keys(model.services).filter(s=>!infrastructureOnly||!['api','console','engage'].includes(s))) {
    const observed=rt.container(service);
    fail(observed.State.Running && (!observed.State.Health || observed.State.Health.Status==='healthy'),`${service} is not running and healthy`);
    fail(!observed.Mounts.some(m=>m.Destination==='/var/run/docker.sock'),'Host Docker socket exposed');
    fail(observed.HostConfig.Memory>0,`${service} is missing a memory limit`);
    for(const bindings of Object.values(observed.NetworkSettings.Ports)) for(const binding of bindings??[])
      fail(binding.HostIp===(rt.config.isolatedLab?'0.0.0.0':'127.0.0.1'),`${service} has unexpected published binding`);
    checks.push(service+'-container');
  }
  const controller=await request(rt,`http://127.0.0.1:${rt.config.ports.coolify}`,'/api/health');
  fail(controller.response.ok,'Controller HTTP health failed'); checks.push('coolify-http');
  if(!infrastructureOnly) {
    const summary=(await request(rt,platformBase(rt),'/api/platform/installation')).value;
    fail(summary.mode==='SELF_HOSTED' && summary.customerIdentityProvider==='LOCAL','Independent installation identity API is missing');checks.push('self-hosted-identity');
    const ui=await fetch(`http://127.0.0.1:${rt.config.ports.console}/runtime-config.js`,{redirect:'error',signal:AbortSignal.timeout(10000)});
    fail(ui.ok && (await ui.text()).includes(JSON.stringify(rt.config.apiUrl)),'Console runtime API address is not local installation URL');checks.push('console-runtime-api');
    if(existsSync(path.join(rt.state,'bootstrap-response.private.json'))) {
      fail(summary.setupRequired===false,'Bootstrap setup unexpectedly reopened');
      // Bootstrap passwords may have been rotated by the operator before maintenance.
      const credentials=JSON.parse(readFileSync(path.join(rt.state,'first-admin.private.json'),'utf8'));
      for(const [email,password,role] of login?[[credentials.email,credentials.password,'PLATFORM_ADMIN'],[credentials.ownerEmail,credentials.ownerPassword,'CUSTOMER_ADMIN']]:[]) {
        const login=await request(rt,platformBase(rt),'/api/platform/auth/login',{method:'POST',body:{email,password}});
        fail(login.value.authenticated && login.value.role===role,'Local account authentication or role isolation failed');
        fail(login.response.headers.get('set-cookie')?.includes('HttpOnly'),'Session cookie must be HTTP-only');
        checks.push('local-'+role.toLowerCase()+'-login');
        await request(rt,platformBase(rt),'/api/platform/auth/logout',{method:'POST',headers:{Cookie:login.response.headers.get('set-cookie').split(';')[0]}});
      }
    }
  }
  if(!infrastructureOnly && await verifyIngress(rt))checks.push('native-core-proxy-http');
  // Optional dependencies are not document workflow or tenant-isolation proof.
  if(rt.config.profiles.includes('vector')) {
    const env=readEnv(path.join(rt.state,'vector.env'));
    await request(rt,`http://127.0.0.1:${rt.config.ports.vector}`,'/collections',{headers:{'api-key':env.QDRANT__SERVICE__API_KEY}});checks.push('qdrant-authenticated-http');
  }
  const report={observedAt:new Date().toISOString(),kind:rt.config.isolatedLab?'single-server-dind-local':rt.config.mode,checks,
    platformBootstrapObserved:existsSync(path.join(rt.state,'bootstrap-response.private.json')),
    platformRegistrationObserved:existsSync(path.join(rt.state,'registration-response.private.json')),
    realBrainChatTested:false,documentWorkflowTested:false,objectStorageQualified:false,publicDnsTlsTested:false,
    vmBootAndFirewallTested:false,backupRestoreTested:false,productionChanged:false};
  privateWrite(rt.state,'qualification.private.json',json(report));console.log(json(report).trim());
}
