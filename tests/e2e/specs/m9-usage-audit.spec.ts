// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M9: the API usage page (N38, LEDGER L038/L118) shows real numbers, and the audit log page (N33, L033/L070/L196)
// lists logins, failed logins and entity changes of the tenant. Runs against `docker compose up`.
import { expect, request, test } from '@playwright/test';
import { Api, BASE_URL, createTenantWithAdmin, postTelemetry, runTag, TenantAdmin, uiLogin } from '../lib/api';

test.describe.configure({ mode: 'serial' });

let admin: TenantAdmin;
const tag = runTag();
const deviceName = `e2e-m9-device-${tag}`;
const token = `e2e-m9-${tag}-token`;
const MESSAGES = 5;

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  const api = await Api.login(admin.email, admin.password);
  await api.post(`/api/device?accessToken=${encodeURIComponent(token)}`, { name: deviceName, type: 'default' });
  await api.dispose();
  // one failed login for the audit log
  const anon = await request.newContext({ baseURL: BASE_URL });
  const bad = await anon.post('/api/auth/login', { data: { username: admin.email, password: 'wrong-password-1' } });
  expect(bad.status()).toBe(401);
  await anon.dispose();
});

test('API usage page shows the transport messages that were sent (N38)', async ({ page }) => {
  for (let i = 0; i < MESSAGES; i++) {
    expect(await postTelemetry(token, { temperature: 20 + i, humidity: 40 + i })).toBe(200);
  }
  // usage is reported every USAGE_STATS_REPORT_INTERVAL (60 s by default)
  const api = await Api.login(admin.email, admin.password);
  await expect.poll(async () => (await api.get('/api/usage')).transportMessages ?? 0,
    { timeout: 150_000, intervals: [5_000] }).toBeGreaterThanOrEqual(MESSAGES);
  await api.dispose();

  await uiLogin(page, admin.email, admin.password);
  await page.goto('/usage');
  const item = page.locator('.api-item').filter({ hasText: /transport messages/i }).first();
  await expect(item).toBeVisible({ timeout: 60_000 });
  await expect.poll(async () => {
    const text = (await item.locator('.api-item-statistic-count').innerText()).trim();
    return parseInt(text.split('/')[0].replace(/[^0-9]/g, ''), 10) || 0;
  }, { timeout: 60_000 }).toBeGreaterThanOrEqual(MESSAGES);
  const points = page.locator('.api-item').filter({ hasText: /transport data points/i }).first();
  const pointsText = (await points.locator('.api-item-statistic-count').innerText()).trim();
  expect(parseInt(pointsText.split('/')[0].replace(/[^0-9]/g, ''), 10)).toBeGreaterThanOrEqual(MESSAGES * 2);
});

test('audit log page lists the failed login, the login and the new device (N33)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/security-settings/auditLogs');
  const rows = page.locator('mat-row'); // the rows, not tableLoaded(): the table element itself has no size on this page
  await expect(rows.filter({ hasText: deviceName }).filter({ hasText: /Added/ }).first()).toBeVisible();
  await expect(rows.filter({ hasText: /Login/ }).filter({ hasText: /Failure/ }).first()).toBeVisible();
  await expect(rows.filter({ hasText: /Login/ }).filter({ hasText: /Success/ }).first()).toBeVisible();
  // the audit log has no switch in the UI (it cannot be turned off there)
  await expect(page.getByRole('switch')).toHaveCount(0);
});
