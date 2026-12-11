// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M8 Tamil locale: the language switch in the profile persists per user; Home, Devices, Dashboards, Alarms,
// Rule chains and Calculated fields show no raw keys, no untranslated en_US strings and no clipped controls.
// The Home page cards (N1, LEDGER L001) are checked in English and in Tamil, with their empty states.
// Runs against `docker compose up` (deploy/docker-compose.yml).
import { expect, Page, test } from '@playwright/test';
import { Api, createTenantWithAdmin, runTag, TenantAdmin, uiLogin } from '../lib/api';
import { hasTamil, localeFindings, LocaleFinding } from '../lib/i18n';
import { tableLoaded } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

let admin: TenantAdmin;
const tag = runTag();

const WALK: { name: string; path: string; ready: (p: Page) => Promise<void> }[] = [
  { name: 'Home', path: '/home', ready: async (p) => { await expect(p.getByTestId('tvt-home')).toBeVisible(); await waitCards(p); } },
  { name: 'Devices', path: '/entities/devices', ready: tableLoaded },
  { name: 'Dashboards', path: '/dashboards', ready: tableLoaded },
  { name: 'Alarms', path: '/alarms/alarms', ready: headerRow('tb-alarm-table') },
  { name: 'Rule chains', path: '/ruleChains', ready: tableLoaded },
  { name: 'Calculated fields', path: '/calculatedFields', ready: headerRow('tb-calculated-fields-table, tb-entities-table') },
];

/** A table page is ready when its header row shows (the host elements have no box of their own). */
function headerRow(host: string): (p: Page) => Promise<void> {
  return async (p) => {
    await expect(p.locator(host).locator('.mat-mdc-header-row, mat-header-row').first()).toBeVisible({ timeout: 30_000 });
  };
}

async function waitCards(page: Page): Promise<void> {
  await expect(page.getByTestId('card-loading')).toHaveCount(0, { timeout: 30_000 });
}

function report(findings: LocaleFinding[]): string {
  return findings.map((f) => `${f.kind} [${f.where}] ${f.text}`).join('\n');
}

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
});

test('Home page in English: every in-scope card with its empty state (N1, L001)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await expect(page.getByTestId('tvt-home')).toBeVisible();
  await waitCards(page);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(/^Good (morning|afternoon|evening), E2E$/);
  for (const card of ['alarms', 'dashboards', 'devices', 'activity', 'get-started', 'notifications', 'quick-links', 'usage']) {
    await expect(page.getByTestId(`card-${card}`), card).toBeVisible();
  }
  await expect(page.getByTestId('card-error')).toHaveCount(0);
  // control for the Tamil walk below: in English the same detector must find en_US strings on this page
  const control = await localeFindings(page, 'Home (English control)');
  expect(control.filter((f) => f.kind === 'english').length, 'detector finds en_US text').toBeGreaterThan(10);
  expect(control.filter((f) => f.kind !== 'english'), report(control)).toEqual([]);
  // a new tenant: empty states, nothing done yet
  await expect(page.getByTestId('card-devices')).toContainText('No devices yet. Add a device to start collecting data.');
  await expect(page.getByTestId('card-alarms')).toContainText('No alarm rules yet. Add a rule to see its alarms here.');
  await expect(page.getByTestId('card-dashboards')).toContainText('You have not opened a dashboard yet.');
  await expect(page.getByTestId('card-get-started')).toContainText('0 of 6 done');
  await expect(page.getByText('No active alarms').first()).toBeVisible();
  // the add buttons open the right pages
  await expect(page.getByTestId('card-devices').getByRole('link', { name: 'Add device' })).toHaveAttribute('href', /\/entities\/devices\/all\?action=add/);
  await expect(page.getByTestId('card-dashboards').getByRole('link', { name: 'Add dashboard' })).toHaveAttribute('href', /\/dashboards\/all\?action=add/);
  // marking a step done persists for the user (reload)
  await page.locator('[data-step="customer"] mat-checkbox input').check();
  await expect(page.getByTestId('card-get-started')).toContainText('1 of 6 done');
  await page.reload();
  await waitCards(page);
  await expect(page.getByTestId('card-get-started')).toContainText('1 of 6 done');
});

