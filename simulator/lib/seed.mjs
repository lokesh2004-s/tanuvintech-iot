// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Creates the simulator's tenant, tenant administrator and devices through the REST API and writes their access
// tokens to a local file (default simulator/.tokens/devices.json, gitignored). Tokens are generated here, sent once
// with the device, and stored hashed by the server, so this file is the only place they exist. Never commit it.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const ALNUM = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';

export function randomToken(len = 24) {
  const bytes = crypto.randomBytes(len * 2);
  let out = '';
  for (let i = 0; i < bytes.length && out.length < len; i++) {
    if (bytes[i] < 248) out += ALNUM[bytes[i] % 62]; // 248 = 4 * 62: no modulo bias
  }
  return out.length === len ? out : randomToken(len);
}

export class Api {
  constructor(base) {
    this.base = base.replace(/\/$/, '');
    this.jwt = null;
  }

  async call(method, p, body, { raw = false, okStatuses = [200] } = {}) {
    const res = await fetch(this.base + p, {
      method,
      headers: { 'Content-Type': 'application/json', ...(this.jwt ? { 'X-Authorization': 'Bearer ' + this.jwt } : {}) },
      body: body == null ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    if (!okStatuses.includes(res.status)) {
      const e = new Error(`${method} ${p} -> ${res.status} ${text.slice(0, 300)}`);
      e.status = res.status;
      e.body = text;
      throw e;
    }
    if (raw) return text;
    return text ? JSON.parse(text) : null;
  }

  async login(username, password) {
    const r = await this.call('POST', '/api/auth/login', { username, password });
    this.jwt = r.token;
    return r;
  }
}

async function ensureTenantAdmin(api, opts, log) {
  const title = opts.tenant;
  const page = await api.call('GET', `/api/tenantInfos?pageSize=100&page=0&textSearch=${encodeURIComponent(title)}`);
  let tenant = page.data.find((t) => t.title === title);
  if (!tenant) {
    tenant = await api.call('POST', '/api/tenant', { title });
    log(`created tenant "${title}"`);
  }
  const email = opts.adminEmail;
  const password = 'Sim-' + randomToken(20);
  const users = await api.call('GET', `/api/tenant/${tenant.id.id}/users?pageSize=100&page=0&textSearch=${encodeURIComponent(email)}`);
  let user = users.data.find((u) => u.email === email);
  if (!user) {
    user = await api.call('POST', '/api/user?sendActivationMail=false', {
      authority: 'TENANT_ADMIN', tenantId: tenant.id, email, firstName: 'Simulator', lastName: 'Admin',
    });
    log(`created tenant administrator ${email}`);
  }
  // A fresh activation link sets a new random password each seeding run (stored only in the tokens file).
  const link = await api.call('GET', `/api/user/${user.id.id}/activationLink`, null, { raw: true });
  const activateToken = new URL(link.trim()).searchParams.get('activateToken');
  if (activateToken) {
    await api.call('POST', '/api/noauth/activate?sendActivationMail=false', { activateToken, password });
  } else {
    throw new Error('activation link has no token: the administrator is already active; seed with TVT_SIM_TENANT_* credentials instead');
  }
  return { tenantId: tenant.id.id, email, password };
}

async function upsertDevice(api, name, token, type) {
  try {
    const d = await api.call('POST', `/api/device?accessToken=${encodeURIComponent(token)}`, { name, type });
    return d.id.id;
  } catch (e) {
    if (e.status !== 400 || !/already exists/i.test(e.body || '')) throw e;
    // existing device: give it a new token (the old one cannot be read back: it is stored hashed)
    const d = await api.call('GET', `/api/tenant/devices?deviceName=${encodeURIComponent(name)}`);
    const c = await api.call('GET', `/api/device/${d.id.id}/credentials`);
    c.credentialsId = token;
    await api.call('POST', '/api/device/credentials', c);
    return d.id.id;
  }
}

export async function seed(opts, log = console.log) {
  const api = new Api(opts.url);
  let admin;
  if (process.env.TVT_SIM_TENANT_EMAIL && process.env.TVT_SIM_TENANT_PASSWORD) {
    admin = { email: process.env.TVT_SIM_TENANT_EMAIL, password: process.env.TVT_SIM_TENANT_PASSWORD };
  } else {
    const email = process.env.TVT_SIM_SYSADMIN_EMAIL, password = process.env.TVT_SIM_SYSADMIN_PASSWORD;
    if (!email || !password) {
      throw new Error('set TVT_SIM_SYSADMIN_EMAIL and TVT_SIM_SYSADMIN_PASSWORD (or TVT_SIM_TENANT_EMAIL and TVT_SIM_TENANT_PASSWORD)');
    }
    await api.login(email, password);
    admin = await ensureTenantAdmin(api, opts, log);
  }
  await api.login(admin.email, admin.password);

  const devices = new Array(opts.count);
  let next = 0, done = 0;
  const started = Date.now();
  const worker = async () => {
    while (next < opts.count) {
      const i = next++;
      const name = opts.prefix + String(i).padStart(4, '0');
      const token = randomToken(24);
      let id;
      for (let attempt = 0; ; attempt++) {
        try {
          id = await upsertDevice(api, name, token, opts.type);
          break;
        } catch (e) {
          if (e.status === 401 && attempt < 2) { await api.login(admin.email, admin.password); continue; }
          // A dropped connection (no HTTP status) is retried: upsertDevice is idempotent, a device created by the
          // lost request just gets this new token.
          if (e.status === undefined && attempt < 4) {
            log(`${name}: ${e.message}${e.cause ? ' (' + (e.cause.code || e.cause.message) + ')' : ''}, retrying`);
            await new Promise((r) => setTimeout(r, 500 * (attempt + 1)));
            continue;
          }
          throw e;
        }
      }
      devices[i] = { index: i, name, id, token };
      if (++done % 100 === 0) log(`${done}/${opts.count} devices`);
    }
  };
  await Promise.all(Array.from({ length: opts.concurrency }, worker));

  const out = {
    note: 'Simulator device tokens. Local test data: never commit this file.',
    createdAt: new Date().toISOString(),
    url: opts.url,
    tenantAdmin: admin.password ? { email: admin.email, password: admin.password } : { email: admin.email },
    devices,
  };
  fs.mkdirSync(path.dirname(opts.out), { recursive: true });
  fs.writeFileSync(opts.out, JSON.stringify(out, null, 1), { mode: 0o600 });
  log(`wrote ${devices.length} device tokens to ${opts.out} in ${((Date.now() - started) / 1000).toFixed(1)} s`);
  return out;
}
