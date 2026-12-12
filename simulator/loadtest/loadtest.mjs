#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M4 load test (docs/OPERATIONS.md "Load test"). Starts a throw-away compose project, seeds the devices, runs the
// simulator in a container on the compose network, and measures:
//   - ingest throughput (messages acknowledged, rows stored) per phase
//   - ingest-to-storage latency: a trigger stamps clock_timestamp() on every stored "probe" row; latency is that
//     time minus the device's send time ("ts"); the simulator and PostgreSQL share the Docker VM clock
//   - CPU and memory per container (docker stats every 5 s)
//   - WAL: bytes written (LSN difference) and the gzip WAL archive growth, per phase
//   - nightly dump size (pg_dump custom format, compress 6, as deploy/backup/backup-dump.sh), before and after
//     compression
//   - TimescaleDB compression ratio after compressing every chunk, on the live data and on a full-day sample at
//     production density (same value generator)
//
// Usage: node simulator/loadtest/loadtest.mjs [--profile 100@3600,500@300,100@300] [--devices 1000] [--keep]
//        node simulator/loadtest/loadtest.mjs --attach simulator/out/<run> [--keep]   (finish a run whose driver died)
// Stalls (host sleep, VM pause: gaps over 30 s between probe rows) are reported per phase with the valid windows.
// Needs: Docker with Compose v2.24+, the server jar and UI built (README "Local development").
import { execFileSync, spawn } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { seed } from '../lib/seed.mjs';
import { DeviceSeries } from '../lib/values.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, '..', '..');
const args = Object.fromEntries(process.argv.slice(2).reduce((a, x, i, arr) => {
  if (x.startsWith('--')) a.push([x.slice(2), arr[i + 1] && !arr[i + 1].startsWith('--') ? arr[i + 1] : 'true']);
  return a;
}, []));
const PROFILE = args.profile || '100@3600,500@300,100@300';
const DEVICES = Number(args.devices || 1000);
const KEYS = Number(args.keys || 4);
const HTTP_SHARE = Number(args['http-share'] ?? 0.2);
const PROBE_SHARE = Number(args['probe-share'] ?? 0.05);
const DENSITY_DEVICES = Number(args['density-devices'] || 100);
const PROJECT = 'tvt-loadtest';
const HTTP_PORT = 28080, MQTT_PORT = 21883;
const SIM_IMAGE = args['node-image'] || 'node:22.12.0-alpine3.21';
// --attach <out dir>: the driver of a running test died (for example its terminal closed). Re-attach to the stack and
// the tvt-sim container that run left behind, wait for the simulator to finish, then measure as usual. Resource
// samples come from <out>/docker-stats.csv if something else kept sampling; WAL per phase comes from the archive's
// file times, since the driver's in-memory WAL checkpoints are gone.
const ATTACH = args.attach && args.attach !== 'true' ? path.resolve(args.attach) : null;
const STALL_MS = 30000; // a gap this long between probe rows is a stall (host sleep, VM pause), cut from the stats
const SETTLE_MS = 60000; // and this long after it, while the backlog drains
const out = ATTACH || path.join(repo, 'simulator', 'out', new Date().toISOString().replace(/[:.]/g, '-'));
fs.mkdirSync(out, { recursive: true });
const logFile = fs.createWriteStream(path.join(out, 'loadtest.log'), { flags: 'a' });
const log = (...m) => { const s = `[${new Date().toISOString()}] ${m.join(' ')}`; console.log(s); logFile.write(s + '\n'); };

const envFile = path.join(out, 'loadtest.env');
if (!ATTACH) {
  fs.writeFileSync(envFile, [
    `TVT_DB_PASSWORD=${crypto.randomBytes(18).toString('base64url')}`,
    `TVT_HTTP_PORT=${HTTP_PORT}`, `TVT_MQTT_PORT=${MQTT_PORT}`, `TVT_MAILPIT_PORT=28025`,
  ].join('\n') + '\n');
}
const compose = ['compose', '-p', PROJECT, '-f', path.join(repo, 'deploy', 'docker-compose.yml'),
  '-f', path.join(here, 'docker-compose.loadtest.yml'), '--env-file', envFile];