test('Home page with data: device counts, active filter and the device table', async ({ page }) => {
  const api = await Api.login(admin.email, admin.password);
  await api.post('/api/device', { name: `m8-device-a-${tag}`, type: 'default' });
  await api.post('/api/device', { name: `m8-device-b-${tag}`, type: 'default' });
  await api.dispose();
  await uiLogin(page, admin.email, admin.password);
  await waitCards(page);
  const devices = page.getByTestId('card-devices');
  await expect(devices.locator('.tvt-count')).toHaveText('2');
  await expect(devices.locator('table tr[mat-row], table tr.mat-mdc-row')).toHaveCount(2);
  await expect(devices).toContainText(`m8-device-a-${tag}`);
  await devices.getByRole('button', { name: /Active\s+0/ }).click();
  await expect(devices).toContainText('No devices in this state.');
  // marks are kept per browser (tvt_m8_home_skipped): a new browser context sees only what the data proves
  await expect(page.getByTestId('card-get-started')).toContainText('1 of 6 done');
  await expect(page.getByTestId('card-usage')).toContainText('Devices');
});

test('language switch: Tamil is chosen in the profile and persists for the user', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/profile');
  const select = page.locator('mat-select[formcontrolname="language"]');
  await select.click();
  await page.locator('mat-option').filter({ hasText: 'தமிழ் (இந்தியா)' }).click();
  await page.locator('form button[type="submit"]').click();
  await expect(page.locator('html')).toHaveAttribute('lang', 'ta-IN');
  // stored on the user: a new session in a fresh browser context comes up in Tamil
  const api = await Api.login(admin.email, admin.password);
  const user = await api.get('/api/auth/user');
  expect(user.additionalInfo.lang).toBe('ta_IN');
  await api.dispose();
  await page.context().clearCookies();
  await page.evaluate(() => localStorage.clear());
  await uiLogin(page, admin.email, admin.password);
  await expect(page.locator('html')).toHaveAttribute('lang', 'ta-IN');
  await expect(page.locator('tb-side-menu')).toContainText('முகப்பு');
});

test('Tamil walk: no raw keys, no English leftovers, nothing clipped', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const all: LocaleFinding[] = [];
  for (const step of WALK) {
    await page.goto(step.path);
    await step.ready(page);
    await page.waitForTimeout(500);
    all.push(...await localeFindings(page, step.name));
  }
  // menus and a dialog: the user menu and the Add device dialog
  await page.goto('/entities/devices');
  await tableLoaded(page);
  await page.locator('tb-user-menu button').first().click();
  all.push(...await localeFindings(page, 'User menu'));
  await page.keyboard.press('Escape');
  await page.locator('tb-entities-table mat-toolbar button:has(mat-icon:text-is("add"))').filter({ visible: true }).first().click();
  const menuItem = page.getByRole('menuitem').first();
  if (await menuItem.isVisible().catch(() => false)) {
    await menuItem.click();
  }
  await expect(page.locator('mat-dialog-container').last()).toBeVisible();
  all.push(...await localeFindings(page, 'Add device dialog'));
  expect(all, report(all)).toEqual([]);
});

test('Tamil Home: greeting, cards and dates in Tamil', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await waitCards(page);
  await expect(page.getByRole('heading', { level: 1 })).toContainText(/வணக்கம், E2E/);
  const date = await page.locator('.tvt-home-date').innerText();
  expect(hasTamil(date), `date in Tamil: ${date}`).toBeTruthy();
  await expect(page.getByTestId('card-get-started')).toContainText('6-இல் 1 முடிந்தது');
  await expect(page.getByTestId('card-dashboards')).toContainText('நீங்கள் இன்னும் எந்த டாஷ்போர்டையும் திறக்கவில்லை.');
});

test.afterAll(async () => {
  // back to English for anyone reusing the tenant by hand
  const api = await Api.login(admin.email, admin.password);
  const user = await api.get('/api/auth/user');
  if (user.additionalInfo?.lang) {
    delete user.additionalInfo.lang;
    await api.post('/api/user', user);
  }
  await api.dispose();
});
