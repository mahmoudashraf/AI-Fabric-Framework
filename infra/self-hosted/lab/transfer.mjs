import {spawn} from 'node:child_process';
import {statfsSync} from 'node:fs';
import {fail,json,privateWrite} from '../lib.mjs';

export async function transfer({images,state,docker,serverId}) {
  const records=images.map(reference=>({reference,...JSON.parse(docker('image','inspect',reference))[0]}));
  const required=Math.max(2*1024**3,records.reduce((sum,r)=>sum+r.Size,0)*2);
  const disk=statfsSync(state);const free=disk.bavail*disk.bsize;
  fail(free>required,`Host disk headroom insufficient: ${Math.floor(free/1024**2)} MiB available, ${Math.ceil(required/1024**2)} MiB required. No transfer started.`);
  const driver=docker('exec',serverId,'docker','info','--format','{{.Driver}}');
  fail(driver==='overlay2','Whole-server image transfer requires its observed overlay2 driver; vfs bulk import is disabled');
  const inventory=[];
  // One image per stream bounds the nested daemon's temporary tar footprint.
  for(const record of records) {
    let present;
    try {present=JSON.parse(docker('exec',serverId,'docker','image','inspect',record.Id))[0];}catch{}
    if(present?.Id===record.Id) {
      inventory.push({reference:record.reference,id:record.Id});continue;
    }
    const source=spawn('docker',['--context','desktop-linux','image','save',record.reference]);
    const sink=spawn('docker',['--context','desktop-linux','exec','-i',serverId,'docker','image','load']);
    let log='';for(const stream of [source.stderr,sink.stderr,sink.stdout])stream.on('data',chunk=>{log=(log+chunk).slice(-128*1024);});
    source.stdout.pipe(sink.stdin);sink.stdin.on('error',()=>{});
    const completions=[source,sink].map(child=>new Promise((resolve,reject)=>{child.on('error',reject);child.on('close',resolve);}));
    sink.on('close',code=>{if(code!==0)source.kill('SIGTERM');});
    const codes=await Promise.all(completions);
    privateWrite(state,'image-load.private.log',log);fail(codes.every(c=>c===0),'Image transfer failed; private diagnostics retained. No further image was copied.');
    const nested=JSON.parse(docker('exec',serverId,'docker','image','inspect',record.Id))[0];
    fail(nested.Id===record.Id,'Transferred image ID does not match the local artifact');
    inventory.push({reference:record.reference,id:record.Id});
    privateWrite(state,'image-inventory.private.json',json(inventory));
  }
  privateWrite(state,'image-inventory.private.json',json(inventory));
  return inventory;
}
