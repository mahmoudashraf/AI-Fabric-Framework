import { chromium } from "playwright";
import { readFileSync } from "node:fs";
import { demoName } from "../shared/branding.mjs";
const browser = await chromium.launch();
try {
  for (const stem of ["northfield-company-record", "northfield-tax-ownership"]) {
    const text = readFileSync(`public/examples/${stem}.txt`, "utf8");
    const escaped = text.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
    const page = await browser.newPage();
    await page.setContent(`<html><head><style>body{margin:45px;color:#203a30;font-family:Arial,sans-serif}header{font-size:11px;border-bottom:2px solid #216e51;padding-bottom:18px;margin-bottom:28px}header strong{font-size:22px}pre{font-family:Arial,sans-serif;font-size:12px;line-height:1.8;white-space:pre-wrap}footer{font-size:9px;color:#738678;border-top:1px solid #d5e0d9;margin-top:32px;padding-top:15px}</style></head><body><header><strong>NORTHFIELD</strong><br>FICTIONAL APPLICATION RECORD</header><pre>${escaped}</pre><footer>${demoName} / LoomAI independent concept demonstration. Applicant-provided information, not independently verified.</footer></body></html>`);
    await page.pdf({ path: `public/examples/${stem}.pdf`, format: "A4", printBackground: true });
    await page.close();
  }
} finally { await browser.close(); }
