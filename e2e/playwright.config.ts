import { defineConfig, devices } from '@playwright/test';

/**
 * E2E прогоняются против живого контура k3s (Traefik на 80 порту).
 * Переопределяется переменной BASE_URL.
 */
const baseURL = process.env.BASE_URL ?? 'http://localhost:8000';

export default defineConfig({
  testDir: '.',
  timeout: 30_000,
  expect: { timeout: 10_000 },
  // Контур общий и stateful — не параллелим, чтобы тесты не мешали друг другу
  workers: 1,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI
    ? [
        ['list'],
        ['junit', { outputFile: 'report/junit.xml' }],
        ['html', { outputFolder: 'report/html', open: 'never' }],
      ]
    : [['list'], ['html', { outputFolder: 'report/html', open: 'never' }]],
  use: {
    baseURL,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    {
      name: 'api',
      testMatch: 'api.spec.ts',
    },
    {
      name: 'ui-chromium',
      testMatch: 'ui.spec.ts',
      use: { ...devices['Desktop Chrome'] },
    },
  ],
});