const docker = (a, opts = {}) => execFileSync('docker', a, { encoding: 'utf8', maxBuffer: 1 << 28, ...opts });
const pgc = () => docker([...compose, 'ps', '-q', 'postgres']).trim();
const psql = (sql) => docker(['exec', '-i', pgc(), 'sh', '-c', 'psql -X -q -t -A -F "|" -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'], { input: sql }).trim();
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
      const r = await fetch(url);
      if (okCodes.includes(r.status)) return;
    } catch { /* not up yet */ }
    await sleep(3000);
  }
  throw new Error(`timeout waiting for ${url}`);
}

function walState() {
  psql('SELECT pg_switch_wal();');
  const end = Date.now() + 60000;
  // wait until the archiver has caught up with the switched segment
  while (Date.now() < end) {
    const [failed, ready] = psql("SELECT failed_count, (SELECT count(*) FROM pg_ls_dir('pg_wal/archive_status') f WHERE f LIKE '%.ready') FROM pg_stat_archiver;").split('|').map(Number);
    if (ready === 0) {
      const lsn = psql('SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), \'0/0\')::bigint;');
      const archive = docker(['exec', pgc(), 'sh', '-c', 'du -sb /wal-archive | cut -f1; ls /wal-archive | wc -l']).trim().split(/\s+/).map(Number);
      return { at: Date.now(), lsnBytes: Number(lsn), archiveBytes: archive[0], archiveFiles: archive[1], archiveFailures: failed };
    }
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 1000); // synchronous 1 s pause
  }
  throw new Error('WAL archiver did not catch up within 60 s');
}

function startStats(file) {
  const rows = [];
  let stop = false;
  (async () => {
    while (!stop) {
      try {
        const t = Date.now();
        const lines = docker(['stats', '--no-stream', '--format', '{{json .}}']).trim().split(/\r?\n/);
        for (const l of lines) {
          const s = JSON.parse(l);
          if (!s.Name.startsWith(PROJECT) && !s.Name.startsWith('tvt-sim')) continue;
          const mem = s.MemUsage.split('/')[0].trim();
          const mib = /GiB/.test(mem) ? parseFloat(mem) * 1024 : /MiB/.test(mem) ? parseFloat(mem) : /KiB/.test(mem) ? parseFloat(mem) / 1024 : parseFloat(mem) / 1048576;
          rows.push({ t, name: s.Name.replace(PROJECT + '-', '').replace(/-1$/, ''), cpu: parseFloat(s.CPUPerc), memMiB: +mib.toFixed(1) });
        }
      } catch { /* a container may be restarting */ }
      await sleep(5000);
    }
  })();
  return { rows, stop: () => { stop = true; fs.writeFileSync(file, 'epochMs,container,cpuPercent,memMiB\n' + rows.map((r) => `${r.t},${r.name},${r.cpu},${r.memMiB}`).join('\n') + '\n'); } };
}

function statsFor(rows, from, to) {
  const by = {};
  for (const r of rows.filter((x) => x.t >= from && x.t <= to)) (by[r.name] ||= []).push(r);
  const res = {};
  for (const [n, rs] of Object.entries(by)) {
    const cpu = rs.map((r) => r.cpu), mem = rs.map((r) => r.memMiB);
    res[n] = { samples: rs.length, cpuAvg: +(cpu.reduce((a, b) => a + b, 0) / cpu.length).toFixed(1), cpuMax: Math.max(...cpu), memAvgMiB: +(mem.reduce((a, b) => a + b, 0) / mem.length).toFixed(0), memMaxMiB: Math.max(...mem) };
  }
  return res;
}

function readStatsCsv(file) {
  if (!fs.existsSync(file)) return [];
  return fs.readFileSync(file, 'utf8').split(/\r?\n/).slice(1).filter(Boolean).map((l) => {
    const [t, name, cpu, memMiB] = l.split(',');
    return { t: Number(t), name, cpu: Number(cpu), memMiB: Number(memMiB) };
  });
}

