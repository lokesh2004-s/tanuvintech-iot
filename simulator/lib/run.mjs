// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Drives N virtual devices over MQTT and/or HTTP at a total message rate that follows a profile of phases
// ("100@3600,500@300" = 100 msg/s for an hour, then 500 msg/s for five minutes). Every message carries the send time
// as its "ts", so ingest-to-storage latency can be measured on the server side.
import http from 'node:http';
import { MqttClient } from './mqtt.mjs';
import { DeviceSeries } from './values.mjs';

export function parseProfile(s) {
  return s.split(',').map((part) => {
    const m = part.trim().match(/^(\d+(?:\.\d+)?)@(\d+)$/);
    if (!m) throw new Error(`bad profile phase "${part}" (want <msgPerSec>@<seconds>)`);
    return { rate: Number(m[1]), seconds: Number(m[2]) };
  });
}

export function percentile(sorted, p) {
  if (!sorted.length) return null;
  const i = Math.min(sorted.length - 1, Math.max(0, Math.ceil((p / 100) * sorted.length) - 1));
  return sorted[i];
}

function summarize(samples) {
  const s = Float64Array.from(samples).sort();
  return { count: s.length, p50: percentile(s, 50), p95: percentile(s, 95), p99: percentile(s, 99), max: s.length ? s[s.length - 1] : null };
}

class Stats {
  constructor() { this.reset(); }
  reset() { this.sent = 0; this.acked = 0; this.failed = 0; this.http429 = 0; this.http4xx = 0; this.http5xx = 0; this.shed = 0; this.lat = []; }
}

