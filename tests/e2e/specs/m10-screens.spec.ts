// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M10 ledger closure: the in-scope screens and drawers that no earlier milestone walked.
// Gateways (L009, L109), Assets (L010, L048), Asset profiles (L012), Entity views (L013), Images (L025),
// Scripts (L027), Files (L028), Two-factor authentication (L029), Settings (L037, L052), User menu (L046) and the
// device, customer and user drawers (L047, L049, L050).
// Runs against `docker compose up` (deploy/docker-compose.yml).
import { expect, Locator, Page, test } from '@playwright/test';
import { activate, Api, createTenantWithAdmin, newPassword, postTelemetry, runTag, sysadmin, TenantAdmin, uiLogin } from '../lib/api';
import { clickTableAdd, dialog, pickEntity, pickOption, tableLoaded, tableRow } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

let admin: TenantAdmin;
let api: Api;
const tag = runTag();
const deviceName = `Screen device ${tag}`;
const customerTitle = `Screen customer ${tag}`;
const customerUserEmail = `e2e-screen-${tag}@example.com`;
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  api = await Api.login(admin.email, admin.password);
  const token = `screen${tag}`.padEnd(20, 'x').slice(0, 20);
  const device = await api.post(`/api/device?accessToken=${token}`, { name: deviceName, type: 'default' });
  expect(await postTelemetry(token, { temperature: 21.5 })).toBe(200);
  await api.post(`/api/plugins/telemetry/DEVICE/${device.id.id}/attributes/SERVER_SCOPE`, { site: 'north' });
  const customer = await api.post('/api/customer', { title: customerTitle });
  const user = await api.post('/api/user?sendActivationMail=false', {
    authority: 'CUSTOMER_USER', customerId: customer.id, email: customerUserEmail, firstName: 'Screen', lastName: 'User'
  });
  const link = await (await api.ctx.get(`/api/user/${user.id.id}/activationLink`)).text();
  await activate(link, newPassword());
});

test.afterAll(async () => {
  await api?.dispose();
});

const drawerOf = (page: Page): Locator => page.locator('tb-entity-details-panel').filter({ visible: true });

async function openRow(page: Page, text: string): Promise<Locator> {
  await tableRow(page, text).click();
  const drawer = drawerOf(page);
  await expect(drawer.getByText(text).first()).toBeVisible();
  return drawer;
}

/** The drawer shows exactly these tabs, and each one opens its own content without an error message. */
async function walkTabs(page: Page, drawer: Locator, tabs: Record<string, string>): Promise<void> {
  await expect(drawer.getByRole('tab')).toHaveText(Object.keys(tabs));
  for (const [tab, content] of Object.entries(tabs)) {
    await drawer.getByRole('tab', { name: tab, exact: true }).click();
    await expect(drawer.getByRole('tab', { name: tab, exact: true })).toHaveAttribute('aria-selected', 'true');
    await expect(drawer.locator(content).filter({ visible: true }).first(), `${tab}: ${content}`).toBeVisible();
    await expect(page.locator('.tb-toast.error-toast, tb-toast-panel .error-toast')).toHaveCount(0);
  }
}

async function addDialog(page: Page): Promise<{ dlg: Locator; add: Locator }> {
  await clickTableAdd(page);
  const dlg = dialog(page);
  return { dlg, add: dlg.getByRole('button', { name: /^Add$/ }) };
}

test('asset profile, asset and the asset drawer (L010, L012, L048)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/profiles/assetProfiles');
  await tableLoaded(page);
  await expect(tableRow(page, 'default')).toBeVisible();
  const profileName = `Building ${tag}`;
  await clickTableAdd(page);
  await page.getByRole('menuitem', { name: 'Create new asset profile' }).click({ timeout: 3_000 }).catch(() => undefined);
  let dlg = dialog(page);
  await dlg.locator('input[formcontrolname="name"]').fill(profileName);
  await dlg.getByRole('button', { name: /^Add$/ }).click();
  await expect(dlg).toBeHidden();
  await expect(tableRow(page, profileName)).toBeVisible();

  await page.goto('/entities/assets');
  await tableLoaded(page);
  await clickTableAdd(page);
  await page.getByRole('menuitem', { name: 'Add new asset' }).click({ timeout: 3_000 }).catch(() => undefined);
  dlg = dialog(page);
  const add = dlg.getByRole('button', { name: /^Add$/ });
  const name = dlg.locator('input[formcontrolname="name"]');
  await name.fill('x');
  await name.fill('');
  await name.blur();
  await expect(dlg.getByText('Name is required.')).toBeVisible();
  await name.fill(`Plant ${tag}`);
  const profile = dlg.locator('tb-asset-profile-autocomplete input');
  await profile.click();
  await profile.fill(profileName);
  await page.locator('mat-option').filter({ hasText: profileName }).filter({ visible: true }).first().click();
  await add.click();
  await expect(dlg).toBeHidden();
  await expect(tableRow(page, `Plant ${tag}`)).toContainText(profileName);

  const drawer = await openRow(page, `Plant ${tag}`);
  await walkTabs(page, drawer, {
    Details: 'tb-asset', Attributes: 'tb-attribute-table', 'Latest telemetry': 'tb-attribute-table',
    'Calculated fields': 'tb-calculated-fields-table, tb-entities-table', 'Alarm rules': 'tb-alarm-rules-table, tb-entities-table',
    Alarms: 'tb-alarm-table', Events: 'tb-event-table', Relations: 'tb-relation-table', 'Audit logs': 'tb-audit-log-table'
  });
});

