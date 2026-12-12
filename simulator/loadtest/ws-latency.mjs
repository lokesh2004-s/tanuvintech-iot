#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M5 ingest-to-WebSocket latency (docs/OPERATIONS.md "Live update latency"). Starts the same throw-away compose
// project and memory scaling as the M4 load test (docker-compose.loadtest.yml), seeds the devices, then runs two
// containers on the compose network:
//   - ws-probe.mjs: a dashboard-like WebSocket subscription to the "probe" key of every device;
//   - the simulator, sending the rate profile over MQTT and HTTP, with a "probe" key on a share of messages.
// Latency = time the WebSocket update arrives - the device's send time. Both containers read the Docker VM clock.
// Phases come from the simulator's own report (same clock).
//
// Usage: node simulator/loadtest/ws-latency.mjs [--profile 100@60,500@300,100@60] [--devices 1000] [--keep]
// Needs: Docker with Compose v2.24+, the server jar and UI built (README "Local development"). Stop the local
// development stack first: this project uses the whole 4 GB Docker VM budget, like the M4 load test.
import { execFileSync, spawn } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { seed } from '../lib/seed.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, '..', '..');
const args = Object.fromEntries(process.argv.slice(2).reduce((a, x, i, arr) => {
  if (x.startsWith('--')) a.push([x.slice(2), arr[i + 1] && !arr[i + 1].startsWith('--') ? arr[i + 1] : 'true']);
  return a;
}, []));
const PROFILE = args.profile || '100@60,500@300,100@60';
const DEVICES = Number(args.devices || 1000);
const HTTP_SHARE = Number(args['http-share'] ?? 0.2);
const PROBE_SHARE = Number(args['probe-share'] ?? 0.05);
const TARGET_P99_MS = 2000;
const PROJECT = 'tvt-wslatency';
const HTTP_PORT = 28080, MQTT_PORT = 21883;
const NODE_IMAGE = args['node-image'] || 'node:22.12.0-alpine3.21';
const out = path.join(repo, 'simulator', 'out', 'ws-' + new Date().toISOString().replace(/[:.]/g, '-'));
fs.mkdirSync(out, { recursive: true });
const logFile = fs.createWriteStream(path.join(out, 'ws-latency.log'), { flags: 'a' });
const log = (...m) => { const s = `[${new Date().toISOString()}] ${m.join(' ')}`; console.log(s); logFile.write(s + '\n'); };

const envFile = path.join(out, 'wslatency.env');
fs.writeFileSync(envFile, [
  `TVT_DB_PASSWORD=${crypto.randomBytes(18).toString('base64url')}`,
  `TVT_HTTP_PORT=${HTTP_PORT}`, `TVT_MQTT_PORT=${MQTT_PORT}`, `TVT_MAILPIT_PORT=28025`,
].join('\n') + '\n');
const compose = ['compose', '-p', PROJECT, '-f', path.join(repo, 'deploy', 'docker-compose.yml'),
  '-f', path.join(here, 'docker-compose.loadtest.yml'), '--env-file', envFile];
const docker = (a, opts = {}) => execFileSync('docker', a, { encoding: 'utf8', maxBuffer: 1 << 28, ...opts });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function readDemoSeed() {
  const env = {};
  for (const line of fs.readFileSync(path.join(repo, 'deploy', 'seed', 'demo.env'), 'utf8').split(/\r?\n/)) {
    const m = line.match(/^([A-Z_]+)=(.*)$/);
    if (m) env[m[1]] = m[2];
  }
  return env;
}

async function waitHttp(url, okCodes, timeoutMs) {
  const end = Date.now() + timeoutMs;
  while (Date.now() < end) {
    try {
      if (okCodes.includes((await fetch(url)).status)) return;
    } catch { /* not up yet */ }
    await sleep(3000);
  }
  throw new Error(`timeout waiting for ${url}`);
}

function container(name, cmd, onLine) {
  const p = spawn('docker', ['run', '--rm', '--name', name, '--network', `${PROJECT}_default`, '--memory', '256m',
    '-v', `${path.join(repo, 'simulator')}:/sim:ro`, '-v', `${out}:/out`, NODE_IMAGE, ...cmd],
  { stdio: ['ignore', 'pipe', 'inherit'] });
  let buf = '';
  p.stdout.on('data', (c) => {
    buf += c;
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i).trim();
      buf = buf.slice(i + 1);
      log(name, line);
      onLine?.(line);
    }
  });
  return { proc: p, exited: new Promise((res) => p.on('exit', res)) };
}

function pct(sorted, p) {
  if (!sorted.length) return null;
  return sorted[Math.min(sorted.length - 1, Math.ceil(p / 100 * sorted.length) - 1)];
}

