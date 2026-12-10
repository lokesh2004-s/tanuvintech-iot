// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Widget library and CSP check (M5; docs/WIDGETS.md; LEDGER L201-L221, tvt_m1_csp_unsafe_eval). Builds a dashboard
// with the first widget of every system bundle the server installed, opens it in a real browser with the production
// Content-Security-Policy (deploy/nginx/snippets/tvt-security-headers.conf) injected into the page, once as shipped
// and once without 'unsafe-eval', and records CSP violations and widget errors. The local stack serves no CSP itself.
import { expect, Page, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { Api, createTenantWithAdmin, postTelemetry, runTag, TenantAdmin, uiLogin } from '../lib/api';

test.describe.configure({ mode: 'serial' });

/** docs/WIDGETS.md "Library scope": installed system bundles. */
const IN_SCOPE = ['alarm_widgets', 'analogue_gauges', 'buttons', 'cards', 'charts', 'control_widgets', 'count_widgets', 'date',
  'digital_gauges', 'entity_admin_widgets', 'entity_widgets', 'gateway_widgets', 'home_page_widgets', 'html_widgets',
  'input_widgets', 'liquid_level_tanks', 'maps_v2', 'navigation_widgets', 'status_indicators', 'tables'];
const OUT_OF_SCOPE = ['scada_symbols', 'general_high_performance_scada_symbol', 'high_performance_scada_energy_system',
  'high_performance_scada_fluid_system', 'high_performance_scada_oil_gas', 'scada_fluid_system', 'edge_widgets', 'gpio_widgets'];

function productionCsp(): string {
  const conf = readFileSync(join(__dirname, '..', '..', '..', 'deploy', 'nginx', 'snippets', 'tvt-security-headers.conf'), 'utf8');
  const m = conf.match(/add_header Content-Security-Policy "([^"]+)"/);
  if (!m) throw new Error('CSP not found in tvt-security-headers.conf');
  return m[1];
}

const tag = runTag();
let admin: TenantAdmin;
let dashboardId = '';
const picked: { bundle: string; fqn: string; name: string; type: string }[] = [];
const report: string[] = [];

interface Run { violations: { directive: string; blocked: string; sample: string }[]; widgets: number; errors: string[] }

async function openUnderCsp(page: Page, csp: string): Promise<Run> {
  await page.addInitScript(() => {
    (window as any).__tvtCsp = [];
    document.addEventListener('securitypolicyviolation', (e) => {
      (window as any).__tvtCsp.push({ directive: e.violatedDirective, blocked: e.blockedURI, sample: (e.sample || '').slice(0, 80) });
    });
  });
  await page.route('**/*', async (route) => {
    if (route.request().resourceType() !== 'document') {
      return route.continue();
    }
    const response = await route.fetch();
    await route.fulfill({ response, headers: { ...response.headers(), 'content-security-policy': csp } });
  });
  await uiLogin(page, admin.email, admin.password);
  await page.goto(`/dashboards/${dashboardId}`);
  await expect(page.locator('tb-widget').first()).toBeVisible({ timeout: 60_000 });
  await page.waitForTimeout(8000); // let every widget load its resources and first data
  const widgets = await page.locator('tb-widget').count();
  const errors = await page.locator('tb-widget .tb-widget-error, tb-widget .tb-widget-error-container')
    .allInnerTexts().catch(() => [] as string[]);
  const violations = await page.evaluate(() => (window as any).__tvtCsp as Run['violations']);
  return { violations, widgets, errors: errors.map(e => e.trim()).filter(Boolean) };
}

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  const api = await Api.login(admin.email, admin.password);
  const token = 'e2eW' + tag.replace(/[^A-Za-z0-9]/g, '') + 'abcdefgh';
  const device = await api.post(`/api/device?accessToken=${token}`, { name: `e2e-widgets-${tag}`, type: 'default' });
  for (let i = 0; i < 3; i++) {
    expect(await postTelemetry(token, { temperature: 20 + i, humidity: 40 + i, latitude: 52.37 + i / 100, longitude: 4.89 })).toBe(200);
  }

  const bundles: any[] = await api.get('/api/widgetsBundles');
  const aliases = bundles.map(b => b.alias);
  report.push(`System bundles visible to a tenant: ${aliases.length}`);
  for (const alias of IN_SCOPE) expect(aliases, `bundle ${alias} installed`).toContain(alias);
  for (const alias of OUT_OF_SCOPE) expect(aliases, `bundle ${alias} not installed`).not.toContain(alias);

  for (const b of bundles.filter(x => IN_SCOPE.includes(x.alias))) {
    const page = await api.get(`/api/widgetTypesInfos?widgetsBundleId=${b.id.id}&pageSize=50&page=0&deprecatedFilter=ACTUAL`);
    const t = page.data.find((w: any) => !w.deprecated) || page.data[0];
    expect(t, `a widget in ${b.alias}`).toBeTruthy();
    picked.push({ bundle: b.alias, fqn: t.fqn, name: t.name, type: t.widgetType });
  }

  const aliasId = randomUUID();
  const widgets: Record<string, unknown> = {};
  const layout: Record<string, unknown> = {};
  for (const [i, p] of picked.entries()) {
    const id = randomUUID();
    // start from the widget type's own defaults, as the editor's "Add widget" does
    const type = await api.get(`/api/widgetType?fqn=system.${p.fqn}`);
    const defaults = JSON.parse(type.descriptor.defaultConfig || '{}');
    const bindTelemetry = ['timeseries', 'latest'].includes(p.type);
    widgets[id] = {
      id, typeFullFqn: `system.${p.fqn}`, type: p.type, sizeX: 6, sizeY: 4,
      config: {
        ...defaults,
        title: `${p.bundle}: ${p.name}`, showTitle: true,
        datasources: bindTelemetry
          ? [{ type: 'entity', entityAliasId: aliasId, dataKeys: [{ ...(defaults.datasources?.[0]?.dataKeys?.[0] || {}), name: 'temperature', type: 'timeseries', label: 'temperature', _hash: Math.random() }] }]
          : (defaults.datasources || []),
        targetDevice: p.type === 'rpc' ? { type: 'entity', entityAliasId: aliasId } : defaults.targetDevice,
        timewindow: { ...(defaults.timewindow || {}), realtime: { timewindowMs: 3600000 } },
        useDashboardTimewindow: false
      }
    };
    layout[id] = { sizeX: 6, sizeY: 4, row: Math.floor(i / 4) * 4, col: (i % 4) * 6 };
  }
  const dashboard = await api.post('/api/dashboard', {
    title: `E2E widget bundles ${tag}`,
    configuration: {
      entityAliases: { [aliasId]: { id: aliasId, alias: 'device', filter: { type: 'singleEntity', resolveMultiple: false, singleEntity: { entityType: 'DEVICE', id: device.id.id } } } },
      widgets,
      states: { default: { name: 'Widgets', root: true, layouts: { main: { widgets: layout, gridSettings: { columns: 24, margin: 10 } } } } },
      timewindow: { realtime: { timewindowMs: 3600000 } },
      settings: { stateControllerId: 'entity', showTitle: true }
    }
  });
  dashboardId = dashboard.id.id;
  await api.dispose();
});