test('device drawer: every tab, no out-of-scope tab (L047)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/entities/devices');
  await tableLoaded(page);
  const drawer = await openRow(page, deviceName);
  await drawer.getByRole('tab', { name: 'Latest telemetry' }).click();
  await expect(drawer.getByText('temperature')).toBeVisible();
  await expect(drawer.getByText('21.5')).toBeVisible();
  await drawer.getByRole('tab', { name: 'Attributes', exact: true }).click();
  await pickOption(page, drawer.locator('tb-attribute-table mat-select').filter({ visible: true }).first(), 'Server attributes');
  await expect(drawer.getByText('north')).toBeVisible();
  await walkTabs(page, drawer, {
    Details: 'tb-device', Attributes: 'tb-attribute-table', 'Latest telemetry': 'tb-attribute-table',
    'Calculated fields': 'tb-calculated-fields-table, tb-entities-table', 'Alarm rules': 'tb-alarm-rules-table, tb-entities-table',
    Alarms: 'tb-alarm-table', Events: 'tb-event-table', Relations: 'tb-relation-table', 'Audit logs': 'tb-audit-log-table'
  });
});

test('entity view: create for a device, drawer, read through the view (L013)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/entities/entityViews');
  await tableLoaded(page);
  const { dlg, add } = await addDialog(page);
  const viewName = `View ${tag}`;
  await dlg.locator('input[formcontrolname="name"]').fill(viewName);
  const type = dlg.locator('tb-entity-subtype-autocomplete input');
  await type.fill('shared');
  await page.keyboard.press('Tab');
  await pickEntity(page, dlg, 'Device', deviceName);
  const keys = dlg.locator('tb-entity-keys-list[formcontrolname="timeseries"] input');
  await keys.click();
  await keys.fill('temperature');
  await keys.press('Enter');
  await dlg.getByText('Add entity view').click(); // closes the key list
  await add.click();
  await expect(dlg).toBeHidden();
  await expect(tableRow(page, viewName)).toBeVisible();

  const drawer = await openRow(page, viewName);
  for (const tab of ['Details', 'Attributes', 'Latest telemetry', 'Alarms', 'Events', 'Relations', 'Audit logs']) {
    await expect(drawer.getByRole('tab', { name: tab, exact: true })).toBeVisible();
  }
  await expect(drawer.getByRole('tab', { name: 'Version control' })).toHaveCount(0);
  await drawer.getByRole('tab', { name: 'Latest telemetry' }).click();
  await expect(drawer.getByText('21.5')).toBeVisible();
});

test('customer and user drawers (L049, L050)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/customers');
  await tableLoaded(page);
  let drawer = await openRow(page, customerTitle);
  await walkTabs(page, drawer, {
    Details: 'tb-customer', Attributes: 'tb-attribute-table', 'Latest telemetry': 'tb-attribute-table',
    'Alarm rules': 'tb-alarm-rules-table, tb-entities-table', Alarms: 'tb-alarm-table', Events: 'tb-event-table',
    Relations: 'tb-relation-table', 'Audit logs': 'tb-audit-log-table'
  });

  await page.goto('/customers');
  await tableLoaded(page);
  await tableRow(page, customerTitle).locator('button:has(tb-icon:text-is("account_circle"))').filter({ visible: true }).first().click();
  await page.waitForURL(/\/customers\/[^/]+\/users/);
  await tableLoaded(page);
  drawer = await openRow(page, customerUserEmail);
  await walkTabs(page, drawer, {
    Details: 'tb-user', Attributes: 'tb-attribute-table', 'Latest telemetry': 'tb-attribute-table',
    Relations: 'tb-relation-table', 'Audit logs': 'tb-audit-log-table'
  });
});

