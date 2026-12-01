import assert from "node:assert/strict";
import { chromium } from "playwright";
import { mkdirSync, writeFileSync } from "node:fs";

const base="https://tcp-wants-demo-conversation.trycloudflare.com";
const file="Vega-Investments-Python-AI-experience.mp4",root="verification/python-video-check";
mkdirSync(root,{recursive:true});
const range=await fetch(base+"/"+file,{headers:{Range:"bytes=0-1023"}});
assert.equal(range.status,206);assert.ok(range.headers.get("content-range"));
const browser=await chromium.launch(),report={at:new Date().toISOString(),rangeStatus:206,widths:[]};
try{for(const width of[390,1280]){
 const context=await browser.newContext({viewport:{width,height:1000}}),page=await context.newPage(),errors=[];
 page.on("pageerror",e=>errors.push(e.message));
 await page.goto(base+"/player.html?video=python");
 const video=page.locator("video");await video.evaluate(async v=>{
   if(v.readyState<1)await new Promise((resolve,reject)=>{v.addEventListener("loadedmetadata",resolve,{once:true});v.addEventListener("error",reject,{once:true});});
   v.muted=true;await v.play();v.pause();v.currentTime=30;
   await new Promise(resolve=>v.addEventListener("seeked",resolve,{once:true}));
 });
 const pixels=await video.evaluate(v=>{const c=document.createElement("canvas");c.width=30;c.height=30;c.getContext("2d").drawImage(v,0,0,30,30);const d=c.getContext("2d").getImageData(0,0,30,30).data;const rgb=[...d].filter((x,i)=>i%4!==3);return{width:v.videoWidth,height:v.videoHeight,duration:v.duration,nonblack:rgb.filter(x=>x>30).length,shades:new Set(rgb).size};});
 assert.equal(pixels.width,390);assert.equal(pixels.height,844);assert.ok(pixels.duration>45&&pixels.duration<120);assert.ok(pixels.nonblack>1000&&pixels.shades>10);
 assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false);assert.deepEqual(errors,[]);
 await page.screenshot({path:`${root}/player-${width}.png`,fullPage:false});report.widths.push({viewportWidth:width,...pixels,passed:true});
 await context.close();
}}finally{await browser.close();writeFileSync(root+"/report.json",JSON.stringify(report,null,2));}
console.log(JSON.stringify(report));
