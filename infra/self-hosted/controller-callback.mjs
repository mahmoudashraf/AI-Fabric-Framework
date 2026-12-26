import {isIP} from 'node:net';
import {fail} from './lib.mjs';

export function privateControllerUrl(config,server,installationId) {
  if(config.mode!=='server'||config.isolatedLab!==true)return null;
  fail(server.name==='loomai-'+installationId&&server.ip===config.server.address&&typeof server.uuid==='string'
    &&/^[a-zA-Z0-9_-]+$/.test(server.uuid),'Controller callback must belong to the exact registered installation server');
  const address=server.ip,octets=address.split('.').map(Number);
  fail(isIP(address)===4&&(octets[0]===10||octets[0]===172&&octets[1]>=16&&octets[1]<=31||octets[0]===192&&octets[1]===168),
    'The whole-server callback requires its explicit private IPv4 address, never loopback or an autodetected WAN address');
  fail(Number.isInteger(config.ports.coolify)&&config.ports.coolify>=1024&&config.ports.coolify<=65535,'Invalid private controller port');
  return 'http://'+address+':'+config.ports.coolify;
}

export async function bindControllerCallback({config,installationId,server,api}) {
  const callbackUrl=privateControllerUrl(config,server,installationId);
  if(!callbackUrl)return {changed:false,saved:false,heartbeatVerified:false,reason:'production-private-controller-callback-policy-pending'};
  const resource='/servers/'+server.uuid+'/sentinel',previous=await api('GET',resource);
  fail(Object.hasOwn(previous,'sentinel_custom_url'),'Native credential cannot observe the Sentinel callback setting');
  const changed=previous.sentinel_custom_url!==callbackUrl;
  if(changed)await api('PATCH',resource,{sentinel_custom_url:callbackUrl});
  const observed=changed?await api('GET',resource):previous;
  fail(observed.sentinel_custom_url===callbackUrl,'Coolify did not persist the exact private controller callback');
  return {serverUuid:server.uuid,callbackUrl,changed,saved:true,heartbeatVerified:false,
    sentinelRestart:changed&&previous.is_sentinel_enabled?'NATIVE_MODEL_HOOK_REQUESTED':'NOT_REQUESTED',
    heartbeat:'NOT_INFERRED_FROM_SETTINGS_SAVE'};
}
