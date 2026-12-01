import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";

const destination = resolve("verification/phone-v2");
mkdirSync(destination, { recursive: true });
const cases = [
  { id: "journey", directory: process.argv[3] || "verification/vega-journey-20261201", file: "Vega-Investments-customer-journey.mp4", poster: "vega-journey-poster.jpg", title: "AI asks, partial answers are saved, original forms are complete" },
  { id: "brain", directory: process.argv[2] || "verification/vega-brain-configuration-20261201", file: "Vega-Investments-Smart-Brain-configuration.mp4", poster: "vega-brain-poster.jpg", title: "The actual Smart Brain: release, model, autonomy, actions and prompts" },
];
const exports = [];
for (const example of cases) {
  const directory = resolve(example.directory);
  assert.ok(directory.startsWith(resolve("verification") + "/"));
  const report = JSON.parse(readFileSync(resolve(directory, "live-report.json"), "utf8"));
  assert.equal(report.passed, true); assert.equal(report.brand, "Vega Investments");
  assert.notEqual(report.rehearsal, true, "A real-time recording, not a rehearsal, is required");
  assert.ok(report.durationSeconds > 60 && report.durationSeconds < 1200);
  if (example.id === "journey") {
    assert.equal(report.realModel, true); assert.equal(report.goals.length, 3);
    assert.deepEqual(report.goals.map(g => g.readiness.fields.completed), [29, 30, 31]);
    assert.ok(report.goals.every(g => g.http === 200 && g.message.type !== "ERROR" && g.message.execution?.mode === "AUTONOMOUS"));
  } else {
    assert.equal(report.realConsole, true); assert.equal(report.readOnlyTour, true);
    assert.equal(report.applied.verified, true); assert.deepEqual(report.unexpectedMutations, []);
  }
  assert.ok(resolve(report.rawVideo).startsWith(directory + "/"));
  const trim = report.trimStartSeconds + 0.25;
  const chapters = report.chapters.filter((chapter, i, all) => all.findIndex(c => c.title === chapter.title) === i).map(c => ({ title: c.title, seconds: Math.max(0, c.seconds - trim) }));
  const metadataFile = resolve(directory, "chapters.ffmetadata");
  writeFileSync(metadataFile, [";FFMETADATA1", ...chapters.flatMap((c, i) => ["[CHAPTER]", "TIMEBASE=1/1000", `START=${Math.round(c.seconds * 1000)}`, `END=${Math.round((chapters[i + 1]?.seconds ?? report.durationSeconds - trim) * 1000)}`, `title=${c.title.replaceAll("=", "\\=").replaceAll(";", "\\;")}`])].join("\n"));
  const file = resolve(destination, example.file);
  execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-y", "-ss", String(trim), "-i", report.rawVideo, "-f", "ffmetadata", "-i", metadataFile, "-map", "0:v:0", "-map_metadata", "1", "-map_chapters", "1", "-an", "-c:v", "libx264", "-threads", "2", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p", "-movflags", "+faststart", file], { timeout: 600000, stdio: "pipe" });
  const probe = JSON.parse(execFileSync("ffprobe", ["-v", "error", "-show_streams", "-show_format", "-of", "json", file], { encoding: "utf8" }));
  const stream = probe.streams.find(s => s.codec_type === "video");
  assert.equal(stream.codec_name, "h264"); assert.equal(stream.pix_fmt, "yuv420p");
  assert.equal(stream.width, report.viewport.width); assert.equal(stream.height, report.viewport.height);
  execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-i", file, "-f", "null", "-"], { timeout: 600000, stdio: "pipe" });
  const posterAt = example.id === "journey" ? Math.max(1, chapters.find(c => c.title.startsWith("4.")).seconds - 2) : 16;
  execFileSync("ffmpeg", ["-hide_banner", "-loglevel", "error", "-y", "-ss", String(posterAt), "-i", file, "-frames:v", "1", resolve(destination, example.poster)], { timeout: 60000, stdio: "pipe" });
  const exported = { id: example.id, title: example.title, file: example.file, poster: example.poster, durationSeconds: Number(probe.format.duration), width: stream.width, height: stream.height, chapters, fullDecodePassed: true, sha256: createHash("sha256").update(readFileSync(file)).digest("hex") };
  exports.push(exported);
  writeFileSync(resolve(directory, "video-export.json"), JSON.stringify(exported, null, 2));
  console.log(JSON.stringify(exported));
}
const template = readFileSync(new URL("vega-videos-player.html", import.meta.url), "utf8");
writeFileSync(resolve(destination, "player.html"), template.replace("__RECORDINGS_JSON__", JSON.stringify(exports).replaceAll("<", "\\u003c")));
