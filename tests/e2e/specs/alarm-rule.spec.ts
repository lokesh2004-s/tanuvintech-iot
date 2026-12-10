// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Alarm rule from the UI → alarm → bell (LEDGER L056, L062, L063, L190; unk_e36394a40873: the save request
// POST /api/alarm/rule follows the CE 4.3 reference; designed and tested in Tanuvintech, never observed on the reference).
// Alarms → Alarm rules → "Create new alarm rule": alarm type, entity, argument, a trigger condition built with the
// condition and argument-filter editors, a clear condition → simulator telemetry raises the alarm → bell notification
// (M6 notification rule, ALARM trigger) and email in Mailpit → a normal reading clears it.
import { expect, Page, request, test } from '@playwright/test';
import { ChildProcess, execFileSync, spawn } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Api, BASE_URL, createTenantWithAdmin, postTelemetry, runTag, TenantAdmin, uiLogin } from '../lib/api';
import { clickPageAdd, dialog, pickEntity, pickOption, tableRow } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

const SIM = join(__dirname, '..', '..', '..', 'simulator', 'bin', 'tvt-sim.mjs');
const MAILPIT = process.env.TVT_E2E_MAILPIT_URL || 'http://127.0.0.1:8025';
// The simulator's temperature walks around 22 °C (simulator/lib/values.mjs): always over 10.
const THRESHOLD = 10;
const tag = runTag();
const alarmType = `Rule overheat ${tag}`;
let admin: TenantAdmin;
let tmp: string;
let sim: ChildProcess | undefined;
let deviceId = '';
let deviceName = '';
let deviceToken = '';

async function mailCount(to: string, subjectPart: string): Promise<number> {
  const ctx = await request.newContext();
  const res = await ctx.get(`${MAILPIT}/api/v1/messages?limit=200`);
  expect(res.ok(), `Mailpit API at ${MAILPIT}`).toBeTruthy();
  const body = await res.json();
  await ctx.dispose();
  return (body.messages as any[]).filter(m =>
    m.To.some((a: any) => a.Address.toLowerCase() === to.toLowerCase()) && m.Subject.includes(subjectPart)).length;
}

async function alarms(api: Api): Promise<any[]> {
  return (await api.get(`/api/v2/alarm/DEVICE/${deviceId}?pageSize=20&page=0&sortProperty=createdTime&sortOrder=DESC`)).data;
}

async function bellCount(page: Page): Promise<number> {
  const badge = page.locator('tb-notification-bell .mat-badge-content').first();
  if (!(await badge.isVisible().catch(() => false))) return 0;
  const text = (await badge.innerText()).trim();
  return text ? parseInt(text, 10) || 0 : 0;
}

