// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Map tiles (docs/WIDGETS.md "Map tiles", LEDGER tvt_osm_tiles). A dashboard with the current map widget and the
// legacy OpenStreetMap widget is opened twice: without an operator tile server (tiles from tile.openstreetmap.org,
// OpenStreetMap credit shown) and with one (TVT_MAP_TILE_URL simulated by answering /api/noauth/tvt/map-keys; tiles
// from that host only, its credit shown as plain text). No tile request leaves the test: every tile is answered
// with a 1x1 PNG.
import { expect, Page, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { Api, createTenantWithAdmin, runTag, TenantAdmin, uiLogin } from '../lib/api';

test.describe.configure({ mode: 'serial' });

const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');
const OPERATOR_HOST = 'tiles.tvt-e2e.test';
const OPERATOR_CREDIT = '© E2E Tiles <b>bold?</b>';

const tag = runTag();
let admin: TenantAdmin;
let dashboardId = '';

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  const api = await Api.login(admin.email, admin.password);
  const widgets: Record<string, unknown> = {};
  const layout: Record<string, unknown> = {};
  for (const [i, fqn] of ['map', 'maps_v2.openstreetmap'].entries()) {
    const type = await api.get(`/api/widgetType?fqn=system.${fqn}`);
    const id = randomUUID();
    const config = { ...JSON.parse(type.descriptor.defaultConfig || '{}'), title: fqn, showTitle: true };
    if (fqn === 'map') {
      // a widget saved with the upstream default layers: Esri satellite first, then the street map
      config.settings = { ...config.settings, layers: [
        { label: 'Satellite', provider: 'openstreet', layerType: 'Esri.WorldImagery' },
        { label: 'Street', provider: 'openstreet', layerType: 'OpenStreetMap.Mapnik' }
      ] };
    }
    widgets[id] = {
      id, typeFullFqn: `system.${fqn}`, type: type.descriptor.type, sizeX: 12, sizeY: 8,
      config
    };
    layout[id] = { sizeX: 12, sizeY: 8, row: 0, col: i * 12 };
  }
  const dashboard = await api.post('/api/dashboard', {
    title: `E2E map tiles ${tag}`,
    configuration: {
      entityAliases: {}, widgets,
      states: { default: { name: 'Maps', root: true, layouts: { main: { widgets: layout, gridSettings: { columns: 24, margin: 10 } } } } },
      timewindow: { realtime: { timewindowMs: 60000 } },
      settings: { stateControllerId: 'entity', showTitle: true }
    }
  });
  dashboardId = dashboard.id.id;
  await api.dispose();
});

function credits(page: Page) {
  // one per widget: the small layer-picker previews are maps too, but their credit is hidden
  return page.locator('.leaflet-control-attribution').filter({ visible: true });
}

interface Seen { osm: string[]; operator: string[]; contract: string[] }

async function openMaps(page: Page, operator: boolean, extraProviders = ''): Promise<Seen> {
  const seen: Seen = { osm: [], operator: [], contract: [] };
  await page.route(/tile\.openstreetmap\.org\//, route => {
    seen.osm.push(route.request().url());
    return route.fulfill({ status: 200, contentType: 'image/png', body: PNG });
  });
  await page.route(new RegExp(OPERATOR_HOST.replace(/\./g, '\\.')), route => {
    seen.operator.push(route.request().url());
    return route.fulfill({ status: 200, contentType: 'image/png', body: PNG });
  });
  // Esri, CARTO and Tencent: need an agreement with the provider, off by default
  await page.route(/arcgisonline\.com|arcgis\.com|cartocdn\.com|gtimg\.com/, route => {
    seen.contract.push(route.request().url());
    return route.fulfill({ status: 200, contentType: 'image/png', body: PNG });
  });
  if (operator || extraProviders) {
    await page.route('**/api/noauth/tvt/map-keys', route => route.fulfill({
      status: 200, contentType: 'application/json',
      body: JSON.stringify({ google: '', here: '', tileUrl: operator ? `https://${OPERATOR_HOST}/{z}/{x}/{y}.png` : '',
        tileAttribution: operator ? OPERATOR_CREDIT : '', extraProviders })
    }));
  }
  await uiLogin(page, admin.email, admin.password);
  await page.goto(`/dashboards/${dashboardId}`);
  await expect(credits(page)).toHaveCount(2, { timeout: 60_000 });
  await expect.poll(() => (operator ? seen.operator : seen.osm).length, { timeout: 30_000 }).toBeGreaterThan(0);
  await page.waitForTimeout(2000);
  return seen;
}


test('without an operator tile server maps use OpenStreetMap and show its credit', async ({ page }) => {
  const seen = await openMaps(page, false);
  expect(seen.osm.length).toBeGreaterThan(0);
  expect(seen.operator).toHaveLength(0);
  expect(seen.contract, 'no request to Esri, CARTO or Tencent').toHaveLength(0);
  await expect(credits(page)).toHaveCount(2);
  for (const credit of await credits(page).all()) {
    await expect(credit).toBeVisible();
    await expect(credit).toContainText('OpenStreetMap');
  }
});

test('an operator tile server replaces tile.openstreetmap.org and its credit is shown as text', async ({ page }) => {
  const seen = await openMaps(page, true);
  expect(seen.osm, 'no request to tile.openstreetmap.org').toHaveLength(0);
  expect(seen.operator.every(u => /^https:\/\/tiles\.tvt-e2e\.test\/\d+\/\d+\/\d+\.png$/.test(u))).toBe(true);
  await expect(credits(page)).toHaveCount(2);
  for (const credit of await credits(page).all()) {
    await expect(credit).toBeVisible();
    await expect(credit).toContainText(OPERATOR_CREDIT); // escaped: the <b> stays text
    await expect(credit.locator('b')).toHaveCount(0);
  }
});

test('Esri layers load only when the operator enabled the provider', async ({ page }) => {
  const seen = await openMaps(page, false, 'esri');
  expect(seen.contract.some(u => /arcgisonline\.com/.test(u))).toBe(true);
});