// WAL archived in a window, from the archive files' modification times (seconds, Docker VM clock). Each file is one
// 16 MiB segment, gzip-compressed by archive_command.
function walFromArchive(from, to) {
  const files = docker(['exec', pgc(), 'sh', '-c', 'stat -c "%Y %s" /wal-archive/* 2>/dev/null || true']).trim().split(/\r?\n/).filter(Boolean)
    .map((l) => l.split(' ').map(Number)).filter(([mt]) => mt * 1000 >= from && mt * 1000 < to);
  const gz = files.reduce((a, [, s]) => a + s, 0);
  const secs = (to - from) / 1000;
  return { segments: files.length, segmentBytes: files.length * 16777216, archivedGzBytes: gz, segmentBytesPerSec: Math.round(files.length * 16777216 / secs), archivedGzBytesPerSec: Math.round(gz / secs), source: 'archive file times' };
}

// Stalls inside [start, end): gaps longer than STALL_MS between consecutive probe rows. Returns the stalls and the
// valid windows (the phase minus each stall and SETTLE_MS after it).
function validWindows(start, end) {
  const gaps = psql(`SELECT prev, ts FROM (SELECT ts, lag(ts) OVER (ORDER BY ts) prev FROM tvt_lat WHERE ts >= ${start} AND ts < ${end}) x WHERE ts - prev > ${STALL_MS} ORDER BY ts;`)
    .split(/\r?\n/).filter(Boolean).map((l) => l.split('|').map(Number));
  const windows = [];
  let from = start;
  for (const [g0, g1] of gaps) { if (g0 > from) windows.push([from, g0]); from = Math.min(end, g1 + SETTLE_MS); }
  if (end > from) windows.push([from, end]);
  return { stalls: gaps.map(([a, b]) => ({ from: new Date(a).toISOString(), to: new Date(b).toISOString(), seconds: Math.round((b - a) / 1000) })), windows };
}

function dumpSize(label) {
  const t = Date.now();
  const bytes = Number(docker(['exec', pgc(), 'sh', '-c',
    'pg_dump -U "$POSTGRES_USER" --format=custom --compress=6 --file=/tmp/tvt-dump.bin "$POSTGRES_DB" && stat -c %s /tmp/tvt-dump.bin && rm -f /tmp/tvt-dump.bin']).trim());
  const r = { label, bytes, seconds: +((Date.now() - t) / 1000).toFixed(1) };
  log('dump', JSON.stringify(r));
  return r;
}

async function loadDensitySample(table, mode) {
  // A full day at production density for DENSITY_DEVICES devices: one message per device every 10 s
  // (1,000 devices x 0.1 msg/s = 100 msg/s), KEYS keys, values from the simulator's generator.
  psql(`DROP TABLE IF EXISTS ${table};
CREATE TABLE ${table} (entity_id uuid NOT NULL, key int NOT NULL, ts bigint NOT NULL, bool_v boolean, str_v varchar(10000000), long_v bigint, dbl_v double precision, json_v json, CONSTRAINT ${table}_pkey PRIMARY KEY (entity_id, key, ts));
SELECT create_hypertable('${table}', 'ts', chunk_time_interval => 86400000, if_not_exists => true);
SELECT set_integer_now_func('${table}', 'tvt_unix_now_ms', replace_if_exists => true);
ALTER TABLE ${table} SET (timescaledb.compress, timescaledb.compress_segmentby = 'entity_id, key', timescaledb.compress_orderby = 'ts DESC');`);
  const day0 = Math.floor(Date.now() / 86400000) * 86400000 - 3 * 86400000; // a whole UTC day, three days ago
  const child = spawn('docker', ['exec', '-i', pgc(), 'sh', '-c', `psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "\\copy ${table} (entity_id, key, ts, dbl_v) FROM STDIN"`], { stdio: ['pipe', 'inherit', 'inherit'] });
  let rows = 0;
  for (let d = 0; d < DENSITY_DEVICES; d++) {
    const id = crypto.randomUUID();
    const series = new DeviceSeries(d, KEYS, mode);
    const lines = [];
    for (let ts = day0 + Math.floor(Math.random() * 10000); ts < day0 + 86400000; ts += 10000) {
      const v = Object.values(series.next());
      for (let k = 0; k < v.length; k++) { lines.push(`${id}\t${1000 + k}\t${ts}\t${v[k]}`); rows++; }
    }
    if (!child.stdin.write(lines.join('\n') + '\n')) await new Promise((r) => child.stdin.once('drain', r));
  }
  child.stdin.end();
  await new Promise((res, rej) => child.on('exit', (c) => (c === 0 ? res() : rej(new Error('copy failed ' + c)))));
  return rows;
}

