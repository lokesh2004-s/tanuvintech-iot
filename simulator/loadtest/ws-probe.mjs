#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// WebSocket side of the M5 latency measurement (simulator/loadtest/ws-latency.mjs). Runs in a container on the compose
// network, next to the simulator container, so both read the same (Docker VM) clock. Signs in as the simulator's
// tenant administrator, subscribes like a dashboard does (one ENTITY_DATA command, every device, latest value of one
// key) and writes one line per update: receive time and latency = receive time - the device's send time ("ts").
//
// Usage: node ws-probe.mjs --url http://nginx:80 --tokens /sim/.tokens/wslatency.json --out /out/ws-latency.csv [--key probe]
import fs from 'node:fs';

const args = Object.fromEntries(process.argv.slice(2).reduce((a, x, i, arr) => {
  if (x.startsWith('--')) a.push([x.slice(2), arr[i + 1] && !arr[i + 1].startsWith('--') ? arr[i + 1] : 'true']);
  return a;
}, []));
const base = (args.url || 'http://nginx:80').replace(/\/$/, '');
const key = args.key || 'probe';
const tokens = JSON.parse(fs.readFileSync(args.tokens, 'utf8'));
const out = fs.createWriteStream(args.out, { flags: 'w' });
out.write('recvMs,latencyMs\n');

const login = await fetch(base + '/api/auth/login', {
  method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ username: tokens.tenantAdmin.email, password: tokens.tenantAdmin.password }),
});
if (login.status !== 200) throw new Error('login failed: ' + login.status);
const { token } = await login.json();

let updates = 0, frames = 0, errors = 0;
const ws = new WebSocket(base.replace(/^http/, 'ws') + '/api/ws');
ws.onopen = () => {
  ws.send(JSON.stringify({
    authCmd: { cmdId: 0, token },
    cmds: [{
      type: 'ENTITY_DATA', cmdId: 1,
      query: {
        entityFilter: { type: 'entityType', entityType: 'DEVICE' },
        pageLink: { page: 0, pageSize: 1024 },
        entityFields: [{ type: 'ENTITY_FIELD', key: 'name' }],
        latestValues: [{ type: 'TIME_SERIES', key }],
        keyFilters: [],
      },
      latestCmd: { keys: [{ type: 'TIME_SERIES', key }] },
    }],
  }));
};
ws.onmessage = (ev) => {
  const now = Date.now();
  frames++;
  const m = JSON.parse(ev.data);
  if (m.errorCode) {
    errors++;
    console.log('error frame', JSON.stringify(m));
    return;
  }
  if (frames === 1) {
    console.log(`subscribed: ${m.data?.totalElements ?? '?'} devices`);
  }
  for (const e of m.update || []) {
    const v = e.latest?.TIME_SERIES?.[key];
    if (v && v.ts) {
      updates++;
      out.write(`${now},${now - v.ts}\n`);
    }
  }
};
ws.onclose = (ev) => {
  console.log(`closed ${ev.code} ${ev.reason}`);
  finish(ev.code === 1000 ? 0 : 1);
};

let done = false;
function finish(code) {
  if (done) return;
  done = true;
  console.log(`frames ${frames}, updates ${updates}, error frames ${errors}`);
  out.end(() => process.exit(code));
}
const stop = () => { try { ws.close(1000); } catch { /* closed */ } setTimeout(() => finish(0), 2000); };
process.on('SIGTERM', stop);
process.on('SIGINT', stop);
setInterval(() => console.log(`progress: frames ${frames}, updates ${updates}`), 10000);
