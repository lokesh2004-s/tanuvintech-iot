// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Regression tests for the UI defects of docs/VERIFICATION.md: V4 (several tabs refresh the session at once), V7 (no
// IoT Hub in the widget picker), V9 (the login page explains a lock) and V12 (login console error, empty pager, live
// Home alarms). V1, V2 and V5 are covered by TvtAuthHardeningIT, f6-customer-user.spec.ts and m10-screens.spec.ts.
import { BrowserContext, expect, Page, test } from '@playwright/test';
import { Api, createTenantWithAdmin, runTag, TenantAdmin, uiLogin } from '../lib/api';

test.describe.configure({ mode: 'serial' });

const tag = runTag();
let admin: TenantAdmin;

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
});

/** Makes the stored access token look expired, so that the next page load refreshes the session. */
async function expireAccessToken(page: Page): Promise<void> {
  await page.evaluate(() => localStorage.setItem('jwt_token_expiration', '1'));
}

async function expectSignedIn(page: Page): Promise<void> {
  await expect(page.getByTestId('tvt-home')).toBeVisible({ timeout: 60_000 });
  await expect(page).toHaveURL(/\/home/);
}

/** Two signed-in tabs of one browser, and the answers to their refresh requests. */
async function twoTabs(context: BrowserContext): Promise<{ a: Page; b: Page; refreshes: number[] }> {
  const a = await context.newPage();
  await uiLogin(a, admin.email, admin.password);
  const b = await context.newPage();
  await b.goto('/home');
  await expectSignedIn(b);
  const refreshes: number[] = [];
  context.on('response', (r) => {
    if (r.url().endsWith('/api/auth/token')) refreshes.push(r.status());
  });
  return { a, b, refreshes };
}

test('V4: two tabs that refresh at once send one refresh and both stay signed in', async ({ context }) => {
  const { a, b, refreshes } = await twoTabs(context);
  for (let round = 1; round <= 3; round++) {
    await expireAccessToken(a);
    await Promise.all([a.reload(), b.reload()]);
    await expectSignedIn(a);
    await expectSignedIn(b);
    expect(refreshes, `round ${round}`).toEqual(Array(round).fill(200));
  }
});

test('V4: also without navigator.locks (plain http on another host), where one refresh is refused', async ({ context }) => {
  await context.addInitScript(() => Object.defineProperty(Navigator.prototype, 'locks', { get: () => undefined }));
  const { a, b, refreshes } = await twoTabs(context);
  // hold the requests until both tabs have sent theirs, so that the same refresh token is really used twice
  const waiting: (() => void)[] = [];
  await context.route('**/api/auth/token', async (route) => {
    if (waiting.length < 2) {
      await new Promise<void>((resolve) => {
        waiting.push(resolve);
        if (waiting.length === 2) waiting.forEach((go) => go());
      });
    }
    await route.continue();
  });
  await expireAccessToken(a);
  await Promise.all([a.reload(), b.reload()]);
  await expectSignedIn(a);
  await expectSignedIn(b);
  expect([...refreshes].sort()).toEqual([200, 401]);
  // the session was not revoked: the next refresh works
  await expireAccessToken(a);
  await a.reload();
  await expectSignedIn(a);
  expect(refreshes.filter((s) => s === 200)).toHaveLength(2);
});

test('V7: the widget picker has no IoT Hub tab, card or link', async ({ page }) => {
  const api = await Api.login(admin.email, admin.password);
  const dashboard = await api.post('/api/dashboard', { title: `E2E picker ${tag}`, configuration: {} });
  await api.dispose();
  const hubCalls: string[] = [];
  page.on('request', (r) => {
    if (/iot-hub/i.test(new URL(r.url()).pathname + new URL(r.url()).host) && r.resourceType() !== 'script') hubCalls.push(r.url());
  });
  await uiLogin(page, admin.email, admin.password);
  await page.goto(`/dashboards/${dashboard.id.id}`);
  // an empty dashboard opens in edit mode
  await page.getByRole('button', { name: /add widget/i }).first().click();
  const picker = page.locator('tb-dashboard-widget-select');
  await expect(picker.locator('mat-card').filter({ hasText: 'Charts' }).first()).toBeVisible({ timeout: 30_000 });
  await expect(picker.getByText(/IoT Hub/i)).toHaveCount(0);
  await expect(picker.getByText('Select widgets bundle')).toBeVisible();
  // "All widgets" with no match showed a link to IoT Hub
  await picker.locator('mat-card').filter({ hasText: 'All widgets' }).click();
  await picker.locator('.tb-widget-select-search input').fill(`no such widget ${tag}`);
  await expect(picker.getByText('No widgets found')).toBeVisible({ timeout: 30_000 });
  await expect(picker.getByText(/IoT Hub/i)).toHaveCount(0);
  expect(hubCalls).toEqual([]);
});

test('V9: the login page says that the account is locked', async ({ page }) => {
  const email = `e2e-locked-${tag}@example.com`; // unknown users are locked like real ones
  await page.goto('/login');
  await page.locator('input[formcontrolname="username"]').first().fill(email);
  await page.locator('input[formcontrolname="password"]').first().fill('wrong-password-1');
  for (let i = 0; i < 6; i++) {
    const answer = page.waitForResponse((r) => r.url().endsWith('/api/auth/login'));
    await page.getByRole('button', { name: /^(sign in|log ?in)$/i }).click();
    const res = await answer;
    expect(res.status()).toBe(i < 5 ? 401 : 429);
    if (i === 5) expect(Number(res.headers()['retry-after'])).toBeGreaterThan(0);
  }
  await expect(page.getByText(/account is locked/i).first()).toBeVisible();
});

test('V12: opening the site signed out logs no console error', async ({ page }) => {
  const errors: string[] = [];
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', (e) => errors.push(String(e)));
  await page.goto('/');
  await expect(page).toHaveURL(/\/login/);
  await expect(page.locator('tb-logo').first()).toBeVisible();
  await page.waitForTimeout(1500);
  expect(errors).toEqual([]);
});

test('V12: the pager of an empty table shows "0 of 0"', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/entities/assets');
  await expect(page.locator('.mat-mdc-paginator-range-label').first()).toHaveText(/^\s*0\s+of\s+0\s*$/);
});

test('V12: the alarms on Home change without a reload', async ({ page }) => {
  const api = await Api.login(admin.email, admin.password);
  const device = await api.post('/api/device', { name: `e2e-live-${tag}`, type: 'default' });
  await uiLogin(page, admin.email, admin.password);
  const queue = page.getByTestId('board-queue');
  const critical = page.locator('[data-testid="board-ladder"] [data-urgency="CRITICAL"] b');
  await expect(critical).toHaveText('0');
  const type = `Live alarm ${tag}`;
  await api.post('/api/alarm', { originator: device.id, type, severity: 'CRITICAL', acknowledged: false, cleared: false });
  await expect(queue.getByText(type)).toBeVisible({ timeout: 25_000 });
  await expect(critical).toHaveText('1');
  await api.dispose();
});