import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";

const directory = resolve(process.argv[2] || "verification/partial-answers-video-20261201");
const destination = resolve("verification/phone-v2");
assert.ok(directory.startsWith(resolve("verification") + "/"));
const report = JSON.parse(readFileSync(resolve(directory, "live-report.json"), "utf8"));
assert.equal(report.passed, true);
assert.equal(report.realModel, true);
assert.equal(report.goals.length, 3);
assert.ok(report.durationSeconds < 1200);
assert.deepEqual(report.goals.map(g => g.readiness.fields.completed), [29, 30, 31]);
assert.ok(report.goals.every(g => g.http === 200 && g.message.type !== "ERROR" && g.message.execution?.mode === "AUTONOMOUS"));
assert.ok(resolve(report.rawVideo).startsWith(directory + "/"));
mkdirSync(destination, { recursive: true });
const trim = report.trimStartSeconds + 0.25;
const chapters = report.chapters.filter((chapter, index, all) => all.findIndex(c => c.title === chapter.title) === index).map(c => ({ title: c.title, seconds: Math.max(0, c.seconds - trim) }));
const duration = report.durationSeconds - trim;
const metadata = [";FFMETADATA1", ...chapters.flatMap((chapter, index) => [
  "[CHAPTER]", "TIMEBASE=1/1000", `START=${Math.round(chapter.seconds * 1000)}`,
  `END=${Math.round((chapters[index + 1]?.seconds ?? duration) * 1000)}`,
  `title=${chapter.title.replaceAll("=", "\\=").replaceAll(";", "\\;")}`,
])].join("\n");
const metadataFile = resolve(directory, "chapters.ffmetadata");
writeFileSync(metadataFile, metadata);
const file = resolve(destination, "ALDER-missing-information-partial-answers.mp4");
execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-y", "-ss", String(trim), "-i", report.rawVideo, "-f", "ffmetadata", "-i", metadataFile, "-map", "0:v:0", "-map_metadata", "1", "-map_chapters", "1", "-an", "-c:v", "libx264", "-threads", "2", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p", "-movflags", "+faststart", file], { timeout: 600000, stdio: "pipe" });
const probe = JSON.parse(execFileSync("ffprobe", ["-v", "error", "-show_streams", "-show_format", "-show_chapters", "-of", "json", file], { encoding: "utf8" }));
const stream = probe.streams.find(s => s.codec_type === "video");
assert.equal(stream.codec_name, "h264"); assert.equal(stream.pix_fmt, "yuv420p");
assert.equal(stream.width, 430); assert.equal(stream.height, 960);
assert.ok(Number(probe.format.duration) >= 60 && Number(probe.format.duration) < 1200);
execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-i", file, "-f", "null", "-"], { timeout: 600000, stdio: "pipe" });
const posterAt = Math.max(1, chapters.find(c => c.title.startsWith("4." )).seconds - 2);
execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-y", "-ss", String(posterAt), "-i", file, "-frames:v", "1", resolve(destination, "partial-answers-poster.jpg")], { timeout: 60000, stdio: "pipe" });
const player = readFileSync(new URL("partial-answers-player.html", import.meta.url), "utf8").replace("__CHAPTERS_JSON__", JSON.stringify(chapters).replaceAll("<", "\\u003c"));
writeFileSync(resolve(destination, "player.html"), player);
const exported = { at: new Date().toISOString(), file, durationSeconds: Number(probe.format.duration), width: stream.width, height: stream.height, codec: stream.codec_name, pixelFormat: stream.pix_fmt, chapters, fullDecodePassed: true, sha256: createHash("sha256").update(readFileSync(file)).digest("hex") };
writeFileSync(resolve(directory, "video-export.json"), JSON.stringify(exported, null, 2));
console.log(JSON.stringify(exported));
