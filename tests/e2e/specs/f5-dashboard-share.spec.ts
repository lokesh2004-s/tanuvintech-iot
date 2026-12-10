// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// F5 Dashboard build + public share (docs/discovery/FLOWS.md F5; LEDGER L231, L187, L053, L081-L084, L141;
// public share designed, unk_edb4f1ce). Telemetry comes from the simulator (simulator/bin/tvt-sim.mjs) over the
// HTTP device API. Runs against `docker compose up` (deploy/docker-compose.yml).
import { Browser, expect, Page, test, WebSocket } from '@playwright/test';
import { ChildProcess, execFileSync, spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Api, BASE_URL, createTenantWithAdmin, runTag, TenantAdmin, uiLogin } from '../lib/api';
import { dialog, tableLoaded, tableRow } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

const SIM = join(__dirname, '..', '..', '..', 'simulator', 'bin', 'tvt-sim.mjs');
const tag = runTag();
const dashboardTitle = `E2E F5 dashboard ${tag}`;
let admin: TenantAdmin;
let tmp: string;
let deviceId = '';
let deviceName = '';
let dashboardId = '';
let publicLink = '';
let sim: ChildProcess | undefined;

/** A dashboard with one time-series chart of the device's "temperature" (the simulator's first key). */
function dashboardJson(device: { id: string; name: string }, defaultConfig: any) {
  const aliasId = randomUUID();
  const widgetId = randomUUID();
  return {
    title: dashboardTitle,
    configuration: {
      description: 'F5 E2E',
      entityAliases: {
        [aliasId]: { id: aliasId, alias: 'Simulated device', filter: { type: 'singleEntity', resolveMultiple: false, singleEntity: { entityType: 'DEVICE', id: device.id } } }
      },
      widgets: {
        [widgetId]: {
          id: widgetId,
          typeFullFqn: 'system.time_series_chart',
          type: 'timeseries',
          sizeX: 12,
          sizeY: 6,
          config: {
            ...defaultConfig, // the widget type's own defaults, as the editor's "Add widget" uses them
            title: 'Live temperature',
            showTitle: true,
            datasources: [{
              type: 'entity', name: '', entityAliasId: aliasId,
              dataKeys: [{ name: 'temperature', type: 'timeseries', label: 'Temperature', color: '#2196f3', settings: {}, _hash: 0.42 }]
            }],
            timewindow: { selectedTab: 0, realtime: { realtimeType: 0, timewindowMs: 300000, interval: 1000 }, aggregation: { type: 'NONE', limit: 25000 } },
            useDashboardTimewindow: false
          }
        }
      },
      states: {
        default: {
          name: dashboardTitle, root: true,
          layouts: { main: { widgets: { [widgetId]: { sizeX: 12, sizeY: 6, row: 0, col: 0 } }, gridSettings: { columns: 24, margin: 10 } } }
        }
      },
      timewindow: { selectedTab: 0, realtime: { realtimeType: 0, timewindowMs: 300000 } },
      settings: { stateControllerId: 'entity', showTitle: true, showDashboardsSelect: false, showEntitiesSelect: false, showDashboardTimewindow: true }
    }
  };
}

/** Counts WebSocket updates that carry a new "temperature" point while the page shows the dashboard. */
function watchTemperatureUpdates(page: Page): { count: () => number } {
  let n = 0;
  page.on('websocket', (ws: WebSocket) => {
    if (!ws.url().includes('/api/ws')) return;
    ws.on('framereceived', (f) => {
      const s = typeof f.payload === 'string' ? f.payload : f.payload.toString();
      if (s.includes('"update"') && s.includes('temperature') && !s.includes('"update":null')) n++;
    });
  });
  return { count: () => n };
}

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  tmp = mkdtempSync(join(tmpdir(), 'tvt-f5-'));
  const tokens = join(tmp, 'devices.json');
  const env = { ...process.env, TVT_SIM_TENANT_EMAIL: admin.email, TVT_SIM_TENANT_PASSWORD: admin.password };
  execFileSync(process.execPath, [SIM, 'seed', '--url', BASE_URL, '--count', '1', '--prefix', `e2e-f5-${tag}-`, '--out', tokens], { env, stdio: 'inherit' });
  const seeded = JSON.parse(readFileSync(tokens, 'utf8'));
  deviceId = seeded.devices[0].id;
  deviceName = seeded.devices[0].name;
  // 1 msg/s over HTTP for 10 minutes; stopped in afterAll
  sim = spawn(process.execPath, [SIM, 'run', '--tokens', tokens, '--protocol', 'http', '--http', BASE_URL,
    '--rate', '1', '--duration', '600', '--keys', '2', '--interval', '30'], { env, stdio: 'ignore' });
});

test.afterAll(async () => {
  sim?.kill();
  if (tmp) rmSync(tmp, { recursive: true, force: true });
});

