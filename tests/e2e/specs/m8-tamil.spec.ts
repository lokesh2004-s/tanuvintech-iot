// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M8 Tamil locale: the language switch in the profile persists per user; Home, Devices, Dashboards, Alarms,
// Rule chains and Calculated fields show no raw keys, no untranslated en_US strings and no clipped controls.
// The Home page (docs/HOME.md) is checked in English and in Tamil, with its empty and error states.
// Runs against `docker compose up` (deploy/docker-compose.yml).
import { expect, Page, test } from '@playwright/test';
import { Api, createTenantWithAdmin, runTag, TenantAdmin, uiLogin } from '../lib/api';
import { hasTamil, localeFindings, LocaleFinding } from '../lib/i18n';
import { tableLoaded } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

let admin: TenantAdmin;
const tag = runTag();

const WALK: { name: string; path: string; ready: (p: Page) => Promise<void> }[] = [
  { name: 'Home', path: '/home', ready: async (p) => { await expect(p.getByTestId('tvt-home')).toBeVisible(); await sectionsLoaded(p); } },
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

async function sectionsLoaded(page: Page): Promise<void> {
  await expect(page.getByTestId('section-loading')).toHaveCount(0, { timeout: 30_000 });
}

function report(findings: LocaleFinding[]): string {
  return findings.map((f) => `${f.kind} [${f.where}] ${f.text}`).join('\n');
}

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
});

test('Home page in English: a new tenant sees the setup path and the empty states', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await expect(page.getByTestId('tvt-home')).toBeVisible();
  await sectionsLoaded(page);
  await expect(page.getByTestId('board-headline')).toHaveText('Ready for your first device');
  await expect(page.getByTestId('board-reporting')).toHaveText('0 of 0 devices are sending data');
  await expect(page.getByTestId('board-queue')).toContainText('Alarms and devices that stop sending data will show up here.');
  await expect(page.getByTestId('board-screens')).toContainText('Dashboards you open or star are kept here.');
  // control for the Tamil walk below: in English the same detector must find en_US strings on this page
  const control = await localeFindings(page, 'Home (English control)');
  expect(control.filter((f) => f.kind === 'english').length, 'detector finds en_US text').toBeGreaterThan(10);
  expect(control.filter((f) => f.kind !== 'english'), report(control)).toEqual([]);
  // the first stage is next and has the only button; it opens the Add device dialog
  const setup = page.getByTestId('board-setup');
  await expect(setup.locator('li')).toHaveCount(4);
  await expect(setup.locator('[data-state="next"]')).toHaveAttribute('data-stage', 'connect');
  await expect(setup.getByRole('link')).toHaveCount(1);
  await setup.getByRole('link', { name: 'Register a device' }).click();
  await expect(page).toHaveURL(/\/entities\/devices/);
  await expect(page.locator('mat-dialog-container').last()).toBeVisible();
});

test('Home page with data: ranked queue, share of devices, setup progress and screens', async ({ page }) => {
  const api = await Api.login(admin.email, admin.password);
  const quiet = await api.post('/api/device', { name: `m8-device-a-${tag}`, type: 'default' });
  await api.post('/api/device', { name: `m8-device-b-${tag}`, type: 'default' });
  for (const severity of ['WARNING', 'CRITICAL']) {
    await api.post('/api/alarm', { originator: quiet.id, type: `${severity} ${tag}`, severity, acknowledged: false, cleared: false });
  }
  const dash = await api.post('/api/dashboard', { title: `m8-screen-${tag}`, configuration: {} });
  await api.get(`/api/user/dashboards/${dash.id.id}/STAR`);
  await uiLogin(page, admin.email, admin.password);
  await sectionsLoaded(page);
  await expect(page.getByTestId('board-headline')).toHaveText('4 things need a look');
  await expect(page.getByTestId('board-reporting')).toHaveText('0 of 2 devices are sending data');
  const rows = page.getByTestId('board-queue').locator('li');
  await expect(rows).toHaveCount(4);
  expect(await rows.evaluateAll((els) => els.map((e) => e.getAttribute('data-urgency')))).toEqual(['CRITICAL', 'QUIET', 'QUIET', 'WARNING']);
  await expect(rows.nth(1)).toContainText(`m8-device-a-${tag}`);
  await expect(page.getByTestId('board-setup').locator('[data-stage="show"]')).toHaveAttribute('data-state', 'done');
  await expect(page.getByTestId('board-screens').getByRole('link', { name: `m8-screen-${tag}` })).toHaveAttribute('href', `/dashboards/${dash.id.id}`);
  await rows.nth(1).getByRole('link').click();
  await expect(page).toHaveURL(new RegExp(`/entities/devices/(all/)?${quiet.id.id}`));
  await api.dispose();
});

test('Home page: a part that fails says so and can be loaded again', async ({ page }) => {
  let broken = true;
  await page.route('**/api/user/dashboards', (r) => broken ? r.fulfill({ status: 500, body: '{}' }) : r.continue());
  await uiLogin(page, admin.email, admin.password);
  const screens = page.getByTestId('board-screens');
  await expect(screens.getByTestId('section-error')).toContainText('This part could not be loaded.');
  await expect(page.getByTestId('board-headline')).toBeVisible();
  broken = false;
  await screens.getByRole('button', { name: 'Try again' }).click();
  await expect(screens.getByTestId('section-error')).toHaveCount(0);
  await expect(screens).toContainText(`m8-screen-${tag}`);
});

test('a browser set to Tamil still gets English until the user chooses Tamil', async ({ browser }) => {
  const context = await browser.newContext({ locale: 'ta-IN' });
  const page = await context.newPage();
  await uiLogin(page, admin.email, admin.password);
  await expect(page.locator('html')).toHaveAttribute('lang', 'en-US');
  await expect(page.getByTestId('board-queue')).toContainText('Look at these first');
  await context.close();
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
  await expect(page.locator('tvt-nav')).toContainText('முகப்பு');
});

test('Tamil walk: no raw keys, no English leftovers, nothing clipped', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const all: LocaleFinding[] = [];
  for (const step of WALK) {
    await page.goto(step.path);
    await step.ready(page);
    // the page shows English until the Tamil file has arrived
    await expect(page.locator('tvt-nav')).toContainText('முகப்பு');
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

test('Tamil Home: headline, setup path and time in Tamil', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await sectionsLoaded(page);
  await expect(page.getByTestId('board-headline')).toHaveText('4 விஷயங்களைக் கவனிக்க வேண்டும்');
  await expect(page.getByTestId('board-setup')).toContainText('அடுத்து இதைச் செய்யவும்');
  const readAt = await page.locator('.tvt-read-at').innerText();
  expect(hasTamil(readAt), `time line in Tamil: ${readAt}`).toBeTruthy();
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
