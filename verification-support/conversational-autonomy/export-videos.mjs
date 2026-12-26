import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'

const [assistantFile, chatFile, outputDirectory, ...extra] = process.argv.slice(2)
assert.equal(extra.length, 0)
assert.ok(assistantFile && chatFile && outputDirectory, 'Provide assistant report, chat report (or --assistant-only) and output directory.')
const output = path.resolve(outputDirectory)
fs.mkdirSync(output, { recursive: true })
const run = (program, args) => execFileSync(program, args, { encoding: 'utf8', maxBuffer: 2_000_000 })
const probe = file => JSON.parse(run('ffprobe', ['-v', 'error', '-show_streams', '-show_format', '-of', 'json', file]))
const clips = []
const reports = chatFile === '--assistant-only' ? [assistantFile] : [assistantFile, chatFile]
for (const [index, reportFile] of reports.entries()) {
  const report = JSON.parse(fs.readFileSync(reportFile, 'utf8'))
  assert.equal(report.status, 'PASS', 'Only a genuinely passing recording can be published as the verified walkthrough.')
  assert.ok(report.rawVideo && report.browserClosed !== false)
  const raw = fs.realpathSync(report.rawVideo)
  const privateVideoDirectory = fs.realpathSync(path.join(path.dirname(reportFile), 'raw-video')) + path.sep
  assert.ok(raw.startsWith(privateVideoDirectory), 'Recording must belong to its own retained evidence directory.')
  const start = Number(report.videoStartOffsetSeconds)
  const end = Number(report.videoEndOffsetSeconds)
  assert.ok(Number.isFinite(start) && Number.isFinite(end) && start > 0 && end > start)
  if (index === 0) assert.equal(report.videoIncludesSignInBeforeTrim, true)
  const duration = end - start
  assert.ok(duration < 1200)
  const name = index === 0 ? 'build-with-ai-autonomous-production' : 'harbor-autonomous-customer-chat'
  const file = path.join(output, name + '.mp4')
  run('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-n', '-ss', String(start), '-i', raw,
    '-t', String(duration), '-an', '-vf', 'fps=30,format=yuv420p', '-c:v', 'libx264', '-crf', '20',
    '-preset', 'veryfast', '-movflags', '+faststart', '-metadata', 'title=' + name.replaceAll('-', ' '), file])
  const actual = probe(file)
  const video = actual.streams.find(stream => stream.codec_type === 'video')
  assert.equal(video.codec_name, 'h264')
  assert.equal(video.pix_fmt, 'yuv420p')
  assert.equal(video.width, 1440)
  assert.equal(video.height, 1000)
  assert.ok(Math.abs(Number(actual.format.duration) - duration) < 2)
  for (const [label, second] of [['start', 0.2], ['middle', duration / 2], ['end', duration - 2]]) {
    run('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-n', '-ss', String(Math.max(0, second)), '-i', file,
      '-frames:v', '1', path.join(output, name + '-' + label + '.png')])
  }
  clips.push({ file, name, duration: Number(actual.format.duration), bytes: fs.statSync(file).size,
    status: report.status, source: report.source ?? report.environment,
    context: index === 0 ? 'PRODUCTION_CONSOLE' : 'PUBLIC_HARBOR_APP_EXISTING_STAGING_TARGET', credentialScreensTrimmed: index === 0 })
}
const total = clips.reduce((sum, clip) => sum + clip.duration, 0)
assert.ok(total < 1200, 'Keep the combined walkthrough under twenty minutes.')
assert.ok(clips.every(clip => !clip.file.includes("'")))
const concat = path.join(output, 'clips.ffconcat')
fs.writeFileSync(concat, 'ffconcat version 1.0\n' + clips.map(clip => `file '${clip.file}'\n`).join(''), { flag: 'wx' })
const chapters = path.join(output, 'chapters.ffmetadata')
fs.writeFileSync(chapters, ';FFMETADATA1\ntitle=LoomAI Autonomous Mode - Production Console\n'
  + '[CHAPTER]\nTIMEBASE=1/1000\nSTART=0\nEND=' + Math.round(clips[0].duration * 1000) + '\ntitle=Build with AI - API document to saved capabilities\n'
  + (clips.length === 2 ? '[CHAPTER]\nTIMEBASE=1/1000\nSTART=' + Math.round(clips[0].duration * 1000) + '\nEND=' + Math.round(total * 1000) + '\ntitle=Harbor - Autonomous customer conversations\n' : ''), { flag: 'wx' })
const combined = path.join(output, clips.length === 2 ? 'loomai-autonomy-production-walkthrough.mp4' : 'build-with-ai-autonomous-production-walkthrough.mp4')
run('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-n', '-f', 'concat', '-safe', '0', '-i', concat,
  '-i', chapters, '-map', '0:v:0', '-map_metadata', '1', '-map_chapters', '1', '-c', 'copy', '-movflags', '+faststart', combined])
const combinedInfo = probe(combined)
assert.ok(Math.abs(Number(combinedInfo.format.duration) - total) < 2)
const result = { status: 'ENCODED_REQUIRES_VISUAL_REVIEW', combined, durationSeconds: Number(combinedInfo.format.duration),
  clips, mouseHighlights: true, audio: false, rawSignInRecordingExcluded: true, at: new Date().toISOString() }
fs.writeFileSync(path.join(output, 'export.json'), JSON.stringify(result, null, 2), { flag: 'wx' })
console.log(JSON.stringify(result))