export async function run(opts, log = console.log) {
  const phases = parseProfile(opts.profile);
  const all = opts.devices.slice(0, opts.count);
  const httpAgent = new http.Agent({ keepAlive: true, maxSockets: opts.httpSockets });
  const httpUrl = opts.http ? new URL(opts.http) : null;

  const devs = all.map((d, i) => {
    const useHttp = opts.protocol === 'http' || (opts.protocol === 'mixed' && i < Math.round(all.length * opts.httpShare));
    return { ...d, proto: useHttp ? 'http' : 'mqtt', series: new DeviceSeries(d.index ?? i, opts.keys, opts.values), inflight: 0, client: null, ready: useHttp, blockedUntil: 0 };
  });
  const mqttDevs = devs.filter((d) => d.proto === 'mqtt');
  log(`${devs.length} devices: ${mqttDevs.length} MQTT, ${devs.length - mqttDevs.length} HTTP; ${opts.keys} keys per message; profile ${opts.profile}`);

  let stopping = false;
  let reconnects = 0, connectFailures = 0;
  const connect = async (d) => {
    while (!stopping) {
      const c = new MqttClient({ host: opts.mqttHost, port: opts.mqttPort, clientId: 'tvt-sim-' + d.name, username: d.token, keepAlive: 60 });
      try {
        await c.connect();
        d.client = c;
        d.ready = true;
        c.on('error', () => {});
        c.on('close', () => {
          d.ready = false;
          d.inflight = 0;
          if (!stopping) { reconnects++; setTimeout(() => connect(d), 2000); }
        });
        return;
      } catch (e) {
        connectFailures++;
        if (e.code === 4 || e.code === 5) { log(`device ${d.name}: ${e.message}; not retrying`); return; }
        await new Promise((r) => setTimeout(r, 5000));
      }
    }
  };
  // ramp up connections at connectRate per second
  const t0 = Date.now();
  for (let i = 0; i < mqttDevs.length; i++) {
    connect(mqttDevs[i]);
    if ((i + 1) % opts.connectRate === 0) await new Promise((r) => setTimeout(r, 1000));
  }
  const deadline = Date.now() + 120000;
  while (mqttDevs.some((d) => !d.ready) && Date.now() < deadline) await new Promise((r) => setTimeout(r, 200));
  log(`connected ${mqttDevs.filter((d) => d.ready).length}/${mqttDevs.length} MQTT devices in ${((Date.now() - t0) / 1000).toFixed(1)} s (${connectFailures} failed attempts)`);

  let rr = 0;
  let probeSeq = 0;
  const sendOne = (d, st) => {
    const now = Date.now();
    const values = d.series.next();
    if (opts.probeShare > 0 && Math.random() < opts.probeShare) values.probe = ++probeSeq;
    const body = JSON.stringify({ ts: now, values });
    d.inflight++;
    st.sent++;
    const done = (ok) => {
      d.inflight = Math.max(0, d.inflight - 1);
      if (ok) { st.acked++; st.lat.push(Date.now() - now); } else st.failed++;
    };
    if (d.proto === 'mqtt') {
      d.client.publish('v1/devices/me/telemetry', body, opts.qos).then(() => done(true), () => done(false));
    } else {
      const req = http.request({
        host: httpUrl.hostname, port: httpUrl.port || 80, method: 'POST', agent: httpAgent,
        path: `/api/v1/${encodeURIComponent(d.token)}/telemetry`, headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body) },
      }, (res) => {
        res.resume();
        if (res.statusCode === 200) done(true);
        else {
          done(false);
          if (res.statusCode === 429) {
            st.http429++;
            d.blockedUntil = Date.now() + 1000 * Number(res.headers['retry-after'] || 1);
          } else if (res.statusCode >= 500) st.http5xx++;
          else st.http4xx++;
        }
      });
      req.on('error', () => done(false));
      req.end(body);
    }
  };

  const report = { startedAt: new Date().toISOString(), options: { ...opts, devices: undefined }, phases: [], intervals: [] };
  for (const [pi, ph] of phases.entries()) {
    const st = new Stats();
    const iv = new Stats();
    const start = Date.now();
    const end = start + ph.seconds * 1000;
    let due = 0;
    let lastIv = start;
    log(`phase ${pi + 1}/${phases.length}: ${ph.rate} msg/s for ${ph.seconds} s (start ${start})`);
    while (Date.now() < end) {
      const now = Date.now();
      const target = Math.floor(((now - start) / 1000) * ph.rate);
      let debt = target - due;
      // at most two seconds of debt: beyond that the server is not keeping up and messages are shed
      if (debt > ph.rate * 2) { st.shed += debt - ph.rate * 2; iv.shed += debt - ph.rate * 2; due += debt - ph.rate * 2; debt = ph.rate * 2; }
      let tries = 0;
      while (debt > 0 && tries < devs.length) {
        const d = devs[rr];
        rr = (rr + 1) % devs.length;
        tries++;
        if (!d.ready || d.inflight >= opts.maxInflight || d.blockedUntil > now) continue;
        const before = st.sent;
        sendOne(d, st);
        iv.sent += st.sent - before;
        due++;
        debt--;
      }
      if (now - lastIv >= opts.intervalSec * 1000) {
        const secs = (now - lastIv) / 1000;
        const ackedNow = st.acked - (iv.ackBase || 0);
        iv.ackBase = st.acked;
        const row = {
          t: Math.round((now - t0) / 1000), phase: pi + 1, targetRate: ph.rate,
          sentPerSec: +(iv.sent / secs).toFixed(1), ackedPerSec: +(ackedNow / secs).toFixed(1),
          failedTotal: st.failed, http429Total: st.http429, shedTotal: st.shed,
          inflight: devs.reduce((a, d) => a + d.inflight, 0), connected: mqttDevs.filter((d) => d.ready).length,
        };
        report.intervals.push(row);
        log(JSON.stringify(row));
        iv.sent = 0;
        lastIv = now;
      }
      await new Promise((r) => setTimeout(r, opts.tickMs));
    }
    const elapsed = (Date.now() - start) / 1000;
    const phaseReport = {
      phase: pi + 1, targetRate: ph.rate, seconds: ph.seconds, startMs: start, endMs: Date.now(), sent: st.sent, acked: st.acked, failed: st.failed,
      http429: st.http429, http4xx: st.http4xx, http5xx: st.http5xx, shed: st.shed,
      sendRate: +(st.sent / elapsed).toFixed(1), ackRate: +(st.acked / elapsed).toFixed(1),
      ackLatencyMs: summarize(st.lat),
    };
    report.phases.push(phaseReport);
    log('phase done ' + JSON.stringify(phaseReport));
  }

  // let in-flight messages finish, then disconnect
  const drainUntil = Date.now() + 30000;
  while (devs.some((d) => d.inflight > 0) && Date.now() < drainUntil) await new Promise((r) => setTimeout(r, 200));
  stopping = true;
  report.reconnects = reconnects;
  report.connectFailures = connectFailures;
  report.lastProbe = probeSeq;
  report.finishedAt = new Date().toISOString();
  for (const d of mqttDevs) d.client?.end();
  httpAgent.destroy();
  return report;
}
