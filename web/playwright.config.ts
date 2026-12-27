import { defineConfig, devices } from '@playwright/test';

/**
 * Buys tickets in a real browser from the real service. Needs `docker compose up --wait server` and the sample data.
 * API and SANDBOX say where the service is. SHOP says where a running shop is; without it the last build is started.
 */
const PORT = 3100;
const shop = process.env['SHOP'];

export default defineConfig({
  testDir: 'e2e',
  // One computer runs the browser, the shop and the service, and the service counts requests by address.
  workers: 1,
  forbidOnly: !!process.env['CI'],
  retries: process.env['CI'] ? 1 : 0,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: [['list']],
  use: {
    baseURL: shop ?? `http://localhost:${PORT}`,
    headless: true,
    locale: 'en-GB',
    timezoneId: 'Europe/Berlin',
    trace: 'retain-on-failure',
  },
  projects: [
    {
      name: 'desktop',
      testIgnore: /phone/,
      use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 960 } },
    },
    {
      name: 'phone',
      testMatch: /phone|screens/,
      use: { ...devices['Pixel 7'], viewport: { width: 390, height: 844 } },
    },
  ],
  ...(!shop && {
    webServer: {
      command: 'node scripts/start.mjs',
      url: `http://localhost:${PORT}/health`,
      env: { PORT: String(PORT), HOSTNAME: 'localhost' },
      reuseExistingServer: false,
    },
  }),
});
