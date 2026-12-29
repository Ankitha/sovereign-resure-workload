import { defineConfig } from '@playwright/test';

// Separate from playwright.config.js on purpose. The functional suite mocks the API for
// determinism; this one drives the real API so every number on screen is genuine, and it
// records video. Run with: npm run demo:video
export default defineConfig({
  testDir: './tests/demo',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 5 * 60 * 1000,
  reporter: [['list']],
  outputDir: './demo-output',
  use: {
    baseURL: 'http://127.0.0.1:5174',
    browserName: 'chromium',
    viewport: { width: 1600, height: 900 },
    deviceScaleFactor: 1,
    video: { mode: 'on', size: { width: 1600, height: 900 } },
    launchOptions: { args: ['--force-color-profile=srgb', '--hide-scrollbars'] },
  },
  webServer: {
    command: 'npm run dev -- --host 127.0.0.1 --port 5174 --strictPort',
    url: 'http://127.0.0.1:5174',
    reuseExistingServer: true,
    timeout: 120 * 1000,
    env: { RESCUE_API_URL: process.env.RESCUE_API_URL || 'http://localhost:8091' },
  },
});
