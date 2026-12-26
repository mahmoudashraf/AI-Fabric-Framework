import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { chromium } from "playwright";

const root = resolve(process.env.VEGA_RECORD_OUTPUT || "verification/python-widescreen-20261201");
const output = resolve("verification/phone-v2");
const report = JSON.parse(readFileSync(resolve(root, "live-report.json")));
assert.equal(report.passed, true);
assert.equal(report.goals.length, 3);
assert.equal(report.goals.at(-1).readiness.fields.completed, 31);
assert.equal(report.viewport.width, 1920);
assert.equal(report.viewport.height, 1008);
const metadata = file => JSON.parse(execFileSync("/usr/local/bin/ffprobe", [
  "-v", "quiet", "-print_format", "json", "-show_format", "-show_streams", file,
], { encoding: "utf8" }));
const duration = Number(metadata(report.rawVideo).format.duration) - report.trimStartSeconds;
const chapters = report.chapters.map(chapter => ({
  seconds: Math.max(0, chapter.seconds - report.trimStartSeconds), title: chapter.title,
}));
assert.ok(duration > 90 && duration < 1200);
mkdirSync(resolve(root, "captions"), { recursive: true });
const browser = await chromium.launch();
const inputs = [], filters = ["[0:v]pad=1920:1080:0:0:color=0x102c27[base]"];
try {
  const page = await browser.newPage({ viewport: { width: 1920, height: 72 }, deviceScaleFactor: 1 });
  await page.setContent('<style>html,body{margin:0;width:1920px;height:72px;background:#102c27;color:#fff;font:500 23px/1.4 Arial,sans-serif}body{display:flex;align-items:center;justify-content:center;box-sizing:border-box;padding:8px 38px;text-align:center}p{margin:0}</style><p></p>');
  for (const [index, chapter] of chapters.entries()) {
    await page.locator("p").evaluate((element, title) => { element.textContent = title; }, chapter.title);
    const file = resolve(root, `captions/chapter-${index}.png`);
    await page.screenshot({ path: file });
    inputs.push("-loop", "1", "-i", file);
    const previous = index === 0 ? "base" : `c${index - 1}`;
    const end = chapters[index + 1]?.seconds ?? duration;
    filters.push(`[${previous}][${index + 1}:v]overlay=0:1008:enable='gte(t,${chapter.seconds})*lt(t,${end})'[c${index}]`);
  }
} finally { await browser.close(); }
const file = "Vega-Investments-Python-AI-widescreen-1080p.mp4", poster = "vega-python-widescreen-poster.jpg";
execFileSync("/usr/local/bin/ffmpeg", ["-hide_banner", "-loglevel", "error", "-y",
  "-ss", String(report.trimStartSeconds), "-i", report.rawVideo, ...inputs,
  "-filter_complex", filters.join(";"), "-map", `[c${chapters.length - 1}]`,
  "-t", String(duration), "-r", "25", "-c:v", "libx264", "-crf", "18", "-preset", "fast",
  "-threads", "2", "-filter_complex_threads", "1", "-pix_fmt", "yuv420p", "-an",
  "-movflags", "+faststart", resolve(output, file),
], { timeout: 300000 });
const exported = metadata(resolve(output, file));
const stream = exported.streams.find(item => item.codec_type === "video");
assert.equal(stream.width, 1920); assert.equal(stream.height, 1080);
execFileSync("/usr/local/bin/ffmpeg", ["-hide_banner", "-loglevel", "error", "-y",
  "-ss", String(chapters[2].seconds + 2), "-i", resolve(output, file), "-frames:v", "1", resolve(output, poster),
]);
const old = readFileSync(resolve(output, "player.html"), "utf8");
const entries = JSON.parse(old.match(/const recordings = ([\s\S]*?);\s*const video/)[1]);
const recordings = [{ id: "python-wide", title: "Python AI - full HD widescreen walkthrough",
  file, poster, width: stream.width, height: stream.height, durationSeconds: Number(exported.format.duration), chapters,
}, ...entries.filter(item => item.id !== "python-wide")];
writeFileSync(resolve(output, "player.html"), readFileSync("scripts/vega-videos-player.html", "utf8")
  .replace("__RECORDINGS_JSON__", JSON.stringify(recordings)));
const result = { file, ...stream, durationSeconds: Number(exported.format.duration), chapters,
  originalSpeed: true, realModel: true, captionBand: "72px outside the captured application" };
writeFileSync(resolve(root, "video-export.json"), JSON.stringify(result, null, 2));
console.log(JSON.stringify({ file, width: stream.width, height: stream.height,
  durationSeconds: result.durationSeconds, chapters: chapters.length }));
