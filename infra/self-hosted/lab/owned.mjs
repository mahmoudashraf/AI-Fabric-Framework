import {existsSync,lstatSync,readFileSync} from 'node:fs';
import path from 'node:path';
import {fail,run,safeState} from '../lib.mjs';

export function ownedLab(stateInput) {
  const state=safeState(stateInput);
  fail(existsSync(state) && (lstatSync(state).mode&0o077)===0,'Owned private lab state is required');
  const read=name=>{
    const file=path.join(state,name),entry=lstatSync(file);
    fail(entry.isFile()&&!entry.isSymbolicLink()&&(entry.mode&0o077)===0,'Lab metadata must be private regular files');
    return JSON.parse(readFileSync(file,'utf8'));
  };
  const owner=read('outer-identity.json'),config=read('input.json');
  fail(config.mode==='lab' && owner.project===config.project+'-server-lab','Whole-server lab identity mismatch');
  const docker=(...args)=>run('docker',['--context','desktop-linux',...args],{state});
  const context=JSON.parse(docker('context','inspect','desktop-linux'))[0];
  fail(context.Endpoints.docker.Host.startsWith('unix://'),'A local Docker Desktop socket is required');
  const ids=docker('ps','-aq','--filter','label=com.docker.compose.project='+owner.project,'--filter','label=com.docker.compose.service=server').split('\n').filter(Boolean);
  fail(ids.length===1,'One existing owned lab server is required');
  const server=JSON.parse(docker('inspect',ids[0]))[0];
  fail(server.State.Running && server.Config.Labels?.['loomai.installation']===owner.installationId
    && server.Config.Env?.includes('LOOMAI_ISOLATED_LAB=true') && server.HostConfig.Privileged===true
    && !server.Mounts.some(m=>m.Destination==='/var/run/docker.sock'),'Outer server ownership or isolation mismatch');
  return {state,owner,config,docker,server,exec:(...args)=>docker('exec','-i',server.Id,...args)};
}
