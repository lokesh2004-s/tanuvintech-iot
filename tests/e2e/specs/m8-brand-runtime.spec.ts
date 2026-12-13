// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M8 brand check at run time: the running stack's UI, API responses, emails (caught by Mailpit) and error pages
// show Tanuvintech and never the upstream product name, domain or logo. Complements the static
// tools/brand-check scan of the built UI and of the server-side sources.
// Runs against `docker compose up` (deploy/docker-compose.yml, with the mailpit service).
import { APIRequestContext, expect, request, test } from '@playwright/test';
import { Api, BASE_URL, createTenantWithAdmin, runTag, TenantAdmin } from '../lib/api';

const MAILPIT = process.env.TVT_E2E_MAILPIT_URL || 'http://127.0.0.1:8025';
const UPSTREAM = /Things ?[Bb]oard|THINGS ?BOARD|thingsboard\.(io|cloud)/;

/**
 * Upstream identifiers that are not branding and stay (LEDGER tvt_m8_api_identifiers): Java class names in rule-node
 * "clazz" fields and the SCADA XML namespace.
 */
function strip(text: string): string {
  return text
    .replace(/org\.thingsboard\.[\w.$]+/g, '')
    .replace(/https?:\/\/thingsboard\.io\/svg/g, '');
}

function findings(label: string, text: string): string[] {
  const out: string[] = [];
  const clean = strip(text);
  const re = new RegExp(UPSTREAM.source, 'g');
  let m: RegExpExecArray | null;
  while ((m = re.exec(clean)) !== null) {
    out.push(`${label}: …${clean.slice(Math.max(0, m.index - 50), m.index + 60).replace(/\s+/g, ' ')}…`);
    if (out.length > 5) break;
  }
  return out;
}

let admin: TenantAdmin;
const tag = runTag();

test.describe.configure({ mode: 'serial' });

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
});

test('built UI: title, favicon set, login page and logo files are Tanuvintech', async ({ page }) => {
  await page.goto('/login');
  await expect(page).toHaveTitle(/Tanuvintech/);
  const html = await page.content();
  expect(findings('login page', html)).toEqual([]);
  for (const href of ['/assets/tvt/favicon.ico', '/assets/tvt/favicon.svg', '/assets/tvt/apple-touch-icon.png',
    '/assets/tvt/icon-192.png', '/assets/tvt/site.webmanifest', '/assets/tvt/logo_title_white.svg']) {
    const res = await page.request.get(href);
    expect(res.status(), href).toBe(200);
  }
  await expect(page.locator('link[rel="icon"][href$="favicon.ico"]')).toHaveCount(1);
  const logo = await (await page.request.get('/assets/tvt/logo_title_white.svg')).text();
  expect(logo).toContain('Tanuvintech');
});

