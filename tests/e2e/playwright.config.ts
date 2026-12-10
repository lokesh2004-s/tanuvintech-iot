// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import { defineConfig, devices } from '@playwright/test';

/**
 * E2E flows run against a running `docker compose -f deploy/docker-compose.yml up` stack (README "E2E tests").
 * TVT_E2E_BASE_URL defaults to the local nginx on :8080. The seed sysadmin comes from deploy/seed/demo.env
 * (or TVT_E2E_SYSADMIN_EMAIL / TVT_E2E_SYSADMIN_PASSWORD); every run creates its own tenant.
 */
export default defineConfig({
  testDir: './specs',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 180_000,
  expect: { timeout: 15_000 },
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env.TVT_E2E_BASE_URL || 'http://localhost:8080',
    viewport: { width: 1600, height: 1000 },
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    actionTimeout: 20_000,
    navigationTimeout: 60_000
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1600, height: 1000 } } }]
});
