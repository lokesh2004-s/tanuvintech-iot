#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// tvt-sim: virtual devices for the Tanuvintech Device API. See simulator/README.md.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { seed } from '../lib/seed.mjs';
import { run } from '../lib/run.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_TOKENS = path.join(here, '..', '.tokens', 'devices.json');

const HELP = `tvt-sim <command> [options]

Commands
  seed   Create a tenant, its administrator and N devices; write their tokens to a local file.
         Credentials come from the environment only:
           TVT_SIM_SYSADMIN_EMAIL / TVT_SIM_SYSADMIN_PASSWORD   (creates the tenant and its administrator), or
           TVT_SIM_TENANT_EMAIL / TVT_SIM_TENANT_PASSWORD       (an existing tenant administrator)
    --url <http://host:port>     REST API base (default http://localhost:8080)
    --count <n>                  devices (default 1000)
    --prefix <s>                 device name prefix (default sim-)
    --tenant <title>             tenant title (default "Simulator")
    --admin-email <email>        tenant administrator (default sim-admin@example.com)
    --out <file>                 tokens file (default simulator/.tokens/devices.json, gitignored)
    --concurrency <n>            parallel REST calls (default 8)

  run    Send telemetry from the seeded devices.
    --tokens <file>              tokens file from "seed"
    --protocol mqtt|http|mixed   (default mqtt)
    --http-share <0..1>          share of devices on HTTP with --protocol mixed (default 0.2)
    --mqtt <host:port>           MQTT endpoint (default localhost:1883)
    --http <http://host:port>    HTTP endpoint for /api/v1 (default http://localhost:8080)
    --count <n>                  use the first n devices (default all)
    --profile <r@s,...>          total msg/s and seconds per phase (default 100@60)
    --rate <r> --duration <s>    shorthand for --profile r@s
    --keys <n>                   keys per message (default 4)
    --values walk|random         sensor-like random walk (default) or uniform noise
    --qos 0|1                    MQTT QoS (default 1)
    --max-inflight <n>           unacknowledged messages per device (default 5)
    --connect-rate <n>           MQTT connections opened per second (default 100)
    --probe-share <0..1>         share of messages with an extra "probe" key for latency sampling (default 0)
    --report <file>              write the JSON report here
    --interval <s>               progress line every s seconds (default 10)
`;

function parseArgs(argv) {
  const [cmd, ...rest] = argv;
  const o = {};
  for (let i = 0; i < rest.length; i++) {
    const a = rest[i];
    if (!a.startsWith('--')) throw new Error(`unexpected argument "${a}"`);
    const key = a.slice(2).replace(/-([a-z])/g, (_, c) => c.toUpperCase());
    const val = rest[i + 1] && !rest[i + 1].startsWith('--') ? rest[++i] : 'true';
    o[key] = val;
  }
  return { cmd, o };
}

const num = (v, d) => (v == null ? d : Number(v));

async function main() {
  const { cmd, o } = parseArgs(process.argv.slice(2));
  if (!cmd || cmd === 'help' || o.help) { console.log(HELP); return; }
  if (cmd === 'seed') {
    await seed({
      url: o.url || 'http://localhost:8080', count: num(o.count, 1000), prefix: o.prefix || 'sim-', type: 'simulator',
      tenant: o.tenant || 'Simulator', adminEmail: o.adminEmail || 'sim-admin@example.com',
      out: o.out || DEFAULT_TOKENS, concurrency: num(o.concurrency, 8),
    });
    return;
  }
  if (cmd === 'run') {
    const file = JSON.parse(fs.readFileSync(o.tokens || DEFAULT_TOKENS, 'utf8'));
    const [mqttHost, mqttPort] = (o.mqtt || 'localhost:1883').split(':');
    const profile = o.profile || (o.rate ? `${o.rate}@${o.duration || 60}` : '100@60');
    const protocol = o.protocol || 'mqtt';
    if (!['mqtt', 'http', 'mixed'].includes(protocol)) throw new Error('--protocol must be mqtt, http or mixed');
    const report = await run({
      devices: file.devices, count: num(o.count, file.devices.length), protocol, httpShare: num(o.httpShare, 0.2),
      mqttHost, mqttPort: Number(mqttPort || 1883), http: o.http || 'http://localhost:8080', profile,
      keys: num(o.keys, 4), values: o.values || 'walk', qos: num(o.qos, 1), maxInflight: num(o.maxInflight, 5),
      connectRate: num(o.connectRate, 100), probeShare: num(o.probeShare, 0), intervalSec: num(o.interval, 10),
      tickMs: 10, httpSockets: num(o.httpSockets, 64),
    });
    const text = JSON.stringify(report, null, 1);
    if (o.report) {
      fs.mkdirSync(path.dirname(o.report), { recursive: true });
      fs.writeFileSync(o.report, text);
      console.log(`report written to ${o.report}`);
    } else console.log(text);
    return;
  }
  throw new Error(`unknown command "${cmd}"\n\n${HELP}`);
}

main().catch((e) => { console.error(e.message || e); process.exit(1); });
