import {spawn} from 'node:child_process';
import {createServer} from 'node:http';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {fail} from '../lib.mjs';
import {ownedLab} from './owned.mjs';
import {connectTarget} from './tls-policy.mjs';

const relayCode="const net=require('node:net');const s=net.connect({host:'127.0.0.1',port:Number(process.argv[1])});s.setTimeout(60000,()=>s.destroy());s.on('connect',()=>{process.stderr.write('READY\\n');process.stdin.pipe(s);s.pipe(process.stdout);});s.on('error',()=>process.exit(1));s.on('close',()=>process.exit());process.stdin.on('end',()=>s.end());";

export function dockerTunnel(serverId,port) {
  fail(/^[a-f0-9]{64}$/.test(serverId) && Number.isInteger(port),'Fixed owned server and validated port required');
  const env={...process.env};delete env.DOCKER_HOST;delete env.DOCKER_CONTEXT;
  const child=spawn('docker',['--context','desktop-linux','exec','-i',serverId,'node','-e',relayCode,String(port)],{env,stdio:['pipe','pipe','pipe']});
  const close=()=>{child.stdin.destroy();child.stdout.destroy();child.kill();};
  const ready=new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>{close();reject(Error('Owned server tunnel timed out'));},10000);
    const done=error=>{clearTimeout(timer);child.stderr.removeListener('data',onData);error?reject(error):resolve();};
    let message='';
    const onData=data=>{message+=data.toString();if(message==='READY\n')done();else if(message.length>1024)done(Error('Unexpected relay response'));};
    child.stderr.on('data',onData);child.once('error',done);child.once('exit',()=>done(Error('Owned server relay ended')));
  });
  // Broken browser connections must not become unhandled EPIPE errors.
  child.stdin.on('error',()=>close());child.stdout.on('error',()=>close());
  return {input:child.stdin,output:child.stdout,ready,close};
}

export function connectProxy(policy,openTunnel) {
  const sockets=new Set();
  const server=createServer({maxHeaderSize:8192},(_request,response)=>{response.writeHead(405,{'Connection':'close'});response.end();});
  server.headersTimeout=10000;server.requestTimeout=10000;server.maxHeadersCount=30;
  server.on('clientError',(_error,socket)=>socket.destroy());
  server.on('connect',async(request,socket,head)=>{
    let tunnel;
    socket.once('error',()=>socket.destroy());
    try {
      const target=connectTarget(request.url,policy);
      fail(sockets.size<16,'Too many lab browser tunnels');
      sockets.add(socket);socket.setTimeout(60000,()=>socket.destroy());
      socket.once('close',()=>{sockets.delete(socket);tunnel?.close();});
      tunnel=openTunnel(target.port);await tunnel.ready;
      if(socket.destroyed){tunnel.close();return;}
      socket.write('HTTP/1.1 200 Connection Established\r\n\r\n');
      if(head.length)tunnel.input.write(head);
      socket.pipe(tunnel.input);tunnel.output.pipe(socket);
      tunnel.output.once('end',()=>socket.end());
    } catch {
      tunnel?.close();sockets.delete(socket);
      if(!socket.destroyed)socket.end('HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n');
    }
  });
  return {server,stop:()=>{for(const socket of sockets)socket.destroy();server.close();}};
}

export async function main(argv=process.argv.slice(2)) {
  fail(argv.length===2 && argv[0]==='--state' && path.isAbsolute(argv[1]),'Use tunnel.mjs --state /absolute/private/lab');
  const lab=ownedLab(argv[1]);
  const record=JSON.parse(lab.exec('cat','/var/lib/loomai-install/state/lab-tls.private.json'));
  fail(record.configured===true && record.outerInstallationId===lab.owner.installationId,'Prepare TLS for this owned server first');
  const proxy=connectProxy({suffix:record.suffix,ports:lab.config.ports},port=>dockerTunnel(lab.server.Id,port));
  await new Promise((resolve,reject)=>{proxy.server.once('error',reject);proxy.server.listen(19890,'127.0.0.1',resolve);});
  process.once('SIGINT',()=>proxy.stop());process.once('SIGTERM',()=>proxy.stop());
  console.log('Owned lab CONNECT proxy listening on 127.0.0.1:19890; no DNS forwarding or TLS interception.');
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href)main().catch(error=>{console.error(error.message);process.exitCode=1;});
