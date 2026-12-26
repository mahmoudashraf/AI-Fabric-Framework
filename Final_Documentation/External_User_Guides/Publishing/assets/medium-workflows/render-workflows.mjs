import { readdir, readFile, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const directory = dirname(fileURLToPath(import.meta.url));
const repository = resolve(directory, '../../../../..');
const require = createRequire(join(repository, 'workspace-apps/standalone-ai-workspace/package.json'));
const { chromium } = require('playwright');
const files = (await readdir(directory)).filter((file) => file.endsWith('.svg')).sort();
const browser = await chromium.launch();
const results = [];

try {
  for (const file of files) {
    const svg = await readFile(join(directory, file), 'utf8');
    const page = await browser.newPage({ viewport: { width: 1440, height: 1060 }, deviceScaleFactor: 2 });
    try {
      await page.setContent(`<html><head><style>body{margin:0;background:white}svg{display:block}</style></head><body>${svg}</body></html>`);
      await page.evaluate(() => document.fonts.ready);
      const checks = await page.evaluate(() => {
        const svg = document.querySelector('svg');
        const bounds = svg.viewBox.baseVal;
        const issues = [];
        const texts = [...svg.querySelectorAll('text')].filter((element) => element.textContent.trim());
        for (const element of texts) {
          const box = element.getBBox();
          if (box.x < 0 || box.y < 0 || box.x + box.width > bounds.width || box.y + box.height > bounds.height) {
            issues.push({ kind: 'canvas-overflow', text: element.textContent, box });
          }
          const node = element.closest('[data-node]');
          if (node) {
            const container = node.querySelector('rect').getBBox();
            if (box.x < container.x + 10 || box.x + box.width > container.x + container.width - 10 || box.y < container.y + 10 || box.y + box.height > container.y + container.height - 8) {
              issues.push({ kind: 'node-overflow', node: node.getAttribute('data-node'), text: element.textContent });
            }
          }
        }
        for (let first = 0; first < texts.length; first += 1) {
          for (let second = first + 1; second < texts.length; second += 1) {
            const a = texts[first].getBBox();
            const b = texts[second].getBBox();
            if (a.x < b.x + b.width && a.x + a.width > b.x && a.y < b.y + b.height && a.y + a.height > b.y) {
              issues.push({ kind: 'text-overlap', texts: [texts[first].textContent, texts[second].textContent] });
            }
          }
        }
        const parserErrors = new DOMParser().parseFromString(svg.outerHTML, 'image/svg+xml').querySelectorAll('parsererror').length;
        return { width: bounds.width, height: bounds.height, parserErrors, textCount: texts.length, issues };
      });
      await page.setViewportSize({ width: checks.width, height: checks.height });
      const image = file.replace(/\.svg$/, '.png');
      await page.screenshot({ path: join(directory, image), fullPage: true });
      results.push({ source: file, image, pngWidth: checks.width * 2, pngHeight: checks.height * 2, ...checks });
    } finally {
      await page.close();
    }
  }
} finally {
  await browser.close();
}

const passed = results.length === 6 && results.every((result) => !result.parserErrors && !result.issues.length);
const report = { checkedAt: new Date().toISOString(), method: 'Editable SVG rendered through Chromium at 2x; no image-generation model used.', passed, results };
await writeFile(join(directory, 'render-gate.json'), `${JSON.stringify(report, null, 2)}\n`);
console.log(JSON.stringify(report, null, 2));
if (!passed) process.exitCode = 1;