function compressAndMeasure(table) {
  const [rows, before] = psql(`SELECT (SELECT count(*) FROM ${table}), (SELECT hypertable_size('${table}'));`).split('|').map(Number);
  const t = Date.now();
  psql(`SELECT count(compress_chunk(c, if_not_compressed => true)) FROM show_chunks('${table}') c;`);
  const secs = (Date.now() - t) / 1000;
  const [cb, ca, chunks] = psql(`SELECT sum(before_compression_total_bytes), sum(after_compression_total_bytes), count(*) FROM chunk_compression_stats('${table}') WHERE compression_status = 'Compressed';`).split('|').map(Number);
  const after = Number(psql(`SELECT hypertable_size('${table}');`));
  const r = {
    table, rows, chunksCompressed: chunks, hypertableBytesBefore: before, hypertableBytesAfter: after,
    chunkBytesBefore: cb, chunkBytesAfter: ca, ratio: +(cb / ca).toFixed(2),
    bytesPerRowBefore: +(before / rows).toFixed(1), bytesPerRowAfter: +(after / rows).toFixed(2), compressSeconds: +secs.toFixed(1),
  };
  log('compression', JSON.stringify(r));
  return r;
}

async function main() {
  log(`output: ${out}`);
  log(`profile ${PROFILE}, ${DEVICES} devices (${Math.round(HTTP_SHARE * 100)}% HTTP), ${KEYS} keys, probe share ${PROBE_SHARE}`);
  const result = { profile: PROFILE, devices: DEVICES, keys: KEYS, httpShare: HTTP_SHARE, probeShare: PROBE_SHARE, startedAt: new Date().toISOString() };
  result.host = { docker: docker(['info', '--format', '{{.NCPU}} CPUs, {{.MemTotal}} bytes, {{.OperatingSystem}}, kernel {{.KernelVersion}}']).trim() };

  let stats, wal = null, phases = [], simReport;
  if (ATTACH) {
    log('attached to', out, '- waiting for the tvt-sim container to finish');
    try { docker(['wait', 'tvt-sim']); } catch { /* already gone (--rm) */ }
    for (let i = 0; i < 30 && !fs.existsSync(path.join(out, 'sim-report.json')); i++) await sleep(1000);
    await sleep(10000);
    simReport = JSON.parse(fs.readFileSync(path.join(out, 'sim-report.json'), 'utf8'));
    stats = { rows: readStatsCsv(path.join(out, 'docker-stats.csv')) };
    phases = simReport.phases.map((sp) => ({ phase: sp.phase, rate: sp.targetRate, start: sp.startMs, end: sp.endMs }));
    result.attached = 'The first driver died during the run; measured by --attach. Resource samples only where docker-stats.csv has them; WAL from archive file times.';
  } else {
    ({ stats, wal, phases, simReport } = await startAndRun(result));
  }
  return analyse(result, stats, wal, phases, simReport);
}

