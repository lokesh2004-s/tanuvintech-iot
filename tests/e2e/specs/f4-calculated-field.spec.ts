// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// F4 Calculated field (docs/discovery/FLOWS.md F4; LEDGER L021, L055, L057, L074, L075, L189, L230). Calculated fields
// page (N21) → "Create new calculated field" → title, entity, type Simple, an argument from the argument pop-up (current
// entity, latest telemetry), expression, output key and decimals → saved with POST /api/calculatedField. Simulator
// telemetry then produces the computed value, which the device's Latest telemetry tab shows. Runs against
// `docker compose up` (deploy/docker-compose.yml).
import { expect, test } from '@playwright/test';
import { execFileSync, spawn } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Api, BASE_URL, createTenantWithAdmin, runTag, TenantAdmin, uiLogin } from '../lib/api';
import { clickPageAdd, dialog, pickEntity, tableRow } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

const SIM = join(__dirname, '..', '..', '..', 'simulator', 'bin', 'tvt-sim.mjs');
const tag = runTag();
const cfName = `Fahrenheit ${tag}`;
let admin: TenantAdmin;
let tmp: string;
let deviceId = '';
let deviceName = '';

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  tmp = mkdtempSync(join(tmpdir(), 'tvt-f4-'));
  const env = { ...process.env, TVT_SIM_TENANT_EMAIL: admin.email, TVT_SIM_TENANT_PASSWORD: admin.password };
  execFileSync(process.execPath, [SIM, 'seed', '--url', BASE_URL, '--count', '1', '--prefix', `e2e-f4-${tag}-`, '--out', join(tmp, 'devices.json')],
    { env, stdio: 'inherit' });
  const seeded = JSON.parse(readFileSync(join(tmp, 'devices.json'), 'utf8'));
  deviceId = seeded.devices[0].id;
  deviceName = seeded.devices[0].name;
});

test.afterAll(async () => {
  if (tmp) rmSync(tmp, { recursive: true, force: true });
});

test('empty state, and the type list offers Simple and Script only (L021, tvt_m7_cf_types)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/calculatedFields');
  await expect(page.getByText('No calculated fields found').first()).toBeVisible({ timeout: 30_000 });

  await page.getByRole('button', { name: 'Add calculated field' }).filter({ visible: true }).first().click();
  const items = page.getByRole('menuitem');
  await expect(items.filter({ hasText: 'Create new calculated field' })).toBeVisible();
  await expect(items.filter({ hasText: /IoT Hub/i })).toHaveCount(0);
  await items.filter({ hasText: 'Create new calculated field' }).click();

  const d = dialog(page);
  await d.getByRole('combobox', { name: 'Type', exact: true }).click();
  const options = page.locator('mat-option').filter({ visible: true });
  await expect(options).toHaveCount(2);
  await expect(options.nth(0)).toContainText('Simple');
  await expect(options.nth(1)).toContainText('Script');
  await page.keyboard.press('Escape');
  // validation: the add button stays disabled until the form is complete
  await expect(d.getByRole('button', { name: /^add$/i })).toBeDisabled();
  await d.getByRole('textbox', { name: 'Title', exact: true }).fill('x');
  await d.getByRole('textbox', { name: 'Title', exact: true }).fill('');
  await d.getByRole('textbox', { name: 'Title', exact: true }).blur();
  await expect(d.getByText('Title is required')).toBeVisible();
  await d.getByRole('button', { name: /^cancel$/i }).click();
});