test('images, scripts and files: upload and list (L025, L027, L028)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/resources/images');
  await page.getByRole('button', { name: 'Upload image' }).filter({ visible: true }).first().click();
  let dlg = dialog(page);
  await dlg.locator('input[type="file"]').setInputFiles({ name: `pixel-${tag}.png`, mimeType: 'image/png', buffer: PNG });
  await dlg.locator('input[formcontrolname="title"]').fill(`Pixel ${tag}`);
  await dlg.getByRole('button', { name: /^Upload$/ }).click();
  await expect(dlg).toBeHidden();
  await expect(page.getByText(`Pixel ${tag}`).filter({ visible: true }).first()).toBeVisible();

  await page.goto('/resources/javascript-library');
  await tableLoaded(page);
  await clickTableAdd(page);
  dlg = dialog(page);
  await dlg.locator('input[formcontrolname="title"]').fill(`Script ${tag}`);
  await pickOption(page, dlg.locator('mat-select[formcontrolname="resourceSubType"]'), 'Extension');
  await dlg.locator('input[type="file"]').first().setInputFiles({
    name: `ext-${tag}.js`, mimeType: 'text/javascript', buffer: Buffer.from('self.tvtE2e = 1;\n')
  });
  await dlg.getByRole('button', { name: /^Add$/ }).click();
  await expect(dlg).toBeHidden();
  await expect(tableRow(page, `Script ${tag}`)).toBeVisible();

  await page.goto('/resources/resources-library');
  await tableLoaded(page);
  await clickTableAdd(page);
  dlg = dialog(page);
  await pickOption(page, dlg.locator('mat-select[formcontrolname="resourceType"]'), 'General');
  await dlg.locator('input[formcontrolname="title"]').fill(`File ${tag}`);
  await dlg.locator('input[type="file"]').first().setInputFiles({
    name: `notes-${tag}.txt`, mimeType: 'text/plain', buffer: Buffer.from('hello')
  });
  await dlg.getByRole('button', { name: /^Add$/ }).click();
  await expect(dlg).toBeHidden();
  await expect(tableRow(page, `File ${tag}`)).toBeVisible();
});

test('gateways page shows the bundled dashboard (L009, L109)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const loaded = page.waitForResponse(r => r.url().includes('/api/resource/dashboard/system/gateways_dashboard.json'));
  await page.goto('/entities/gateways');
  expect((await loaded).status()).toBe(200);
  await expect(page.locator('tb-dashboard-page tb-widget').filter({ visible: true }).first()).toBeVisible({ timeout: 60_000 });
  await expect(page.locator('body')).not.toContainText(/thingsboard/i);
});

test('settings: only the Home tab; a home dashboard replaces the Home page (L037, L052)', async ({ page }) => {
  const dash = await api.post('/api/dashboard', { title: `Home dash ${tag}`, configuration: {} });
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/settings');
  await page.waitForURL(/\/settings\/home/);
  for (const out of ['Repository', 'Auto-commit', 'AI models', 'Mail server', 'Trendz']) {
    await expect(page.locator('tvt-nav, tb-router-tabs').getByText(out)).toHaveCount(0);
  }
  const input = page.locator('tb-dashboard-autocomplete input');
  await input.click();
  await input.fill(`Home dash ${tag}`);
  await page.locator('mat-option').filter({ hasText: `Home dash ${tag}` }).filter({ visible: true }).first().click();
  await page.getByRole('button', { name: /^Save$/ }).click();
  await expect.poll(async () => (await api.get('/api/tenant/dashboard/home/info')).dashboardId?.id).toBe(dash.id.id);
  await page.goto('/home');
  await expect(page.locator('tb-dashboard-page')).toBeVisible();
  await expect(page.getByTestId('tvt-home')).toHaveCount(0);
  await api.post('/api/tenant/dashboard/home/info', { dashboardId: null, hideDashboardToolbar: true });
  await page.goto('/home');
  await expect(page.getByTestId('tvt-home')).toBeVisible();
});

test('system administrator: own Home page with server load, counts and newest tenants', async ({ page }) => {
  const s = sysadmin();
  await uiLogin(page, s.email, s.password);
  await page.goto('/home');
  const home = page.getByTestId('tvt-system-home');
  await expect(home).toBeVisible();
  await expect(home.getByTestId('section-loading')).toHaveCount(0);
  await expect(home.getByTestId('section-error')).toHaveCount(0);
  await expect(home.getByTestId('system-server')).toContainText(/Memory\s*\d+%/);
  await expect(home.getByTestId('system-counts')).toContainText('Tenant profiles');
  await expect(home.getByTestId('system-messages').locator('.tvt-days span')).toHaveCount(30);
  await expect(page.locator('body')).not.toContainText(/thingsboard|community grant|switch to pe/i);
  await home.getByTestId('system-tenants').locator('li a').first().click();
  await page.waitForURL(/\/tenants\/[0-9a-f-]{36}/);
  await page.goto('/home');
  await home.getByRole('link', { name: 'Add a tenant' }).click();
  await expect(dialog(page)).toContainText('Add tenant');
});

