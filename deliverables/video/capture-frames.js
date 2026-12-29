// Render still frames from the cinematic cut so the visual composition can be reviewed.
const { chromium } = require('playwright');
const path = require('path');

const URL = 'http://localhost:8777/sovereign-rescue-player.html';
const OUT = path.resolve(__dirname, 'frames');

// One representative beat per scene, chosen mid-scene so reveals have resolved.
const BEATS = [
  [5, '01-cold-open'],
  [16, '02-global-collapse'],
  [27, '03-sovereign-posture'],
  [39, '04-recovery-attempt'],
  [46, '05-title-reveal'],
  [57, '06-onboard'],
  [68, '07-discover'],
  [81, '08-isolate'],
  [92, '09-score'],
  [101, '10-remediate'],
  [110, '11-retest'],
  [118, '12-declaration'],
];

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1600, height: 1000 } });
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });

  await page.goto(URL, { waitUntil: 'networkidle' });
  await page.waitForSelector('canvas');

  for (const [t, name] of BEATS) {
    await page.evaluate((time) => window.seek(time), t);
    await page.waitForTimeout(120);
    await page.locator('canvas').screenshot({ path: path.join(OUT, `${name}.png`) });
    console.log(`captured ${name} @ ${t}s`);
  }

  // Check the page chrome for horizontal overflow at a typical laptop width.
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.waitForTimeout(200);
  const overflow = await page.evaluate(() =>
    document.documentElement.scrollWidth - document.documentElement.clientWidth
  );
  console.log(`horizontal overflow at 1280px: ${overflow}px`);

  await page.setViewportSize({ width: 390, height: 844 });
  await page.waitForTimeout(200);
  const overflowMobile = await page.evaluate(() =>
    document.documentElement.scrollWidth - document.documentElement.clientWidth
  );
  console.log(`horizontal overflow at 390px: ${overflowMobile}px`);

  console.log(`page errors: ${errors.length ? errors.join(' | ') : 'none'}`);
  await browser.close();
})();