async function startAndRun(result) {
  log('starting compose project', PROJECT);
  docker([...compose, 'up', '-d'], { stdio: 'inherit' });
  await waitHttp(`http://localhost:${HTTP_PORT}/api/auth/user`, [401], 600000);
  log('server up');

  const demo = readDemoSeed();
  process.env.TVT_SIM_SYSADMIN_EMAIL = demo.TVT_SEED_SYSADMIN_EMAIL;
  process.env.TVT_SIM_SYSADMIN_PASSWORD = demo.TVT_SEED_SYSADMIN_PASSWORD;
  const tokensFile = path.join(repo, 'simulator', '.tokens', 'loadtest.json');
  const t0 = Date.now();
  const seeded = await seed({ url: `http://localhost:${HTTP_PORT}`, count: DEVICES, prefix: 'sim-', type: 'simulator', tenant: 'Load test', adminEmail: 'loadtest-admin@example.com', out: tokensFile, concurrency: 8 }, log);
  result.seedSeconds = +((Date.now() - t0) / 1000).toFixed(1);

  // probe key + latency trigger
  const probeTok = seeded.devices[0].token;
  const r = await fetch(`http://localhost:${HTTP_PORT}/api/v1/${probeTok}/telemetry`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{"probe":0}' });
  if (r.status !== 200) throw new Error('probe upload failed: ' + r.status);
  let probeKey = '';
  for (let i = 0; i < 30 && !probeKey; i++) { probeKey = psql("SELECT key_id FROM key_dictionary WHERE key = 'probe';"); if (!probeKey) await sleep(1000); }
  psql(`DROP TABLE IF EXISTS tvt_lat;
CREATE UNLOGGED TABLE tvt_lat (ts bigint NOT NULL, at timestamptz NOT NULL);
CREATE OR REPLACE FUNCTION tvt_lat_fn() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN INSERT INTO tvt_lat VALUES (NEW.ts, clock_timestamp()); RETURN NULL; END $$;
DROP TRIGGER IF EXISTS tvt_lat ON ts_kv;
CREATE TRIGGER tvt_lat AFTER INSERT ON ts_kv FOR EACH ROW WHEN (NEW.key = ${Number(probeKey)}) EXECUTE FUNCTION tvt_lat_fn();`);
  log('latency trigger on key id', probeKey);

  const stats = startStats(path.join(out, 'docker-stats.csv'));
  const wal = [walState()];
  const phases = [];
  const sim = spawn('docker', ['run', '--rm', '--name', 'tvt-sim', '--network', `${PROJECT}_default`, '--memory', '256m',
    '-v', `${path.join(repo, 'simulator')}:/sim:ro`, '-v', `${out}:/out`, SIM_IMAGE,
    'node', '/sim/bin/tvt-sim.mjs', 'run', '--tokens', '/sim/.tokens/loadtest.json', '--protocol', HTTP_SHARE > 0 ? 'mixed' : 'mqtt',
    '--http-share', String(HTTP_SHARE), '--mqtt', 'tvt-server:1883', '--http', 'http://nginx:80', '--profile', PROFILE,
    '--keys', String(KEYS), '--probe-share', String(PROBE_SHARE), '--report', '/out/sim-report.json'], { stdio: ['ignore', 'pipe', 'inherit'] });
  let buf = '';
  sim.stdout.on('data', (c) => {
    buf += c;
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i).trim();
      buf = buf.slice(i + 1);
      log('sim', line);
      const m = line.match(/^phase (\d+)\/\d+: (\d+(?:\.\d+)?) msg\/s for \d+ s \(start \d+\)/);
      if (m) {
        if (phases.length) { phases[phases.length - 1].end = Date.now(); wal.push(walState()); }
        phases.push({ phase: Number(m[1]), rate: Number(m[2]), start: Date.now() });
      }
      if (/^phase done /.test(line) && phases.length === PROFILE.split(',').length) phases[phases.length - 1].end = Date.now();
    }
  });
  const code = await new Promise((res) => sim.on('exit', res));
  if (code !== 0) throw new Error('simulator exited with ' + code);
  await sleep(10000);
  wal.push(walState());
  stats.stop();
  const simReport = JSON.parse(fs.readFileSync(path.join(out, 'sim-report.json'), 'utf8'));
  return { stats, wal, phases, simReport };
}

