import { defineConfig } from '@playwright/test';

/**
 * End-to-end tests: a real browser against the real Spring Boot API with the seeded demo data.
 *
 *   npm run e2e
 *
 * Starts the API (port 8081, CORS allows the test web server) and the web app (port 5174, proxying /api to 8081) unless they are
 * already running; the ports differ from the usual 8080 and 5173 so a developer's own servers are left alone.
 */
const API = process.env.E2E_API_PORT ?? '8081';
const WEB = process.env.E2E_WEB_PORT ?? '5174';

export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 10_000 },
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
