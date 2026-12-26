import assert from "node:assert/strict";
import { mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";

const base = process.env.VEGA_VIDEO_GALLERY || "https://tcp-wants-demo-conversation.trycloudflare.com";
const file = "Vega-Investments-Python-AI-widescreen-1080p.mp4";
const root = "verification/python-widescreen-video-check";
mkdirSync(root, { recursive: true });
const range = await fetch(base + "/" + file, { headers: { Range: "bytes=0-1023" } });
assert.equal(range.status, 206); assert.ok(range.headers.get("content-range"));
await range.arrayBuffer();
const browser = await chromium.launch(), report = { at: new Date().toISOString(), rangeStatus: 206, widths: [] };
try {
  for (const width of [390, 1440]) {
    const context = await browser.newContext({ viewport: { width, height: 1000 } });
    const page = await context.newPage(), errors = [];
    page.on("pageerror", error => errors.push(error.message));
    await page.goto(base + "/player.html?video=python-wide");
    const video = page.locator("video");
    const pixels = await video.evaluate(async element => {
      if (element.readyState < 1) await new Promise((resolve, reject) => {
        element.addEventListener("loadedmetadata", resolve, { once: true });
        element.addEventListener("error", reject, { once: true });
      });
      element.muted = true; await element.play(); element.pause();
      const seek = new Promise(resolve => element.addEventListener("seeked", resolve, { once: true }));
      element.currentTime = Math.min(70, element.duration / 2); await seek;
      const canvas = document.createElement("canvas"); canvas.width = 40; canvas.height = 30;
      const ctx = canvas.getContext("2d"); ctx.drawImage(element, 0, 0, 40, 30);
      const rgb = [...ctx.getImageData(0, 0, 40, 30).data].filter((_, index) => index % 4 !== 3);
      return { width: element.videoWidth, height: element.videoHeight, duration: element.duration,
        nonblack: rgb.filter(value => value > 30).length, shades: new Set(rgb).size };
    });
    assert.equal(pixels.width, 1920); assert.equal(pixels.height, 1080);
    assert.ok(pixels.duration > 90 && pixels.duration < 1200);
    assert.ok(pixels.nonblack > 1500 && pixels.shades > 20);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
    assert.equal(await page.locator("#python-wide-tab").getAttribute("aria-selected"), "true");
    await page.locator("#chapters button").last().click();
    await page.waitForFunction(() => document.querySelector("video").currentTime > document.querySelector("video").duration - 20);
    await page.screenshot({ path: `${root}/player-${width}.png` });
    await page.locator("#python-tab").click();
    assert.equal(await page.locator("#python-tab").getAttribute("aria-selected"), "true");
    assert.ok((await video.getAttribute("src")).endsWith("Python-AI-experience.mp4"));
    assert.deepEqual(errors, []); report.widths.push({ viewportWidth: width, ...pixels, passed: true });
    await context.close();
  }
} finally {
  await browser.close(); writeFileSync(root + "/report.json", JSON.stringify(report, null, 2));
}
console.log(JSON.stringify(report));
