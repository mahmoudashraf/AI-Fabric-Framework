import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, writeFileSync, readdirSync, existsSync } from 'node:fs'
import { createRequire } from 'node:module'
import { resolve, basename, dirname } from 'node:path'
import { spawnSync } from 'node:child_process'
import { parseArgs } from 'node:util'

const { chromium } = createRequire(new URL('../../../Platfrom/ui/package.json', import.meta.url))('playwright')
const { values: args } = parseArgs({ options: { root: { type: 'string' }, output: { type: 'string' } } })
assert.ok(args.root && args.output)
const root = resolve(args.root), output = resolve(args.output)
assert.ok(!existsSync(output), 'Use a new output name; preserve previous recordings')
mkdirSync(dirname(output), { recursive: true })
const work = root + '/render'; mkdirSync(work, { recursive: true, mode: 0o700 })
const run = (command, argv) => {
  const result = spawnSync(command, argv, { encoding: 'utf8', maxBuffer: 20 * 1024 * 1024 })
  assert.equal(result.status, 0, `${command}: ${result.stderr?.slice(-3000)}`)
  return result.stdout
}
const duration = file => Number(run('ffprobe', ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', file]).trim())
const reports = readdirSync(root).filter(name => /^(setup|app|operations|workspace)-\d+\.actual\.json$/.test(name))
  .map(name => JSON.parse(readFileSync(root + '/' + name, 'utf8'))).filter(report => report.status === 'PASS')
const order = ['setup', 'app', 'operations', 'workspace']
const clips = order.map(mode => {
  const matches = reports.filter(report => report.mode === mode)
  assert.equal(matches.length, 1, `One accepted ${mode} capture required; choose explicitly if re-recorded`)
  return matches[0]
})
const browser = await chromium.launch()
const context = await browser.newContext({ viewport: { width: 1600, height: 120 }, deviceScaleFactor: 1 })
const page = await context.newPage()
const metadata = { recordedAt: new Date().toISOString(), format: 'Real browser recording with chapter captions; no voiceover',
  scope: 'New deployment configuration and app draft, followed by the existing verified deployment and real live workspace. No new provisioning or promotion execution.',
  bounds: ['Credentials masked; console sign-in off-camera.', 'No lead or booking submitted.',
    'Time-limited readiness warnings remain visible; no approvals renewed for footage.'], chapters: [] }
const parts = []
let offset = 0
try {
  for (let i = 0; i < clips.length; i++) {
    const clip = clips[i], seconds = duration(clip.video), prefix = `${work}/${i}-${clip.mode}`
    const chapters = clip.chapters.map(chapter => ({ ...chapter }))
    assert.ok(chapters.length > 0 && seconds > 1)
    chapters[0].seconds = 0
    if (clip.mode === 'operations') {
      const production = chapters.find(chapter => chapter.title === '06  Review go-live')
      if (production) production.detail = 'Previously verified release. Time-limited readiness checks now show expiry warnings; no new approval or promotion is run.'
    }
    const list = ['ffconcat version 1.0']
    for (let j = 0; j < chapters.length; j++) {
      const chapter = chapters[j], end = chapters[j + 1]?.seconds ?? seconds
      assert.ok(end > chapter.seconds)
      const png = `${prefix}-${j}.png`
      await page.setContent(`<!doctype html><html><head><style>
        *{box-sizing:border-box}body{margin:0;width:1600px;height:120px;background:#101d2c;color:#fff;font-family:Arial,Helvetica,sans-serif}
        main{height:120px;border-top:3px solid #72b7ff;padding:16px 32px;display:flex;gap:24px;align-items:center}
        .brand{width:126px;flex:none;font-size:15px;line-height:1.5;color:#9ec8f1;border-right:1px solid #49617b}
        .copy{flex:1;min-width:0}h1{margin:0 0 8px;font-size:24px;line-height:1.15;font-weight:700;letter-spacing:0}
        p{margin:0;font-size:18px;line-height:1.35;color:#d7e6f6;letter-spacing:0}
        </style></head><body><main><div class=brand>LoomAI Labs<br>Live UI walkthrough</div><div class=copy><h1></h1><p></p></div></main></body></html>`)
      await page.locator('h1').evaluate((node, text) => { node.textContent = text }, chapter.title)
      await page.locator('p').evaluate((node, text) => { node.textContent = text }, chapter.detail)
      assert.ok(await page.locator('.copy').evaluate(node => node.scrollHeight <= 88 && node.scrollWidth <= node.clientWidth))
      await page.screenshot({ path: png })
      list.push(`file '${png.replaceAll("'", "'\\''")}'`, `duration ${(end - chapter.seconds).toFixed(3)}`)
      metadata.chapters.push({ seconds: Number((offset + chapter.seconds).toFixed(2)), title: chapter.title, detail: chapter.detail })
    }
    list.push(`file '${prefix}-${chapters.length - 1}.png'`)
    writeFileSync(`${prefix}.ffconcat`, list.join('\n') + '\n')
    const part = `${prefix}.mp4`
    run('ffmpeg', ['-v', 'error', '-y', '-i', clip.video, '-f', 'concat', '-safe', '0', '-i', `${prefix}.ffconcat`,
      '-filter_complex', '[0:v]fps=25,pad=1600:1080:0:0:color=0x101d2c[ui];[ui][1:v]overlay=0:960:eof_action=repeat[v]',
      '-map', '[v]', '-t', seconds.toFixed(3), '-an', '-c:v', 'libx264', '-threads', '2', '-preset', 'fast', '-crf', '20',
      '-pix_fmt', 'yuv420p', '-movflags', '+faststart', part])
    parts.push(part); offset += duration(part)
    console.log(`Rendered ${clip.mode}: ${seconds.toFixed(1)} seconds`)
  }
} finally { await context.close(); await browser.close() }
writeFileSync(`${work}/parts.ffconcat`, 'ffconcat version 1.0\n' + parts.map(file => `file '${file}'`).join('\n') + '\n')
run('ffmpeg', ['-v', 'error', '-y', '-f', 'concat', '-safe', '0', '-i', `${work}/parts.ffconcat`,
  '-c', 'copy', '-movflags', '+faststart', output])
metadata.file = basename(output); metadata.durationSeconds = duration(output)
const stem = output.replace(/\.mp4$/i, '')
writeFileSync(stem + '.chapters.json', JSON.stringify(metadata, null, 2) + '\n')
run('ffmpeg', ['-v', 'error', '-y', '-ss', (metadata.durationSeconds - 4).toFixed(2), '-i', output, '-frames:v', '1', '-q:v', '2', stem + '.jpg'])
console.log(JSON.stringify({ output, durationSeconds: metadata.durationSeconds, chapters: metadata.chapters.length }))
