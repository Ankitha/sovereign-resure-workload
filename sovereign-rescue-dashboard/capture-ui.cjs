// Ad-hoc visual capture of every platform tab. Not part of the test suite.
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const OUT = path.join(__dirname, 'shots');
const BASE = process.env.UI_URL || 'http://localhost:5173';

const TABS = [
  ['workloads', '/workloads'],
  ['dependencies', '/dependencies'],
  ['validation', '/validation'],
  ['evidence', '/evidence'],
  ['ai', '/ai'],
  ['report', '/report'],
];

(async () => {
  fs.mkdirSync(OUT, { recursive: true });
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1600, height: 1000 } });

  const errors = [];
  page.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`));
  page.on('console', (m) => { if (m.type() === 'error') errors.push(`console: ${m.text()}`); });

  for (const [name, route] of TABS) {
    await page.goto(`${BASE}${route}`, { waitUntil: 'networkidle' });
    await page.waitForTimeout(1200);
    await page.screenshot({ path: path.join(OUT, `${name}.png`), fullPage: true });
    const overflow = await page.evaluate(() =>
      Math.max(0, document.documentElement.scrollWidth - document.documentElement.clientWidth));
    const h = await page.evaluate(() => document.documentElement.scrollHeight);
    console.log(`${name.padEnd(14)} height=${String(h).padStart(5)}  overflow=${overflow}px`);
  }

  await browser.close();
  console.log(errors.length ? `\nERRORS (${errors.length}):\n` + [...new Set(errors)].join('\n') : '\nno page errors');
})();