test('build: a dashboard with a live chart of simulator telemetry, saved (L053, L081-L084)', async ({ page }) => {
  const api = await Api.login(admin.email, admin.password);
  // telemetry from the simulator is arriving
  await expect.poll(async () => {
    const ts = await api.get(`/api/plugins/telemetry/DEVICE/${deviceId}/values/timeseries?keys=temperature`);
    return (ts.temperature || []).length;
  }, { timeout: 60_000 }).toBeGreaterThan(0);
  const type = await api.get('/api/widgetType?fqn=system.time_series_chart');
  const defaultConfig = JSON.parse(type.descriptor.defaultConfig);
  const saved = await api.post('/api/dashboard', dashboardJson({ id: deviceId, name: deviceName }, defaultConfig));
  dashboardId = saved.id.id;
  await api.dispose();

  const updates = watchTemperatureUpdates(page);
  await uiLogin(page, admin.email, admin.password);
  await page.goto(`/dashboards/${dashboardId}`);
  const widget = page.locator('tb-widget').filter({ hasText: 'Live temperature' });
  await expect(widget).toBeVisible({ timeout: 60_000 });
  await expect(widget.locator('canvas, svg').first()).toBeVisible({ timeout: 30_000 });
  // live: new points arrive over the WebSocket while the dashboard is open
  await expect.poll(() => updates.count(), { timeout: 30_000 }).toBeGreaterThanOrEqual(2);

  // the dashboard editor opens and applies (L053); the saved dashboard keeps its chart
  await page.locator('tb-dashboard-page button:has(tb-icon:text-is("edit")), tb-dashboard-page button:has(mat-icon:text-is("edit"))')
    .filter({ visible: true }).first().click();
  await page.locator('tb-dashboard-page button:has(tb-icon:text-is("done")), tb-dashboard-page button:has(mat-icon:text-is("done"))')
    .filter({ visible: true }).first().click();
  const check = await Api.login(admin.email, admin.password);
  const reloaded = await check.get(`/api/dashboard/${dashboardId}`);
  expect(reloaded.title).toBe(dashboardTitle);
  expect(JSON.stringify(reloaded.configuration)).toContain('Live temperature');
  await check.dispose();
});

test('share: make the dashboard and its device public (L231)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/dashboards');
  await tableLoaded(page);
  const row = tableRow(page, dashboardTitle);
  await expect(row).toBeVisible();
  // CE row action "Make dashboard public"
  await row.locator('button:has(mat-icon:text-is("share")), button:has(tb-icon:text-is("share"))').first().click();
  const dlg = dialog(page);
  await expect(dlg).toBeVisible();
  publicLink = ((await dlg.locator('pre code').first().textContent()) || '').trim();
  expect(publicLink, 'public link shown').toContain(`/dashboard/${dashboardId}?publicId=`);
  await dlg.getByRole('button', { name: /^OK$/i }).click();
  await expect(dlg).toBeHidden();

  // the device the chart shows must be public too, or anonymous viewers see no data (CE model)
  const api = await Api.login(admin.email, admin.password);
  await api.post(`/api/customer/public/device/${deviceId}`, {});
  await api.dispose();
});

test('view: anonymous viewer sees live data and cannot write (F5)', async ({ browser }: { browser: Browser }) => {
  const anon = await browser.newContext(); // fresh context: no session, no storage
  const page = await anon.newPage();
  const updates = watchTemperatureUpdates(page);
  const writes: string[] = [];
  page.on('response', (r) => {
    const m = r.request().method();
    if (r.url().includes('/api/') && !['GET', 'HEAD', 'OPTIONS'].includes(m) && r.status() < 400
      && !/\/api\/(auth\/login\/public|entitiesQuery|alarmsQuery|auth\/logout)/.test(r.url())) {
      writes.push(`${m} ${r.url()}`);
    }
  });
  const path = new URL(publicLink, BASE_URL);
  await page.goto(path.pathname + path.search);
  const widget = page.locator('tb-widget').filter({ hasText: 'Live temperature' });
  await expect(widget).toBeVisible({ timeout: 60_000 });
  await expect(widget.locator('canvas, svg').first()).toBeVisible({ timeout: 30_000 });
  await expect.poll(() => updates.count(), { timeout: 30_000 }).toBeGreaterThanOrEqual(2);
  await expect(page.locator('tb-side-menu')).toHaveCount(0); // no navigation for public viewers
  expect(writes, 'anonymous viewer made no successful writes').toEqual([]);

  // the public token is read-only on the API too
  const token = await page.evaluate(() => localStorage.getItem('jwt_token'));
  expect(token, 'public session token').toBeTruthy();
  const res = await page.request.post(`/api/plugins/telemetry/DEVICE/${deviceId}/timeseries/ANY`, {
    headers: { 'X-Authorization': `Bearer ${token}` }, data: { temperature: -999 }
  });
  expect(res.status()).toBe(403);
  await anon.close();
});
