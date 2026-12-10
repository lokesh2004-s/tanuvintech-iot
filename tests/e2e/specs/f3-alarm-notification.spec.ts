// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// F3 Rule chain → alarm → notification (docs/discovery/FLOWS.md F3; LEDGER L229, L005, L006, L022, L054, L191, L195;
// unk_9f008e6a: designed and tested in Tanuvintech, not observed on the reference). Simulator telemetry over a
// threshold → TBEL rule chain → alarm → bell notification + email (caught by the dev stack's Mailpit) → a normal
// reading clears the alarm. Runs against `docker compose up` (deploy/docker-compose.yml, with the mailpit service).
import { expect, Page, request, test } from '@playwright/test';
import { ChildProcess, execFileSync, spawn } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Api, BASE_URL, createTenantWithAdmin, postTelemetry, runTag, TenantAdmin, uiLogin } from '../lib/api';

test.describe.configure({ mode: 'serial' });

const SIM = join(__dirname, '..', '..', '..', 'simulator', 'bin', 'tvt-sim.mjs');
const MAILPIT = process.env.TVT_E2E_MAILPIT_URL || 'http://127.0.0.1:8025';
const NODE = 'org.thingsboard.rule.engine.';
// The simulator's temperature walks around 22 °C (simulator/lib/values.mjs): always over 10.
const THRESHOLD = 10;
const tag = runTag();
const alarmType = `High Temperature ${tag}`;
let admin: TenantAdmin;
let tmp: string;
let sim: ChildProcess | undefined;
let deviceId = '';
let deviceName = '';
let deviceToken = '';
let rootChainId = '';

interface Mail { Subject: string; To: { Address: string }[] }

async function mails(to: string, subjectPart: string): Promise<Mail[]> {
  const ctx = await request.newContext();
  const res = await ctx.get(`${MAILPIT}/api/v1/messages?limit=200`);
  expect(res.ok(), `Mailpit API at ${MAILPIT} (dev stack "mailpit" service)`).toBeTruthy();
  const body = await res.json();
  await ctx.dispose();
  return (body.messages as Mail[]).filter(m =>
    m.To.some(a => a.Address.toLowerCase() === to.toLowerCase()) && m.Subject.includes(subjectPart));
}

async function alarms(api: Api): Promise<any[]> {
  const page = await api.get(`/api/v2/alarm/DEVICE/${deviceId}?pageSize=20&page=0&sortProperty=createdTime&sortOrder=DESC`);
  return page.data;
}

/** The root chain plus: Save Timeseries → TBEL "> threshold" → create alarm; → TBEL "<= threshold" → clear alarm. */
async function installAlarmChain(api: Api): Promise<void> {
  rootChainId = (await api.get('/api/ruleChains?pageSize=50&page=0')).data.find((c: any) => c.root).id.id;
  const md = await api.get(`/api/ruleChain/${rootChainId}/metadata`);
  const save = md.nodes.findIndex((n: any) => n.type === NODE + 'telemetry.TbMsgTimeseriesNode');
  const add = (type: string, name: string, configuration: object) => {
    md.nodes.push({ type, name, configuration, debugSettings: null, additionalInfo: { layoutX: 600, layoutY: 400 + md.nodes.length * 60 } });
    return md.nodes.length - 1;
  };
  const over = add(NODE + 'filter.TbJsFilterNode', `temperature above ${THRESHOLD}`,
    { scriptLang: 'TBEL', tbelScript: `return msg.temperature != null && msg.temperature > ${THRESHOLD};` });
  const create = add(NODE + 'action.TbCreateAlarmNode', `Raise ${alarmType}`, {
    alarmType, severity: 'CRITICAL', scriptLang: 'TBEL', propagate: false, propagateToOwner: false, propagateToTenant: false,
    useMessageAlarmData: false, overwriteAlarmDetails: false, dynamicSeverity: false, relationTypes: [],
    alarmDetailsBuildTbel: 'var details = {}; if (metadata.prevAlarmDetails != null) { details = JSON.parse(metadata.prevAlarmDetails); metadata.remove(\'prevAlarmDetails\'); } details.data = msg; return details;'
  });
  const normal = add(NODE + 'filter.TbJsFilterNode', `temperature back to normal`,
    { scriptLang: 'TBEL', tbelScript: `return msg.temperature != null && msg.temperature <= ${THRESHOLD};` });
  const clear = add(NODE + 'action.TbClearAlarmNode', `Clear ${alarmType}`, {
    alarmType, scriptLang: 'TBEL',
    alarmDetailsBuildTbel: 'var details = {}; if (metadata.prevAlarmDetails != null) { details = JSON.parse(metadata.prevAlarmDetails); metadata.remove(\'prevAlarmDetails\'); } return details;'
  });
  md.connections.push({ fromIndex: save, toIndex: over, type: 'Success' }, { fromIndex: over, toIndex: create, type: 'True' },
    { fromIndex: save, toIndex: normal, type: 'Success' }, { fromIndex: normal, toIndex: clear, type: 'True' });
  await api.post('/api/ruleChain/metadata', md);
}