test('create a Simple calculated field from the page; simulator telemetry → computed value (F4)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/calculatedFields');
  await expect(page.getByText('No calculated fields found').first()).toBeVisible({ timeout: 30_000 });
  await clickPageAdd(page, 'Add calculated field', 'Create new calculated field');

  const d = dialog(page);
  await d.getByRole('textbox', { name: 'Title', exact: true }).fill(cfName);
  await pickEntity(page, d, 'Device', deviceName);
  // type Simple is the default

  // the argument pop-up: current entity, latest telemetry, key, name, default
  await d.getByRole('button', { name: 'Add argument' }).click();
  const panel = page.locator('tb-calculated-field-argument-panel').filter({ visible: true });
  await expect(panel).toBeVisible();
  await panel.locator('input[formcontrolname="argumentName"]').fill('T');
  await expect(panel.getByText('Current entity').first()).toBeVisible();
  await expect(panel.getByText('Latest telemetry').first()).toBeVisible();
  const key = panel.locator('tb-entity-key-autocomplete input');
  // picking a key asks the server for the entity's keys (F4 step 3, L097)
  const keysQuery = page.waitForRequest(r => r.url().includes('/api/entitiesQuery/find/keys'), { timeout: 15_000 });
  await key.click();
  await key.fill('temperature');
  await keysQuery;
  await page.locator('mat-option').filter({ hasText: /^\s*temperature\s*$/ }).filter({ visible: true }).first().click()
    .catch(() => key.press('Enter'));
  await panel.locator('input[formcontrolname="defaultValue"]').fill('0');
  await panel.getByRole('button', { name: /^add$/i }).click();
  await expect(panel).toHaveCount(0);
  await expect(d.locator('tb-calculated-field-arguments-table')).toContainText('temperature');

  await d.locator('input[formcontrolname="expressionSIMPLE"]').fill('(T * 9/5) + 32');
  const output = d.locator('tb-calculate-field-output');
  await output.locator('input[formcontrolname="name"]').fill('temperatureF');
  await output.locator('input[formcontrolname="decimalsByDefault"]').fill('1');
  await expect(output.getByText('Process right away').first()).toBeVisible();

  const saved = page.waitForResponse(r => r.url().endsWith('/api/calculatedField') && r.request().method() === 'POST');
  await d.getByRole('button', { name: /^add$/i }).click();
  const res = await saved;
  expect(res.status()).toBe(200);
  const body = await res.json();
  // the observed F4 body shape
  expect(body.type).toBe('SIMPLE');
  expect(body.entityId.id).toBe(deviceId);
  expect(body.configuration.arguments.T.refEntityKey).toMatchObject({ key: 'temperature', type: 'TS_LATEST' });
  expect(body.configuration.output).toMatchObject({ type: 'TIME_SERIES', name: 'temperatureF', decimalsByDefault: 1 });
  await expect(tableRow(page, cfName)).toBeVisible();

  // simulator telemetry → computed value
  const env = { ...process.env, TVT_SIM_TENANT_EMAIL: admin.email, TVT_SIM_TENANT_PASSWORD: admin.password };
  const sim = spawn(process.execPath, [SIM, 'run', '--tokens', join(tmp, 'devices.json'), '--protocol', 'http', '--http', BASE_URL,
    '--rate', '1', '--duration', '20', '--keys', '2'], { env, stdio: 'ignore' });
  const api = await Api.login(admin.email, admin.password);
  try {
    let pair: { c: number; f: number } | undefined;
    await expect.poll(async () => {
      const v = await api.get(`/api/plugins/telemetry/DEVICE/${deviceId}/values/timeseries?keys=temperature,temperatureF`);
      if (!v.temperature?.length || !v.temperatureF?.length) return false;
      pair = { c: Number(v.temperature[0].value), f: Number(v.temperatureF[0].value) };
      return true;
    }, { timeout: 60_000 }).toBe(true);
    expect(Math.abs(pair!.f - (pair!.c * 9 / 5 + 32))).toBeLessThan(0.11);
  } finally {
    sim.kill();
  }

  // the computed key on the device's Latest telemetry tab
  await page.goto(`/entities/devices/${deviceId}`);
  await page.getByRole('tab', { name: 'Latest telemetry' }).click();
  await expect(page.locator('tb-attribute-table').getByText('temperatureF').first()).toBeVisible({ timeout: 30_000 });

  // and the device's Calculated fields tab lists it (L057)
  await page.getByRole('tab', { name: 'Calculated fields' }).click();
  await expect(page.locator('tb-calculated-fields-table').getByText(cfName).first()).toBeVisible();
  await api.dispose();
});