async function main() {
  const result = { profile: PROFILE, devices: DEVICES, httpShare: HTTP_SHARE, probeShare: PROBE_SHARE, targetP99Ms: TARGET_P99_MS, startedAt: new Date().toISOString() };
  result.host = { docker: docker(['info', '--format', '{{.NCPU}} CPUs, {{.MemTotal}} bytes, {{.OperatingSystem}}, kernel {{.KernelVersion}}']).trim() };
  try {
    log('starting compose project', PROJECT);
    docker([...compose, 'up', '-d'], { stdio: 'inherit' });
    await waitHttp(`http://localhost:${HTTP_PORT}/api/auth/user`, [401], 600000);
    log('server up');

    const demo = readDemoSeed();
    process.env.TVT_SIM_SYSADMIN_EMAIL = demo.TVT_SEED_SYSADMIN_EMAIL;
    process.env.TVT_SIM_SYSADMIN_PASSWORD = demo.TVT_SEED_SYSADMIN_PASSWORD;
    const tokensFile = path.join(repo, 'simulator', '.tokens', 'wslatency.json');
    await seed({ url: `http://localhost:${HTTP_PORT}`, count: DEVICES, prefix: 'sim-', type: 'simulator', tenant: 'WS latency', adminEmail: 'wslatency-admin@example.com', out: tokensFile, concurrency: 8 }, log);
    // the probe key must exist on the devices' page before the subscription starts sending updates for it
    const first = JSON.parse(fs.readFileSync(tokensFile, 'utf8')).devices[0].token;
    await fetch(`http://localhost:${HTTP_PORT}/api/v1/${first}/telemetry`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{"probe":0}' });

    let subscribed;
    const subscribedP = new Promise((r) => { subscribed = r; });
    const probe = container('tvt-ws-probe', ['node', '/sim/loadtest/ws-probe.mjs', '--url', 'http://nginx:80',
      '--tokens', '/sim/.tokens/wslatency.json', '--out', '/out/ws-latency.csv'], (line) => { if (/^subscribed:/.test(line)) subscribed(); });
    await Promise.race([subscribedP, sleep(60000).then(() => { throw new Error('WebSocket probe did not subscribe within 60 s'); })]);

    const sim = container('tvt-wslat-sim', ['node', '/sim/bin/tvt-sim.mjs', 'run', '--tokens', '/sim/.tokens/wslatency.json',
      '--protocol', HTTP_SHARE > 0 ? 'mixed' : 'mqtt', '--http-share', String(HTTP_SHARE), '--mqtt', 'tvt-server:1883',
      '--http', 'http://nginx:80', '--profile', PROFILE, '--keys', '4', '--probe-share', String(PROBE_SHARE),
      '--report', '/out/sim-report.json']);
    const code = await sim.exited;
    if (code !== 0) throw new Error('simulator exited with ' + code);
    await sleep(10000);
    docker(['stop', '-t', '10', 'tvt-ws-probe']);
    await probe.exited;

    const simReport = JSON.parse(fs.readFileSync(path.join(out, 'sim-report.json'), 'utf8'));
    const rows = fs.readFileSync(path.join(out, 'ws-latency.csv'), 'utf8').trim().split(/\r?\n/).slice(1)
      .map((l) => l.split(',').map(Number));
    result.probesSent = simReport.lastProbe;
    result.updatesReceived = rows.length;
    result.phases = simReport.phases.map((ph) => {
      const lat = rows.filter(([t]) => t >= ph.startMs && t < ph.endMs + 5000).map(([, l]) => l).sort((a, b) => a - b);
      return {
        phase: ph.phase, targetRate: ph.targetRate, seconds: Math.round((ph.endMs - ph.startMs) / 1000),
        sentPerSec: ph.sentPerSec ?? null, samples: lat.length,
        p50: pct(lat, 50), p95: pct(lat, 95), p99: pct(lat, 99), max: lat.length ? lat[lat.length - 1] : null,
      };
    });
    const burst = result.phases.reduce((a, p) => (p.targetRate > (a?.targetRate ?? -1) ? p : a), null);
    result.burst = burst;
    result.pass = !!burst && burst.samples > 0 && burst.p99 < TARGET_P99_MS;
    log('result', JSON.stringify(result.phases));
    log(result.pass ? `PASS: p99 ${burst.p99} ms at ${burst.targetRate} msg/s` : `FAIL: burst p99 ${burst?.p99} ms`);
  } catch (e) {
    result.error = String(e.stack || e);
    log('ERROR', result.error);
  } finally {
    for (const n of ['tvt-wslat-sim', 'tvt-ws-probe']) {
      try { docker(['rm', '-f', n], { stdio: 'ignore' }); } catch { /* gone */ }
    }
    if (args.keep !== 'true') {
      log('removing compose project');
      try { docker([...compose, 'down', '-v'], { stdio: 'inherit' }); } catch (e) { log('compose down failed', e.message); }
    }
    fs.writeFileSync(path.join(out, 'result.json'), JSON.stringify(result, null, 2));
    log('wrote', path.join(out, 'result.json'));
  }
  process.exit(result.pass ? 0 : 1);
}

main();