/** Notification rule: alarm created / cleared → tenant administrators, in-app + email. */
async function installNotificationRule(api: Api): Promise<void> {
  const target = await api.post('/api/notification/target', {
    name: `E2E tenant admins ${tag}`,
    configuration: { type: 'PLATFORM_USERS', usersFilter: { type: 'TENANT_ADMINISTRATORS' } }
  });
  const template = await api.post('/api/notification/template', {
    name: `E2E alarm template ${tag}`,
    notificationType: 'ALARM',
    configuration: {
      deliveryMethodsTemplates: {
        WEB: { method: 'WEB', enabled: true, subject: 'Alarm ${alarmType}: ${action}', body: 'Severity ${alarmSeverity} on ${alarmOriginatorName}' },
        EMAIL: { method: 'EMAIL', enabled: true, subject: 'Alarm ${alarmType}: ${action}', body: '<p>Severity ${alarmSeverity} on ${alarmOriginatorName}</p>' }
      }
    }
  });
  await api.post('/api/notification/rule', {
    name: `E2E F3 rule ${tag}`,
    enabled: true,
    triggerType: 'ALARM',
    templateId: template.id,
    triggerConfig: { triggerType: 'ALARM', alarmTypes: [alarmType], notifyOn: ['CREATED', 'CLEARED'] },
    recipientsConfig: { triggerType: 'ALARM', escalationTable: { 0: [target.id.id] } }
  });
}

async function bellCount(page: Page): Promise<number> {
  const badge = page.locator('tb-notification-bell .mat-badge-content').first();
  if (!(await badge.isVisible().catch(() => false))) {
    return 0;
  }
  const text = (await badge.innerText()).trim();
  return text ? parseInt(text, 10) || 0 : 0;
}

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  tmp = mkdtempSync(join(tmpdir(), 'tvt-f3-'));
  const tokens = join(tmp, 'devices.json');
  const env = { ...process.env, TVT_SIM_TENANT_EMAIL: admin.email, TVT_SIM_TENANT_PASSWORD: admin.password };
  execFileSync(process.execPath, [SIM, 'seed', '--url', BASE_URL, '--count', '1', '--prefix', `e2e-f3-${tag}-`, '--out', tokens], { env, stdio: 'inherit' });
  const seeded = JSON.parse(readFileSync(tokens, 'utf8'));
  deviceId = seeded.devices[0].id;
  deviceName = seeded.devices[0].name;
  deviceToken = seeded.devices[0].token;
  const api = await Api.login(admin.email, admin.password);
  await installAlarmChain(api);
  await installNotificationRule(api);
  await api.dispose();
});

test.afterAll(async () => {
  sim?.kill();
  if (tmp) rmSync(tmp, { recursive: true, force: true });
});

test('rule chain editor: the §7 node subset only, TBEL only (L022, L054)', async ({ page }) => {
  const api = await Api.login(admin.email, admin.password);
  const components = await api.get('/api/components?componentTypes=ENRICHMENT,FILTER,TRANSFORMATION,ACTION,EXTERNAL,FLOW&ruleChainType=CORE');
  const classes: string[] = components.map((c: any) => c.clazz);
  expect(classes.length).toBe(46);
  for (const out of ['kafka.TbKafkaNode', 'rabbitmq.TbRabbitMqNode', 'ai.TbAiNode', 'notification.TbSlackNode', 'sms.TbSendSmsNode']) {
    expect(classes, `${out} is OUT`).not.toContain(NODE + out);
  }
  await api.dispose();

  await uiLogin(page, admin.email, admin.password);
  await page.goto(`/ruleChains/${rootChainId}`);
  const library = page.locator('.tb-rulechain-library, tb-rulechain-page mat-drawer').first();
  await expect(library).toBeVisible({ timeout: 60_000 });
  // the canvas shows the alarm nodes added through the API
  await expect(page.getByText(`Raise ${alarmType}`).first()).toBeVisible();
  const text = (await library.innerText()).toLowerCase();
  for (const out of ['kafka', 'rabbitmq', 'twilio', 'slack', 'aws lambda', 'push to edge']) {
    expect(text, `palette has no "${out}"`).not.toContain(out);
  }
  expect(text).toContain('create alarm');
  // the script node's language toggle offers TBEL only
  await page.locator('.tb-rule-node', { hasText: `temperature above ${THRESHOLD}` }).first().dblclick({ force: true });
  const toggle = page.locator('tb-details-panel tb-script-lang mat-button-toggle').filter({ visible: true });
  await expect(toggle.first()).toBeVisible();
  await expect(toggle).toHaveCount(1);
  await expect(toggle.first()).toContainText('TBEL');
});

