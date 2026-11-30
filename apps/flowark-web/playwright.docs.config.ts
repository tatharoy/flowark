import { defineConfig } from '@playwright/test';

/**
 * Screenshot capture for the documentation (docs/site-src/images): `npm run docs:capture`.
 *
 * Runs the documented walkthrough against a fresh API with the demo seed on port 8091 and the web app on 5191, so a
 * developer's own servers are left alone. If Playwright cannot start them (on Windows its spawn sometimes fails),
 * start them yourself first and it reuses them:
 *   ./gradlew :apps:flowark-api-service:bootRun --args="--server.port=8091 --flowark.cors.allowed-origins=http://localhost:5191"
 *   FLOWARK_API_URL=http://localhost:8091 npm run dev -- --port 5191 --strictPort
 */
process.env.E2E_API_PORT = process.env.E2E_API_PORT ?? '8091';
const API = process.env.E2E_API_PORT;
const WEB = process.env.DOCS_WEB_PORT ?? '5191';

export default defineConfig({
  testDir: './docs-capture',
  timeout: 120_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: { baseURL: `http://localhost:${WEB}`, trace: 'retain-on-failure', screenshot: 'only-on-failure', video: 'off' },
  webServer: [
    {
      command: `./gradlew :apps:flowark-api-service:bootRun --args="--server.port=${API} --flowark.cors.allowed-origins=http://localhost:${WEB}"`,
      cwd: '../..',
      url: `http://localhost:${API}/actuator/health`,
      reuseExistingServer: true,
      timeout: 300_000,
    },
    {
      command: `npm run dev -- --port ${WEB} --strictPort`,
      url: `http://localhost:${WEB}`,
      env: { FLOWARK_API_URL: `http://localhost:${API}` },
      reuseExistingServer: true,
      timeout: 60_000,
    },
  ],
  projects: [{ name: 'chromium', use: { browserName: 'chromium' } }],
});