test('editors offer no version control (D9)', async ({ page }) => {
  const chains = await api.get('/api/ruleChains?pageSize=10&page=0');
  const dash = await api.post('/api/dashboard', { title: `Editor dash ${tag}`, configuration: {} });
  await uiLogin(page, admin.email, admin.password);
  await page.goto(`/ruleChains/${chains.data[0].id.id}`);
  await expect(page.locator('.tb-rulechain').first()).toBeVisible();
  await expect(page.locator('.version-control-button')).toHaveCount(0);
  await page.goto(`/dashboards/${dash.id.id}`);
  // an empty dashboard opens in edit mode
  await expect(page.getByRole('button', { name: /^Cancel$/ }).filter({ visible: true }).first()).toBeVisible();
  await expect(page.locator('tb-dashboard-page').getByRole('button', { name: /version/i })).toHaveCount(0);
  await expect(page.locator('tb-dashboard-page button mat-icon').filter({ hasText: /^history$/ })).toHaveCount(0);
});

test('two-factor settings offer authenticator apps only (L029)', async ({ page }) => {
  const sys = await Api.sysadmin();
  const creds = sysadmin();
  await uiLogin(page, creds.email, creds.password);
  await page.goto('/security-settings/2fa');
  await expect(page.getByText('Available providers')).toBeVisible();
  const providers = page.locator('[formarrayname="providers"] mat-expansion-panel');
  await expect(providers).toHaveCount(1);
  await expect(providers).toContainText('Authenticator app');
  await expect(page.getByText('SMS', { exact: true })).toHaveCount(0);
  await expect(page.getByText('Backup code', { exact: true })).toHaveCount(0);
  const refused = await sys.ctx.post('/api/2fa/settings', {
    data: { providers: [{ providerType: 'SMS', smsVerificationMessageTemplate: '${code}', verificationCodeLifetime: 60 }],
      totalAllowedTimeForVerification: 600, minVerificationCodeSendPeriod: 5 }
  });
  expect(refused.status(), 'the server refuses SMS').toBe(400);
  await sys.dispose();
});

test('top menu and card lists: keyboard, sorting, selection, table switch', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const area = page.locator('tvt-nav button.tvt-area').filter({ hasText: 'Equipment' });
  await area.focus();
  await page.keyboard.press('Enter');
  await expect(area).toHaveAttribute('aria-expanded', 'true');
  await page.keyboard.press('Escape');
  await expect(area).toHaveAttribute('aria-expanded', 'false');
  await area.click();
  await page.locator('tvt-nav .tvt-panel a').filter({ hasText: 'Devices' }).click();
  await page.waitForURL(/\/entities\/devices/);
  await expect(page.locator('tvt-nav .tvt-panel')).toHaveCount(0);
  await expect(area).toHaveClass(/active/);

  const cards = page.locator('tb-entities-table .tvt-cards');
  await expect(cards).toBeVisible();
  const card = tableRow(page, deviceName);
  await expect(card.locator('.mat-column-deviceProfileName')).toHaveText('default');
  await expect(card.locator('.mat-column-deviceProfileName')).toHaveAttribute('data-label', 'Device profile');
  await page.locator('mat-header-cell.mat-column-name').click();
  await expect(page.locator('mat-header-cell.mat-column-name')).toHaveAttribute('aria-sort', 'ascending');
  await card.locator('mat-checkbox').click();
  await expect(page.getByText('1 device selected')).toBeVisible();
  await card.locator('mat-checkbox').click();

  await page.getByRole('button', { name: 'Show as table' }).click();
  await expect(cards).toHaveCount(0);
  await page.reload();
  await expect(tableRow(page, deviceName)).toBeVisible();
  await expect(cards).toHaveCount(0);
  await page.getByRole('button', { name: 'Show as cards' }).click();
  await expect(cards).toBeVisible();

  await page.setViewportSize({ width: 390, height: 800 });
  await page.locator('button#main').click();
  await page.locator('tvt-nav .tvt-stacked a').filter({ hasText: 'Assets' }).click();
  await page.waitForURL(/\/entities\/assets/);
  await expect(page.locator('tvt-nav')).toBeHidden();
});

test('user menu: account and log out (L046)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const menu = page.locator('tb-user-menu').filter({ visible: true }).first();
  await expect(menu).toContainText('E2E Admin');
  await expect(menu).toContainText('Tenant administrator');
  await menu.locator('button').click();
  await expect(page.getByRole('menuitem')).toHaveCount(2);
  await page.getByRole('menuitem', { name: 'Account' }).click();
  await page.waitForURL(/\/account/);
  await menu.locator('button').click();
  await page.getByRole('menuitem', { name: 'Logout' }).click();
  await page.waitForURL(/\/login/);
  await page.goto('/entities/devices');
  await page.waitForURL(/\/login/);
});