test('simulator telemetry over the threshold raises the alarm, the bell and the email (F3)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const before = await bellCount(page);

  const env = { ...process.env, TVT_SIM_TENANT_EMAIL: admin.email, TVT_SIM_TENANT_PASSWORD: admin.password };
  sim = spawn(process.execPath, [SIM, 'run', '--tokens', join(tmp, 'devices.json'), '--protocol', 'http', '--http', BASE_URL,
    '--rate', '1', '--duration', '20', '--keys', '2', '--interval', '30'], { env, stdio: 'ignore' });

  const api = await Api.login(admin.email, admin.password);
  await expect.poll(async () => (await alarms(api)).map(a => `${a.type}|${a.severity}|${a.status}`), { timeout: 60_000 })
    .toEqual([`${alarmType}|CRITICAL|ACTIVE_UNACK`]);

  // the bell: count goes up over the WebSocket without a reload, and the notification is listed
  await expect.poll(() => bellCount(page), { timeout: 30_000 }).toBeGreaterThan(before);
  await page.locator('tb-notification-bell button').first().click();
  const popover = page.locator('tb-show-notification-popover').filter({ visible: true }).first();
  await expect(popover.getByText(`Alarm ${alarmType}: created`).first()).toBeVisible();
  await expect(popover.getByText(new RegExp(`critical on ${deviceName}`, 'i')).first()).toBeVisible();

  // the email in Mailpit
  await expect.poll(async () => (await mails(admin.email, `Alarm ${alarmType}: created`)).length, { timeout: 60_000 }).toBe(1);

  // mark as read from the bell
  const unreadBefore = await bellCount(page);
  const item = popover.locator('tb-notification', { hasText: `Alarm ${alarmType}: created` }).first();
  await item.locator('button:has(mat-icon:text-is("check_circle_outline"))').click();
  await expect.poll(() => bellCount(page), { timeout: 20_000 }).toBeLessThan(unreadBefore);
  const unread = await api.get('/api/notifications?pageSize=50&page=0&unreadOnly=true');
  expect(JSON.stringify(unread.data)).not.toContain(`Alarm ${alarmType}: created`);
  await page.keyboard.press('Escape');

  // the Alarms page lists it (L005)
  await page.goto('/alarms');
  const row = page.locator('tb-alarm-table mat-row, tb-alarm-table tr', { hasText: alarmType }).first();
  await expect(row).toBeVisible({ timeout: 30_000 });
  await expect(row).toContainText(/Critical/i);
  await expect(row).toContainText(deviceName);
  await api.dispose();
});

test('a normal reading clears the alarm and notifies again (F3 clear)', async ({ page }) => {
  sim?.kill();
  sim = undefined;
  await new Promise(r => setTimeout(r, 2_000)); // let the last simulator message drain
  const api = await Api.login(admin.email, admin.password);
  expect(await postTelemetry(deviceToken, { temperature: 5 })).toBe(200);
  await expect.poll(async () => (await alarms(api))[0]?.status, { timeout: 60_000 }).toBe('CLEARED_UNACK');
  await expect.poll(async () => (await mails(admin.email, `Alarm ${alarmType}: cleared`)).length, { timeout: 60_000 }).toBe(1);
  const inbox = await api.get('/api/notifications?pageSize=50&page=0');
  expect(JSON.stringify(inbox.data)).toContain(`Alarm ${alarmType}: cleared`);

  await uiLogin(page, admin.email, admin.password);
  await page.goto('/alarms');
  await expect(page.getByText('Filter: Active').first()).toBeVisible();
  // the default filter shows active alarms only: the cleared one is gone from it
  await expect(page.locator('tb-alarm-table mat-row, tb-alarm-table tr', { hasText: alarmType })).toHaveCount(0, { timeout: 30_000 });
  await api.dispose();
});
