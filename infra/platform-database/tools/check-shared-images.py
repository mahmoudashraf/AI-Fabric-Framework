#!/usr/bin/env python3
"""Check the reviewed releases on the XL with no network, host mounts or production settings."""
import json
from pathlib import Path
import runpy
import sys

review = runpy.run_path(str(Path(__file__).with_name("review-service-transfer.py")))
placement = review["placement"]
PROBE = r"""
import json, subprocess as sp, time, secrets, sys, socket
if socket.gethostname().split('.')[0]!='cloud-server-00000002-prod':
    raise SystemExit("Unexpected host")

def docker(*command):
    return sp.check_output(['docker', *command], text=True, stderr=sp.PIPE, timeout=20).strip()

def configuration(ref):
    if ref=='loomai-engage-web':
        return dict(PLATFORM_API_BASE_URL="https://platform.invalid",CONSOLE_FRAME_ANCESTORS="https://console.invalid")
    if ref=='mcp-execution-gateway':
        return dict(MCP_GATEWAY_INTERNAL_API_KEY=secrets.token_hex(32))
    if ref!='shopify-bridge-prod':
        raise ValueError('Unknown probe')
    fields = ['SHOPIFY_API_KEY','SHOPIFY_API_SECRET','PLATFORM_ADMIN_API_KEY','SHARED_SECRET',
              'MCP_GATEWAY_API_KEY','RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY','RUNTIME_TRUSTED_BACKEND_API_KEY','WEBHOOK_SHARED_SECRET']
    env = {'SHOPIFY_BRIDGE_'+field: secrets.token_hex(32) for field in fields}
    env.update(SHOPIFY_BRIDGE_PUBLIC_BASE_URL='https://store.invalid',
               SHOPIFY_BRIDGE_PLATFORM_BASE_URL='https://platform.invalid',
               SHOPIFY_BRIDGE_MCP_GATEWAY_BASE_URL='https://gateway.invalid')
    return env

results={}
for ref, (_,_,_,image,digest) in json.loads(sys.argv[1]).items():
    pin='ghcr.io/mahmoudashraf/'+image+'@sha256:'+digest
    if docker('image','inspect','--format','{{.Id}}',pin)!='sha256:'+digest:
        raise SystemExit('Image changed')
    env={'PORT':'8080','HOST':'0.0.0.0',**configuration(ref)}
    args=[arg for k,v in env.items() for arg in ('-e',k+'='+v)]
    cid=docker('run','--pull=never','--name','xl-release-check-'+secrets.token_hex(6),
               '-d','--rm','--network','none','--memory','768m','--cpus','1.5','--cap-drop','ALL',
               '--security-opt','no-new-privileges','--log-driver','none',*args,pin)
    try:
        d=json.loads(docker('inspect',cid))[0]
        if d['Image']!='sha256:'+digest or d['Mounts'] or d['HostConfig']['NetworkMode']!='none':
            raise SystemExit('Unexpected isolation')
        path='/health' if ref=='loomai-engage-web' else '/actuator/health'
        cmd='curl -fsS --max-time 2 "$1" >/dev/null || wget -q -T 2 -O- "$1" >/dev/null'
        results[ref]=False
        for count in range(36):
            if not sp.run(['docker','exec',cid,'sh','-ec',cmd,'sh','http://127.0.0.1:8080'+path],
                          capture_output=True, timeout=7).returncode:
                results[ref]=True
                break
            if docker("ps","-q","--no-trunc","--filter","id="+cid)!=cid:
                break
            time.sleep(0.75)
    finally:
        if docker("ps","-q","--no-trunc","--filter","id="+cid)==cid:
            docker('stop','-t','4',cid)
print(json.dumps(results))
"""

if __name__ == "__main__":
    for name, service in review["SERVICES"].items():
        result = placement["run"](placement["XL"], "python3", "-c", PROBE, json.dumps({name: service}))
        print(name, "ready offline" if result.get(name) else "check failed", flush=True)
        if result.get(name) is not True:
            sys.exit(1)
