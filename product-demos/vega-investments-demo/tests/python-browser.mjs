import assert from "node:assert/strict";
import { mkdirSync } from "node:fs";
import { chromium } from "playwright";
import { fixture } from "./helpers.mjs";
import { resolve } from "node:path";

const output="verification/python-window-local";mkdirSync(output,{recursive:true});
const f=await fixture({staticRoot:resolve("dist")}),browser=await chromium.launch();
try {
  for(const width of [1500,390]) {
    const context=await browser.newContext({viewport:{width,height:width===390?844:1050}});
    const errors=[];const page=await context.newPage();page.on("pageerror",e=>errors.push(e.message));
    await page.goto(f.base);
    await page.getByRole("heading",{name:"Corporate investor application"}).waitFor();
    const before=await context.request.get(f.base+"/api/workspace");
    const initial=await before.json();
    await page.getByRole("button",{name:"Try Python AI",exact:true}).click();
    await page.getByRole("dialog",{name:"Your Python AI experience"}).waitFor();
    assert.equal(await page.getByRole("textbox",{name:"Message Python assistant",exact:true}).isDisabled(),true);
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false);
    const panel=await page.locator(".python-panel").boundingBox();
    assert.ok(panel.x>=0&&panel.width<=width);
    await page.screenshot({path:`${output}/${width}-python-window.png`,fullPage:false});
    await page.getByRole("button",{name:"Close Python experience",exact:true}).click();
    await page.getByRole("button",{name:"Activate AI experience",exact:true}).click();
    await page.getByRole("textbox",{name:"Message your application assistant",exact:true}).waitFor();
    await page.getByRole("button",{name:"Try Python AI",exact:true}).click();
    await page.getByRole("button",{name:"Back to saved forms",exact:true}).click();
    await page.getByLabel(/Legal company name/).waitFor({state:"visible",timeout:3000});
    const after=await (await context.request.get(f.base+"/api/workspace")).json();
    assert.equal(after.application.revision,initial.application.revision);
    assert.equal(after.messages.length,0);assert.equal(after.python.messages.length,0);
    assert.deepEqual(errors,[]);await context.close();
  }
}finally{await browser.close();await f.close();}
console.log("Python window desktop/mobile and existing Brain navigation passed");
