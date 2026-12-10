// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// F1 Device provisioning + credentials (docs/discovery/FLOWS.md F1; LEDGER L238, L008, L011, L047, L051, L085–L090,
// L193, tvt_m2_device_token_hashing). Runs against `docker compose up` (deploy/docker-compose.yml).
import { expect, test } from '@playwright/test';
import { Api, createTenantWithAdmin, postTelemetry, runTag, TenantAdmin, uiLogin } from '../lib/api';
import { clickTableAdd, dialog, menuLabels, tableLoaded, tableRow } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

let admin: TenantAdmin;
const tag = runTag();
const profileName = `E2E profile ${tag}`;
const deviceName = `e2e-device-${tag}`;
let firstToken = '';

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
});

test('navigation shows only IN-scope items; hidden routes redirect home', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const labels = await menuLabels(page);
  for (const shown of ['Devices', 'Assets', 'Device profiles', 'Asset profiles', 'Customers', 'Gateways']) {
    expect(labels, `menu has ${shown}`).toContain(shown);
  }
  for (const hidden of ['IoT Hub', 'Mobile center', 'Version control', 'OTA updates', 'SCADA symbols', 'Edge management', 'AI models', 'Trendz']) {
    expect(labels.some(l => l.toLowerCase() === hidden.toLowerCase()), `menu hides ${hidden}`).toBeFalsy();
  }
  // no upstream GitHub badge in the toolbar
  await expect(page.locator('tb-github-badge')).toHaveCount(0);
  await page.goto('/iot-hub');
  await page.waitForURL(/\/home/);
  await page.goto('/features/otaUpdates');
  await page.waitForURL(/\/home/);
});

test('device profile: 3-step wizard with validation (L051)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/profiles/deviceProfiles');
  await tableLoaded(page);
  await clickTableAdd(page, 'Create new device profile');
  const dlg = dialog(page);
  await expect(dlg.getByText('Add device profile')).toBeVisible();
  // the three steps
  await expect(dlg.locator('.mat-step-label', { hasText: 'Device profile details' })).toBeVisible();
  await expect(dlg.locator('.mat-step-label', { hasText: 'Transport configuration' })).toBeVisible();
  await expect(dlg.locator('.mat-step-label', { hasText: 'Device provisioning' })).toBeVisible();
  // validation: Add with an empty name stays open and shows the error
  const add = dlg.getByRole('button', { name: /^Add$/ });
  await add.click();
  await expect(dlg.getByText('Name is required.')).toBeVisible();
  await expect(dlg).toBeVisible();
  await dlg.locator('input[formcontrolname="name"]').fill(profileName);
  await dlg.getByRole('button', { name: /Next: Transport configuration/ }).click();
  await dlg.getByRole('button', { name: /Next: Device provisioning/ }).click();
  await add.click();
  await expect(dlg).toBeHidden();
  await expect(tableRow(page, profileName)).toBeVisible();
});