async function analyse(result, stats, wal, phases, simReport) {
  const latSql = (where) => `SELECT count(*), round(percentile_cont(0.5) WITHIN GROUP (ORDER BY d)::numeric, 1), round(percentile_cont(0.95) WITHIN GROUP (ORDER BY d)::numeric, 1), round(percentile_cont(0.99) WITHIN GROUP (ORDER BY d)::numeric, 1), round(max(d)::numeric, 1) FROM (SELECT extract(epoch FROM at) * 1000 - ts AS d FROM tvt_lat WHERE ${where}) x;`;
  const range = (ws) => '(' + ws.map(([a, b]) => `(ts >= ${a} AND ts < ${b})`).join(' OR ') + ')';
  // per phase: stored rows, latency, resources, WAL
  result.phases = phases.map((hostPhase, i) => {
    const sp = simReport.phases[i];
    // SQL windows use the simulator's clock (the Docker VM clock, same as PostgreSQL's), not the host's
    const p = { ...hostPhase, start: sp.startMs, end: sp.endMs };
    const secs = (p.end - p.start) / 1000;
    const all = range([[p.start, p.end]]);
    const stored = Number(psql(`SELECT count(*) FROM ts_kv WHERE ${all};`));
    const lat = psql(latSql(all)).split('|').map(Number);
    const v = validWindows(p.start, p.end);
    const vsecs = v.windows.reduce((a, [x, y]) => a + (y - x), 0) / 1000;
    const vStored = v.windows.length ? Number(psql(`SELECT count(*) FROM ts_kv WHERE ${range(v.windows)};`)) : 0;
    const vLat = v.windows.length ? psql(latSql(range(v.windows))).split('|').map(Number) : [0];
    const res = {};
    for (const [a, b] of v.windows) for (const [n, s] of Object.entries(statsFor(stats.rows, a, b))) (res[n] ||= []).push(s);
    const w = wal ? (() => {
      const w0 = wal[i], w1 = wal[i + 1];
      return { bytes: w1.lsnBytes - w0.lsnBytes, archivedGzBytes: w1.archiveBytes - w0.archiveBytes, segments: w1.archiveFiles - w0.archiveFiles, bytesPerSec: Math.round((w1.lsnBytes - w0.lsnBytes) / secs), archivedGzBytesPerSec: Math.round((w1.archiveBytes - w0.archiveBytes) / secs) };
    })() : walFromArchive(p.start, p.end);
    return {
      phase: p.phase, targetRate: p.rate, seconds: +secs.toFixed(0),
      sim: sp,
      rowsStored: stored, rowsPerSec: +(stored / secs).toFixed(1),
      msgsStoredPerSec: +(stored / secs / (KEYS + PROBE_SHARE)).toFixed(1),
      ingestToStorageMs: { samples: lat[0], p50: lat[1], p95: lat[2], p99: lat[3], max: lat[4] },
      stalls: v.stalls,
      valid: {
        seconds: Math.round(vsecs), windows: v.windows.map(([a, b]) => [new Date(a).toISOString(), new Date(b).toISOString()]),
        rowsStored: vStored, msgsStoredPerSec: vsecs ? +(vStored / vsecs / (KEYS + PROBE_SHARE)).toFixed(1) : 0,
        ingestToStorageMs: { samples: vLat[0], p50: vLat[1], p95: vLat[2], p99: vLat[3], max: vLat[4] },
      },
      resources: statsFor(stats.rows, p.start, p.end),
      resourcesValidWindows: res,
      wal: w,
    };
  });
  for (const p of result.phases) log('phase result', JSON.stringify(p));
  result.walArchiveFailures = wal ? wal[wal.length - 1].archiveFailures : Number(psql('SELECT failed_count FROM pg_stat_archiver;'));

  psql('DROP TRIGGER IF EXISTS tvt_lat ON ts_kv;');
  result.liveRows = Number(psql('SELECT count(*) FROM ts_kv;'));
  result.dumpBeforeCompression = dumpSize('live data, uncompressed chunks');
  result.liveCompression = compressAndMeasure('ts_kv');
  result.dumpAfterCompression = dumpSize('live data, compressed chunks');

  const walBeforeDensity = walState();
  for (const mode of ['walk', 'random']) {
    const table = `tvt_density_${mode}`;
    const rows = await loadDensitySample(table, mode);
    log(`density sample ${mode}: ${rows} rows`);
    result[`density_${mode}`] = compressAndMeasure(table);
  }
  const walAfterDensity = walState();
  result.densityWal = { bytes: walAfterDensity.lsnBytes - walBeforeDensity.lsnBytes, archivedGzBytes: walAfterDensity.archiveBytes - walBeforeDensity.archiveBytes };
  result.dumpWithDensity = dumpSize('live + density samples, all compressed');
  result.tableSizes = psql(`SELECT hypertable_name, hypertable_size(format('%I', hypertable_name)::regclass) FROM timescaledb_information.hypertables ORDER BY 1;`);
  result.databaseBytes = Number(psql('SELECT pg_database_size(current_database());'));
  result.finishedAt = new Date().toISOString();
  fs.writeFileSync(path.join(out, 'result.json'), JSON.stringify(result, null, 1));
  log('result written to', path.join(out, 'result.json'));

  if (args.keep !== 'true') {
    log('removing compose project', PROJECT);
    docker([...compose, 'down', '-v'], { stdio: 'inherit' });
  }
}

main().catch((e) => { log('FAILED', e.stack || e.message); process.exit(1); });