test('API responses: no upstream name in what the server returns to users', async () => {
  const sys = await Api.sysadmin();
  const ten = await Api.login(admin.email, admin.password);
  const anon = await request.newContext({ baseURL: BASE_URL });
  const all: string[] = [];
  const scan = async (ctx: APIRequestContext, label: string, url: string, expectOk = true) => {
    const res = await ctx.get(url);
    if (expectOk) expect(res.ok(), `${label} ${url} -> ${res.status()}`).toBeTruthy();
    all.push(...findings(`${label} ${url}`, await res.text()));
  };
  await scan(anon, 'anon', '/api/noauth/userPasswordPolicy');
  await scan(ten.ctx, 'tenant', '/api/auth/user');
  await scan(ten.ctx, 'tenant', '/api/system/info');
  expect((await ten.get('/api/system/info')).name).toBe('Tanuvintech Server');
  await scan(ten.ctx, 'tenant', '/api/widgetsBundles?pageSize=200&page=0');
  await scan(ten.ctx, 'tenant', '/api/widgetTypes?pageSize=1000&page=0&tenantOnly=false&fullSearch=false&scadaFirst=false&deprecatedFilter=ALL');
  await scan(ten.ctx, 'tenant', '/api/notification/templates?pageSize=200&page=0');
  await scan(ten.ctx, 'tenant', '/api/notification/rules?pageSize=200&page=0');
  const rules = (await ten.get('/api/notification/rules?pageSize=200&page=0')).data;
  expect(rules.length).toBeGreaterThan(0);
  expect(rules.map((r: any) => r.triggerType).filter((t: string) => t.startsWith('EDGE'))).toEqual([]); // Edge is OUT
  await scan(ten.ctx, 'tenant', '/api/ruleChains?pageSize=50&page=0');
  await scan(ten.ctx, 'tenant', '/api/components?componentTypes=ENRICHMENT,FILTER,TRANSFORMATION,ACTION,EXTERNAL,FLOW&ruleChainType=CORE');
  await scan(ten.ctx, 'tenant', '/api/deviceProfiles?pageSize=50&page=0');
  await scan(sys.ctx, 'sysadmin', '/api/notification/templates?pageSize=200&page=0');
  await scan(sys.ctx, 'sysadmin', '/api/admin/settings/mail');
  await scan(sys.ctx, 'sysadmin', '/api/admin/settings/general');
  // error responses
  await scan(ten.ctx, 'tenant', '/api/device/00000000-0000-0000-0000-000000000001', false);
  await scan(anon, 'anon', '/api/device/00000000-0000-0000-0000-000000000001', false);
  // API docs, open without login: the whole document, also lower case ("thingsboard.org" in examples) and "TB"
  for (const url of ['/v3/api-docs', '/v3/api-docs/tanuvintech', '/v3/api-docs/swagger-config']) {
    // the first request builds the whole OpenAPI document (slow on a fresh server)
    const docs = await anon.get(url, { timeout: 120_000 });
    expect(docs.status(), url).toBe(200);
    const text = strip(await docs.text());
    for (const m of [...text.matchAll(/.{0,50}(?:thingsboard|\bTB\b(?!-)).{0,50}/gi)].slice(0, 6)) all.push(`${url}: …${m[0]}…`);
    if (url.endsWith('swagger-config')) continue;
    const doc = JSON.parse(text);
    expect(doc.info.title).toBe('Tanuvintech REST API');
    const schemas = Object.keys(doc.components.schemas);
    expect(schemas).toContain('TanuvintechErrorResponse');
    const missing = [...text.matchAll(/"#\/components\/schemas\/([^"]+)"/g)].map((m) => m[1]).filter((n) => !schemas.includes(n));
    expect(missing, 'references to schemas that do not exist').toEqual([]);
  }
  await Promise.all([sys.dispose(), ten.dispose(), anon.dispose()]);
  expect(all, all.join('\n')).toEqual([]);
});

test('emails: activation and password reset mails say Tanuvintech (Mailpit)', async () => {
  const mp = await request.newContext();
  const ok = await mp.get(`${MAILPIT}/api/v1/messages?limit=1`).then((r) => r.ok()).catch(() => false);
  test.skip(!ok, `Mailpit API not reachable at ${MAILPIT}`);
  const sys = await Api.sysadmin();
  const email = `m8-brand-${tag}@example.com`;
  await sys.post('/api/user?sendActivationMail=true', {
    authority: 'TENANT_ADMIN', tenantId: { entityType: 'TENANT', id: admin.tenantId }, email, firstName: 'Brand', lastName: 'Check'
  });
  const anon = await request.newContext({ baseURL: BASE_URL });
  await anon.post('/api/noauth/resetPasswordByEmail', { data: { email: admin.email } });
  const wanted = [email, admin.email];
  const messages: any[] = [];
  await expect.poll(async () => {
    const list = await (await mp.get(`${MAILPIT}/api/v1/messages?limit=200`)).json();
    messages.length = 0;
    for (const m of list.messages || []) {
      if ((m.To || []).some((t: any) => wanted.includes(t.Address))) messages.push(m);
    }
    return messages.length;
  }, { timeout: 60_000 }).toBeGreaterThanOrEqual(2);
  const all: string[] = [];
  for (const m of messages) {
    const full = await (await mp.get(`${MAILPIT}/api/v1/message/${m.ID}`)).json();
    expect(full.Subject).toContain('Tanuvintech');
    expect(full.HTML).toContain('Tanuvintech');
    all.push(...findings(`mail "${full.Subject}" subject`, full.Subject));
    all.push(...findings(`mail "${full.Subject}" html`, full.HTML));
    all.push(...findings(`mail "${full.Subject}" from`, JSON.stringify(full.From)));
  }
  await Promise.all([sys.dispose(), anon.dispose(), mp.dispose()]);
  expect(all, all.join('\n')).toEqual([]);
});

test('error and documentation pages are Tanuvintech pages', async ({ page }) => {
  const res = await page.goto('/tvt-errors/missing-page');
  expect(res?.status()).toBe(404);
  await expect(page).toHaveTitle('Page not found - Tanuvintech');
  expect(findings('404 page', await page.content())).toEqual([]);
  const docs = await page.goto('/docs/some/topic');
  expect(docs?.status()).toBe(200);
  await expect(page).toHaveTitle(/Tanuvintech/);
  expect(findings('docs page', await page.content())).toEqual([]);
});