/** In the condition dialog: one numeric argument filter on {@code argument} with {@code operation} {@code value}. */
async function addNumericFilter(page: Page, argument: string, operation: string, value: number): Promise<void> {
  const cond = dialog(page);
  await cond.getByRole('button', { name: 'Add argument filter' }).click();
  const f = dialog(page);
  await expect(f.getByRole('heading', { name: 'Add argument filter' })).toBeVisible();
  await pickOption(page, f.locator('mat-select[formcontrolname="argument"]'), new RegExp(`^\\s*${argument}\\s*$`));
  await pickOption(page, f.locator('mat-select[formcontrolname="valueType"]'), /Numeric/);
  await f.locator('tb-alarm-rule-filter-predicate-list').getByRole('button', { name: /^add$/i }).click();
  const predicate = f.locator('tb-alarm-rule-filter-predicate').last();
  await pickOption(page, predicate.locator('mat-select[formcontrolname="operation"]'), new RegExp(`^\\s*${operation}\\s*$`));
  // the predicate also holds a disabled duration input (no-data operation); fill the enabled value input
  await predicate.locator('input[formcontrolname="staticValue"]:not([disabled])').fill(String(value));
  await f.locator('div[mat-dialog-actions], .mat-mdc-dialog-actions').getByRole('button', { name: /^add$/i }).click();
  await expect(page.getByRole('heading', { name: 'Add argument filter' })).toHaveCount(0);
}

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  tmp = mkdtempSync(join(tmpdir(), 'tvt-ar-'));
  const env = { ...process.env, TVT_SIM_TENANT_EMAIL: admin.email, TVT_SIM_TENANT_PASSWORD: admin.password };
  execFileSync(process.execPath, [SIM, 'seed', '--url', BASE_URL, '--count', '1', '--prefix', `e2e-ar-${tag}-`, '--out', join(tmp, 'devices.json')],
    { env, stdio: 'inherit' });
  const seeded = JSON.parse(readFileSync(join(tmp, 'devices.json'), 'utf8'));
  deviceId = seeded.devices[0].id;
  deviceName = seeded.devices[0].name;
  deviceToken = seeded.devices[0].token;

  // M6 notification rule: alarms of this type → tenant administrators, in-app + email
  const api = await Api.login(admin.email, admin.password);
  const target = await api.post('/api/notification/target', {
    name: `E2E admins ${tag}`, configuration: { type: 'PLATFORM_USERS', usersFilter: { type: 'TENANT_ADMINISTRATORS' } }
  });
  const template = await api.post('/api/notification/template', {
    name: `E2E rule alarm ${tag}`, notificationType: 'ALARM',
    configuration: {
      deliveryMethodsTemplates: {
        WEB: { method: 'WEB', enabled: true, subject: 'Alarm ${alarmType}: ${action}', body: 'Severity ${alarmSeverity} on ${alarmOriginatorName}' },
        EMAIL: { method: 'EMAIL', enabled: true, subject: 'Alarm ${alarmType}: ${action}', body: '<p>Severity ${alarmSeverity} on ${alarmOriginatorName}</p>' }
      }
    }
  });
  await api.post('/api/notification/rule', {
    name: `E2E alarm-rule notify ${tag}`, enabled: true, triggerType: 'ALARM', templateId: template.id,
    triggerConfig: { triggerType: 'ALARM', alarmTypes: [alarmType], notifyOn: ['CREATED', 'CLEARED'] },
    recipientsConfig: { triggerType: 'ALARM', escalationTable: { 0: [target.id.id] } }
  });
  await api.dispose();
});

test.afterAll(async () => {
  sim?.kill();
  if (tmp) rmSync(tmp, { recursive: true, force: true });
});

test('alarm rules page: empty state and editor validation (L056, L062)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/alarms/alarm-rules');
  await expect(page.getByText('No alarm rules found').first()).toBeVisible({ timeout: 30_000 });
  await page.getByRole('button', { name: 'Add alarm rule' }).filter({ visible: true }).first().click();
  await expect(page.getByRole('menuitem').filter({ hasText: /IoT Hub/i })).toHaveCount(0);
  await page.getByRole('menuitem', { name: 'Create new alarm rule' }).click();
  const d = dialog(page);
  await expect(d.getByText('Trigger conditions').first()).toBeVisible();
  await expect(d.getByText('Clear condition').first()).toBeVisible();
  await expect(d.getByText('Advanced settings').first()).toBeVisible();
  // the editor validates on Add: nothing is saved and the missing parts are flagged
  let posted = false;
  page.on('request', r => { if (r.url().endsWith('/api/alarm/rule') && r.method() === 'POST') posted = true; });
  await d.getByRole('button', { name: /^add$/i }).click();
  await expect(d.getByText(/required/i).filter({ visible: true }).first()).toBeVisible();
  await expect(d).toBeVisible();
  expect(posted).toBe(false);
  await d.getByRole('button', { name: /^cancel$/i }).click();
});

