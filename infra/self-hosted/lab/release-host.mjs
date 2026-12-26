import {readFileSync} from 'node:fs';
import path from 'node:path';
import {directory,fail,json,privateWrite,run,safeState} from '../lib.mjs';

const state=safeState(process.argv[2]);
const config=JSON.parse(readFileSync(path.join(directory,'install.example.json')));
config.project='loomai-release-proof';
config.profiles=['engage'];
config.ports.engage=19882;
const image=name=>run('docker',['--context','desktop-linux','image','inspect','--format','{{.Id}}',name]);
for(const name of ['backend','console','engage'])config.images[name]=image('loomai-self-hosted-'+name+':local');
config.images.worker=image('loomai-host-lab-worker:latest');
const file=path.basename(state)+'.fixture.json';
fail(!run('docker',['--context','desktop-linux','ps','-q','--filter','label=loomai.package=self-hosted-single-server-lab']),'Stop other local server labs before testing');
privateWrite(path.dirname(state),file,json(config));
const lab=(...args)=>console.log(run(process.execPath,['lab/lab.mjs',...args,'--state',state]));
lab('prepare','--config',path.join(path.dirname(state),file));
lab('start','--empty');