test('device: create, token shown once, credentials work over HTTP (F1)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/entities/devices');
  await tableLoaded(page);
  // empty state on a new tenant
  await expect(page.getByText('No devices found')).toBeVisible();

  await clickTableAdd(page, 'Add new device');
  const dlg = dialog(page);
  await expect(dlg.getByText('Add new device')).toBeVisible();
  const add = dlg.getByRole('button', { name: /^Add$/ });
  await add.click();
  await expect(dlg.getByText('Name is required.')).toBeVisible();
  await dlg.locator('input[formcontrolname="name"]').fill(deviceName);
  // pick the profile created above
  const profileInput = dlg.locator('tb-device-profile-autocomplete input');
  await profileInput.fill(profileName);
  await page.getByRole('option', { name: profileName }).click();
  // visit the Credentials step: a secure token is pre-generated and must pass validation
  await dlg.getByRole('button', { name: /Next: Credentials/ }).click();
  const tokenInput = dlg.locator('tb-device-credentials input[formcontrolname="credentialsId"]');
  await expect(tokenInput).toHaveValue(/^[A-Za-z0-9]{24}$/);
  await tokenInput.fill('short');
  await tokenInput.blur();
  await expect(dlg.getByText(/Access token must be 16 to 256 characters/)).toBeVisible();
  await add.click();
  await expect(dlg.getByText(/Access token must be 16 to 256 characters/)).toBeVisible();
  await dlg.locator('tb-device-credentials button[aria-label="Generate"]').click().catch(async () => {
    await tokenInput.fill('');
    await dlg.locator('tb-device-credentials button[aria-label="Generate"]').click();
  });
  await expect(tokenInput).toHaveValue(/^[A-Za-z0-9]{24}$/);
  const chosenToken = await tokenInput.inputValue();
  await add.click();

  // "Device created. Let's check connectivity!" shows the token once
  const conn = dialog(page);
  await expect(conn.getByText("Device created. Let's check connectivity!")).toBeVisible();
  await expect(conn.getByTestId('tvt-token-value')).toHaveText(chosenToken);
  await expect(conn.locator('tb-markdown, .tb-markdown-view').first()).toContainText(chosenToken);
  firstToken = chosenToken;
  await conn.locator('mat-toolbar button:has(mat-icon:text-is("close"))').click();
  await expect(conn).toBeHidden();

  // the token works on the device API; a wrong one does not
  expect(await postTelemetry(firstToken, { temperature: 21.5 })).toBe(200);
  expect(await postTelemetry('wrong-token-' + tag, { temperature: 1 })).toBe(401);
  const api = await Api.login(admin.email, admin.password);
  const page1 = await api.get(`/api/tenant/devices?pageSize=10&page=0&textSearch=${deviceName}`);
  const deviceId = page1.data[0].id.id;
  await expect.poll(async () => {
    const ts = await api.get(`/api/plugins/telemetry/DEVICE/${deviceId}/values/timeseries?keys=temperature`);
    return ts.temperature?.[0]?.value;
  }, { timeout: 30_000 }).toBe('21.5');
  await api.dispose();
});

test('after the dialog closes the token stays hidden; a new token replaces it (L088)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/entities/devices');
  await tableLoaded(page);
  await tableRow(page, deviceName).click();
  const drawer = page.locator('tb-entity-details-panel');
  await expect(drawer).toBeVisible();
  // no "Copy access token" for a hidden token
  await expect(drawer.getByRole('button', { name: 'Copy access token' })).toHaveCount(0);

  // Check connectivity: placeholder instead of the token
  await drawer.getByRole('button', { name: 'Check connectivity' }).click();
  let dlg = dialog(page);
  await expect(dlg.getByTestId('tvt-token-hidden')).toBeVisible();
  await expect(dlg.getByTestId('tvt-token-value')).toHaveCount(0);
  await expect(dlg.locator('tb-markdown, .tb-markdown-view').first()).toContainText('YOUR_ACCESS_TOKEN');
  await expect(dlg.locator('tb-markdown, .tb-markdown-view').first()).not.toContainText(firstToken);
  await dlg.locator('mat-toolbar button:has(mat-icon:text-is("close"))').click();

  // Manage credentials: the field shows the mask and the hint; saving unchanged keeps the token
  await drawer.getByRole('button', { name: 'Manage credentials' }).click();
  dlg = dialog(page);
  const tokenInput = dlg.locator('tb-device-credentials input[formcontrolname="credentialsId"]');
  await expect(tokenInput).toHaveValue(/^tvt-hidden:/);
  await expect(dlg.getByText(/stored hashed and can't be shown again/)).toBeVisible();
  await dlg.locator('tb-device-credentials button[aria-label="Generate"]').click();
  await expect(tokenInput).toHaveValue(/^[A-Za-z0-9]{24}$/);
  const newToken = await tokenInput.inputValue();
  await dlg.getByRole('button', { name: /^Save$/ }).click();
  await expect(dlg).toBeHidden();

  expect(await postTelemetry(newToken, { temperature: 22 })).toBe(200);
  expect(await postTelemetry(firstToken, { temperature: 23 })).toBe(401);
});