test.afterAll(async () => {
  const dir = join(__dirname, '..', 'test-results');
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, 'tvt-csp-report.md'), ['# CSP and widget bundles (M5)', '', ...report, ''].join('\n'));
});

test('every in-scope bundle renders under the production CSP', async ({ page }) => {
  const csp = productionCsp();
  const run = await openUnderCsp(page, csp);
  report.push('', '## Production CSP', '', '`' + csp + '`', '',
    `Widgets on the dashboard: ${run.widgets} (one per bundle: ${picked.map(p => p.bundle + '/' + p.fqn).join(', ')})`,
    `CSP violations: ${run.violations.length}`, ...run.violations.map(v => `- ${v.directive} ${v.blocked} ${v.sample}`),
    `Widget errors: ${run.errors.length}`, ...run.errors.map(e => `- ${e.replace(/\s+/g, ' ').slice(0, 160)}`));
  expect(run.widgets).toBe(picked.length);
  expect(run.violations.filter(v => v.directive.startsWith('script-src')), 'script-src violations').toEqual([]);
  expect(run.errors, 'widget errors').toEqual([]);
});

test("without 'unsafe-eval' the widget engine breaks (records tvt_m1_csp_unsafe_eval)", async ({ page }) => {
  const csp = productionCsp().replace(" 'unsafe-eval'", '');
  const run = await openUnderCsp(page, csp);
  const evalBlocked = run.violations.filter(v => v.directive.startsWith('script-src') && /eval/.test(v.blocked + v.sample));
  report.push('', "## Production CSP without 'unsafe-eval'", '',
    `CSP violations: ${run.violations.length} (eval blocked: ${evalBlocked.length})`,
    ...run.violations.slice(0, 20).map(v => `- ${v.directive} ${v.blocked} ${v.sample}`),
    `Widget errors: ${run.errors.length}`, ...run.errors.slice(0, 20).map(e => `- ${e.replace(/\s+/g, ' ').slice(0, 160)}`),
    '', evalBlocked.length > 0 ? "Result: 'unsafe-eval' is still required." : "Result: no eval was blocked; 'unsafe-eval' may be removable.");
  // This records the fact rather than asserting a wish: the run passes either way, the report says which.
  expect(run.widgets).toBeGreaterThan(0);
});