test('create an alarm rule in the UI; simulator telemetry → alarm → bell + email; clear', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/alarms/alarm-rules');
  await expect(page.getByText('No alarm rules found').first()).toBeVisible({ timeout: 30_000 });
  await clickPageAdd(page, 'Add alarm rule', 'Create new alarm rule');

  const d = dialog(page);
  await d.getByRole('textbox', { name: 'Alarm type', exact: true }).fill(alarmType);
  await pickEntity(page, d, 'Device', deviceName);

  // argument: current entity, latest telemetry "temperature"
  await d.getByRole('button', { name: 'Add argument' }).click();
  const panel = page.locator('tb-calculated-field-argument-panel').filter({ visible: true });
  await panel.locator('input[formcontrolname="argumentName"]').fill('temperature');
  const key = panel.locator('tb-entity-key-autocomplete input');
  await key.fill('temperature');
  await page.locator('mat-option').filter({ hasText: /^\s*temperature\s*$/ }).filter({ visible: true }).first().click()
    .catch(() => key.press('Enter'));
  await panel.getByRole('button', { name: /^add$/i }).click();
  await expect(panel).toHaveCount(0);

  // trigger condition: severity Critical, temperature > THRESHOLD (condition + argument-filter editors)
  await d.getByRole('button', { name: 'Add trigger condition' }).click();
  const create = d.locator('tb-create-cf-alarm-rules');
  await pickOption(page, create.locator('mat-select[formcontrolname="severity"]').last(), /^\s*Critical\s*$/);
  await create.locator('tb-cf-alarm-rule-condition button').first().click();
  await expect(dialog(page).getByText('Argument filters').first()).toBeVisible();
  await addNumericFilter(page, 'temperature', 'greater than', THRESHOLD);
  await expect(dialog(page).locator('tb-alarm-rule-filter-text').last()).toContainText(String(THRESHOLD));
  await dialog(page).getByRole('button', { name: /^save$/i }).click();
  await expect(create.locator('tb-alarm-rule-filter-text').first()).toContainText('temperature');

  // clear condition: temperature <= THRESHOLD
  await d.getByRole('button', { name: 'Add clear condition' }).click();
  const clear = d.locator('tb-cf-alarm-rule[isclearcondition], tb-cf-alarm-rule').last();
  await clear.locator('tb-cf-alarm-rule-condition button').first().click();
  await addNumericFilter(page, 'temperature', 'less or equal', THRESHOLD);
  await dialog(page).getByRole('button', { name: /^save$/i }).click();

  const saved = page.waitForResponse(r => r.url().endsWith('/api/alarm/rule') && r.request().method() === 'POST');
  await d.getByRole('button', { name: /^add$/i }).click();
  const res = await saved;
  expect(res.status(), await res.text()).toBe(200);
  const body = await res.json();
  expect(body.name).toBe(alarmType);
  expect(Object.keys(body.configuration.createRules)).toEqual(['CRITICAL']);
  expect(body.configuration.createRules.CRITICAL.condition.expression.filters[0]).toMatchObject({ argument: 'temperature', valueType: 'NUMERIC' });
  expect(body.configuration.clearRule.condition.expression.filters[0].predicates[0].operation).toBe('LESS_OR_EQUAL');
  await expect(tableRow(page, alarmType)).toBeVisible();

  // simulator telemetry → alarm → bell
  const before = await bellCount(page);
  const env = { ...process.env, TVT_SIM_TENANT_EMAIL: admin.email, TVT_SIM_TENANT_PASSWORD: admin.password };
  sim = spawn(process.execPath, [SIM, 'run', '--tokens', join(tmp, 'devices.json'), '--protocol', 'http', '--http', BASE_URL,
    '--rate', '1', '--duration', '20', '--keys', '2'], { env, stdio: 'ignore' });
  const api = await Api.login(admin.email, admin.password);
  await expect.poll(async () => (await alarms(api)).map(a => `${a.type}|${a.severity}|${a.status}`), { timeout: 60_000 })
    .toEqual([`${alarmType}|CRITICAL|ACTIVE_UNACK`]);
  await expect.poll(() => bellCount(page), { timeout: 30_000 }).toBeGreaterThan(before);
  await page.locator('tb-notification-bell button').first().click();
  const popover = page.locator('tb-show-notification-popover').filter({ visible: true }).first();
  await expect(popover.getByText(`Alarm ${alarmType}: created`).first()).toBeVisible();
  await expect(popover.getByText(new RegExp(`critical on ${deviceName}`, 'i')).first()).toBeVisible();
  await page.keyboard.press('Escape');
  await expect.poll(() => mailCount(admin.email, `Alarm ${alarmType}: created`), { timeout: 60_000 }).toBe(1);

  // clear with a normal reading
  sim.kill();
  sim = undefined;
  await new Promise(r => setTimeout(r, 2_000));
  expect(await postTelemetry(deviceToken, { temperature: 5 })).toBe(200);
  await expect.poll(async () => (await alarms(api))[0]?.status, { timeout: 60_000 }).toBe('CLEARED_UNACK');
  await expect.poll(() => mailCount(admin.email, `Alarm ${alarmType}: cleared`), { timeout: 60_000 }).toBe(1);

  // the rule is listed on the device's Alarm rules tab (L063)
  await page.goto(`/entities/devices/${deviceId}`);
  await page.getByRole('tab', { name: 'Alarm rules' }).click();
  await expect(page.locator('tb-alarm-rules-table').getByText(alarmType).first()).toBeVisible();
  await api.dispose();
});
