import assert from "node:assert/strict";
import { readFileSync, writeFileSync, readdirSync, statSync } from "node:fs";
import { execFileSync } from "node:child_process";

const root="verification/python-live-2", output="verification/phone-v2";
const report=JSON.parse(readFileSync(root+"/report.json"));
const example=report.cases.find(x=>x.engine==="python");
assert.equal(example.turns.length,3);assert.equal(example.turns.at(-1).readiness.fields.completed,31);
const sources=readdirSync(root+"/raw-video").filter(x=>x.endsWith(".webm"));assert.equal(sources.length,1);
const source=root+"/raw-video/"+sources[0], file="Vega-Investments-Python-AI-experience.mp4", poster="vega-python-poster.jpg";
execFileSync("/usr/local/bin/ffmpeg",["-hide_banner","-loglevel","error","-y","-i",source,
  "-c:v","libx264","-crf","18","-preset","fast","-pix_fmt","yuv420p","-an","-movflags","+faststart",output+"/"+file],{timeout:120000});
const metadata=JSON.parse(execFileSync("/usr/local/bin/ffprobe",["-v","quiet","-print_format","json","-show_format","-show_streams",output+"/"+file],{encoding:"utf8"}));
const stream=metadata.streams.find(x=>x.codec_type==="video"),duration=Number(metadata.format.duration);
execFileSync("/usr/local/bin/ffmpeg",["-hide_banner","-loglevel","error","-y","-ss","4","-i",output+"/"+file,"-frames:v","1",output+"/"+poster]);
const old=readFileSync(output+"/player.html","utf8");
const entries=JSON.parse(old.match(/const recordings = ([\s\S]*?);\s*const video/)[1]).filter(x=>x.id!=="python");
const started=statSync(source).birthtimeMs;
const timing=example.turns.map(t=>Math.max(0,Math.min(duration-1,(Date.parse(t.message.at)-started)/1000)));
const chapters=[{seconds:0,title:"Empty forms and uploaded fictional records"},{seconds:5,title:"Open the separate Python AI window"},
  {seconds:timing[0],title:"AI saves the known fields and asks for missing choices"},
  {seconds:timing[1],title:"A partial answer is saved; AI asks only for the remainder"},
  {seconds:timing[2],title:"All required fields saved; final declarations remain manual"},
  {seconds:Math.max(timing[2]+2,duration-7),title:"Return to the real saved forms and refresh"}];
const recordings=[{id:"python",title:"Python / LangGraph AI - real three-turn journey",file,poster,
  width:stream.width,height:stream.height,durationSeconds:duration,chapters},...entries];
const template=readFileSync("scripts/vega-videos-player.html","utf8");
writeFileSync(output+"/player.html",template.replace("__RECORDINGS_JSON__",JSON.stringify(recordings)));
writeFileSync(root+"/video-export.json",JSON.stringify({source,file,duration,chapters,originalSpeed:true,realModel:true},null,2));
console.log(JSON.stringify({file,width:stream.width,height:stream.height,duration,chapters}));
