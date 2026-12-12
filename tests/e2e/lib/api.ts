// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import { APIRequestContext, expect, Page, request } from '@playwright/test';
import { randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

export const BASE_URL = process.env.TVT_E2E_BASE_URL || 'http://localhost:8080';

/** Seed sysadmin: environment first, then the local demo seed (deploy/seed/demo.env, demo credentials only). */
export function sysadmin(): { email: string; password: string } {
  let email = process.env.TVT_E2E_SYSADMIN_EMAIL;
  let password = process.env.TVT_E2E_SYSADMIN_PASSWORD;
  if (!email || !password) {
    const env = readFileSync(join(__dirname, '..', '..', '..', 'deploy', 'seed', 'demo.env'), 'utf8');
    const get = (k: string) => (env.match(new RegExp(`^${k}=(.*)$`, 'm')) || [])[1]?.trim();
    email = email || get('TVT_SEED_SYSADMIN_EMAIL');
    password = password || get('TVT_SEED_SYSADMIN_PASSWORD');
  }
  if (!email || !password) {
    throw new Error('No sysadmin credentials: set TVT_E2E_SYSADMIN_EMAIL / TVT_E2E_SYSADMIN_PASSWORD');
  }
  return { email, password };
}

/** A password that meets the M2 policy (10-72 chars), unique per run, never written to disk. */
export function newPassword(): string {
  return 'E2e-' + randomBytes(9).toString('base64url') + '-9a';
}

export function runTag(): string {
  return Date.now().toString(36) + randomBytes(2).toString('hex');
}

export class Api {
  private constructor(public readonly ctx: APIRequestContext, public readonly token: string) {}

  static async login(username: string, password: string): Promise<Api> {
    const anon = await request.newContext({ baseURL: BASE_URL });
    const res = await anon.post('/api/auth/login', { data: { username, password } });
    expect(res.status(), `login ${username}`).toBe(200);
    const { token } = await res.json();
    await anon.dispose();
    const ctx = await request.newContext({
      baseURL: BASE_URL,
      extraHTTPHeaders: { 'X-Authorization': `Bearer ${token}` }
    });
    return new Api(ctx, token);
  }

  static async sysadmin(): Promise<Api> {
    const s = sysadmin();
    return Api.login(s.email, s.password);
  }

  async get(url: string) {
    const res = await this.ctx.get(url);
    expect(res.ok(), `GET ${url} -> ${res.status()}`).toBeTruthy();
    return res.json();
  }

  async post(url: string, data: unknown) {
    const res = await this.ctx.post(url, { data });
    expect(res.ok(), `POST ${url} -> ${res.status()} ${await res.text()}`).toBeTruthy();
    const text = await res.text();
    return text ? JSON.parse(text) : null;
  }

  async dispose() {
    await this.ctx.dispose();
  }
}

/** Activates a user from an activation link (as the user would by opening it) and sets the password. */
export async function activate(activationLink: string, password: string): Promise<void> {
  const tokenParam = new URL(activationLink, BASE_URL).searchParams.get('activateToken');
  expect(tokenParam, 'activation token in link').toBeTruthy();
  const anon = await request.newContext({ baseURL: BASE_URL });
  const res = await anon.post('/api/noauth/activate?sendActivationMail=false', {
    data: { activateToken: tokenParam, password }
  });
  expect(res.status(), `activate -> ${await res.text()}`).toBe(200);
  await anon.dispose();
}

export interface TenantAdmin {
  tenantId: string;
  tenantTitle: string;
  email: string;
  password: string;
}

/** A fresh tenant with an activated tenant administrator, created through the sysadmin REST API. */
export async function createTenantWithAdmin(tag: string): Promise<TenantAdmin> {
  const sys = await Api.sysadmin();
  const tenantTitle = `E2E Tenant ${tag}`;
  const tenant = await sys.post('/api/tenant', { title: tenantTitle });
  const email = `e2e-admin-${tag}@example.com`;
  const user = await sys.post('/api/user?sendActivationMail=false', {
    authority: 'TENANT_ADMIN',
    tenantId: tenant.id,
    email,
    firstName: 'E2E',
    lastName: 'Admin'
  });
  const link = await (await sys.ctx.get(`/api/user/${user.id.id}/activationLink`)).text();
  const password = newPassword();
  await activate(link, password);
  await sys.dispose();
  return { tenantId: tenant.id.id, tenantTitle, email, password };
}

/** Signs in through the login page. */
export async function uiLogin(page: Page, email: string, password: string): Promise<void> {
  await page.goto('/login');
  await page.locator('input#username-input, input[formcontrolname="username"]').first().fill(email);
  await page.locator('input#password-input, input[formcontrolname="password"]').first().fill(password);
  await page.getByRole('button', { name: /^(sign in|log ?in)$/i }).click();
  await page.waitForURL(/\/home/, { timeout: 60_000 });
}

/** Device API (HTTP transport through nginx): returns the HTTP status of a telemetry post. */
export async function postTelemetry(token: string, payload: object): Promise<number> {
  const anon = await request.newContext({ baseURL: BASE_URL });
  const res = await anon.post(`/api/v1/${encodeURIComponent(token)}/telemetry`, { data: payload });
  const status = res.status();
  await anon.dispose();
  return status;
}
