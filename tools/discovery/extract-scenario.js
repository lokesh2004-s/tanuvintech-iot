// Extracts REA capture_browser_scenario Evidence from exported bundles.
//
// Writes (all under docs/discovery/):
//   local/screenshots/<viewport>/<slug>.png  - raw screenshots (gitignored: contain tenant data)
//   local/a11y/<slug>.txt                    - accessibility snapshots (gitignored)
//   api-observed.json                        - value-free API inventory (committed)
//   ws-observed.json                         - value-free WebSocket command inventory (committed)
//
// Value-free means: JSON bodies are reduced to type shapes (keys + types); no values,
// emails, tokens or IDs are written to committed files.
//
// Usage: node extract-scenario.js <bundle.json> [<bundle.json> ...]
const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '../../docs/discovery');
const LOCAL = path.join(ROOT, 'local');
const API_OUT = path.join(ROOT, 'api-observed.json');
const WS_OUT = path.join(ROOT, 'ws-observed.json');

const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi;

function slugOf(url) {
  const u = new URL(url);
  const p = u.pathname.replace(UUID, 'id').replace(/^\/+|\/+$/g, '').replace(/[^a-zA-Z0-9]+/g, '_');
  return p || 'root';
}

function normalizePath(pathname) {
  return pathname
    .replace(UUID, '{id}')
    .replace(/\/(DEVICE|ASSET|CUSTOMER|TENANT|USER|DASHBOARD|ENTITY_VIEW|RULE_CHAIN|EDGE|ALARM|ENTITY_GROUP|CONVERTER|INTEGRATION|ROLE|SCHEDULER_EVENT|BLOB_ENTITY|OTA_PACKAGE|DEVICE_PROFILE|ASSET_PROFILE|API_USAGE_STATE|WIDGETS_BUNDLE|WIDGET_TYPE|TB_RESOURCE|NOTIFICATION_TARGET|NOTIFICATION_TEMPLATE|NOTIFICATION_RULE|QUEUE|CALCULATED_FIELD)\//g, '/{entityType}/')
    .replace(/\/\d{10,}(?=\/|$)/g, '/{ts}');
}

function shapeOf(v, depth = 0) {
  if (depth > 8) return '…';
  if (v === null) return 'null';
  if (Array.isArray(v)) {
    if (!v.length) return [];
    // merge shapes of up to 5 elements
    const shapes = v.slice(0, 5).map((x) => shapeOf(x, depth + 1));
    return [mergeShapes(shapes)];
  }
  if (typeof v === 'object') {
    const o = {};
    for (const k of Object.keys(v).sort()) {
      // map-like objects keyed by ids/keys: collapse
      o[k] = shapeOf(v[k], depth + 1);
    }
    return o;
  }
  return typeof v;
}

function mergeShapes(shapes) {
  if (shapes.every((s) => s && typeof s === 'object' && !Array.isArray(s))) {
    const out = {};
    for (const s of shapes) for (const [k, val] of Object.entries(s)) {
      if (!(k in out)) out[k] = val;
      else if (JSON.stringify(out[k]) !== JSON.stringify(val)) {
        out[k] = out[k] === 'null' ? val : val === 'null' ? out[k] : out[k];
      }
    }
    return out;
  }
  return shapes[0];
}

function decodeBody(content) {
  if (!content || content.state !== undefined && !content.content) return null;
  try {
    const txt = Buffer.from(content.content, 'base64').toString('utf8');
    return JSON.parse(txt);
  } catch { return undefined; }
}

function load(file) { return JSON.parse(fs.readFileSync(file, 'utf8')); }

const api = fs.existsSync(API_OUT) ? load(API_OUT) : { endpoints: {} };
const ws = fs.existsSync(WS_OUT) ? load(WS_OUT) : { endpoints: {}, commands: {}, updates: {} };

for (const bundlePath of process.argv.slice(2)) {
  const bundle = load(bundlePath);
  const records = bundle.records.filter((r) => r.operation === 'capture_browser_scenario');
  for (const rec of records) {
    const n = rec.normalized_result;
    const vp = `${rec.parameters?.environment?.viewport?.width ?? 'na'}x${rec.parameters?.environment?.viewport?.height ?? 'na'}`;
    // steps
    n.steps.forEach((st, i) => {
      const url = st.after_url?.url;
      if (!url || !st.artifacts) return;
      const nextIsWait = st.action === 'wait_for_timeout';
      if (!nextIsWait) return; // keep the settled capture only
      const slug = (st.step_id && st.step_id.startsWith('w_') ? st.step_id.slice(2) + '__' : '') + slugOf(url);
      const shot = st.artifacts.screenshot;
      if (shot?.state === 'captured' && shot.value?.data_base64) {
        const dir = path.join(LOCAL, 'screenshots', vp);
        fs.mkdirSync(dir, { recursive: true });
        fs.writeFileSync(path.join(dir, slug + '.png'), Buffer.from(shot.value.data_base64, 'base64'));
      }
      const a11y = st.artifacts.accessibility;
      if (a11y?.state === 'captured' && a11y.value?.text) {
        const dir = path.join(LOCAL, 'a11y');
        fs.mkdirSync(dir, { recursive: true });
        // drop the sidebar to keep page-specific content
        const txt = a11y.value.text;
        const mainIdx = txt.indexOf('\n  - main:');
        fs.writeFileSync(path.join(dir, slug + '.txt'), `# ${url}\n# evidence ${rec.evidence_id}\n` + (mainIdx >= 0 ? txt.slice(mainIdx + 1) : txt));
      }
    });
    // network
    const ev = n.events.items;
    const byTx = new Map();
    for (const e of ev) {
      if (!e.transaction_id) continue;
      if (!byTx.has(e.transaction_id)) byTx.set(e.transaction_id, {});
      const t = byTx.get(e.transaction_id);
      if (e.kind === 'request' || e.kind === 'response') { t[e.kind] = e; }
      if (e.kind === 'network-content') t[e.phase + 'Content'] = e;
    }
    for (const t of byTx.values()) {
      const r = t.response || t.request;
      if (!r || !r.url?.url) continue;
      const u = new URL(r.url.url);
      if (!u.pathname.startsWith('/api/')) continue;
      const key = `${r.method} ${normalizePath(u.pathname)}`;
      const ent = api.endpoints[key] || (api.endpoints[key] = { method: r.method, path: normalizePath(u.pathname), query_params: [], statuses: [], seen_on: [], evidence: [], request_shape: null, response_shape: null });
      for (const q of r.url.query_parameter_names || []) if (!ent.query_params.includes(q)) ent.query_params.push(q);
      if (t.response?.status && !ent.statuses.includes(t.response.status)) ent.statuses.push(t.response.status);
      const step = n.steps[r.step_index];
      const page = step?.after_url?.url ? new URL(step.after_url.url).pathname.replace(UUID, '{id}') : null;
      if (page && !ent.seen_on.includes(page)) ent.seen_on.push(page);
      if (!ent.evidence.includes(rec.evidence_id)) ent.evidence.push(rec.evidence_id);
      const reqBody = t.requestContent?.body?.content ? decodeBody(t.requestContent.body) : null;
      if (reqBody && !ent.request_shape) ent.request_shape = shapeOf(reqBody);
      const resBody = t.responseContent?.body?.content ? decodeBody(t.responseContent.body) : null;
      if (resBody !== null && resBody !== undefined && !ent.response_shape) ent.response_shape = shapeOf(resBody);
    }
    // websockets
    for (const e of ev) {
      if (e.kind === 'websocket-opened') {
        const p = new URL(e.url.url).pathname;
        ws.endpoints[p] = (ws.endpoints[p] || 0) + 1;
      }
      if ((e.kind === 'websocket-frame-sent' || e.kind === 'websocket-frame-received') && e.payload_text) {
        let msg; try { msg = JSON.parse(e.payload_text); } catch { continue; }
        if (e.kind === 'websocket-frame-sent') {
          for (const c of msg.cmds || (msg.authCmd ? [{ type: 'AUTH', ...msg.authCmd }] : [])) {
            const t = c.type || 'UNKNOWN';
            if (!ws.commands[t]) ws.commands[t] = { shape: shapeOf(c), evidence: rec.evidence_id };
          }
          if (msg.authCmd && !ws.commands.__authCmd) ws.commands.__authCmd = { shape: shapeOf(msg.authCmd), evidence: rec.evidence_id };
        } else {
          const t = msg.cmdUpdateType || msg.type || 'UNKNOWN';
          if (!ws.updates[t]) ws.updates[t] = { shape: shapeOf(msg), evidence: rec.evidence_id };
        }
      }
    }
  }
}

const sorted = Object.fromEntries(Object.entries(api.endpoints).sort(([a], [b]) => a.split(' ')[1].localeCompare(b.split(' ')[1]) || a.localeCompare(b)));
fs.writeFileSync(API_OUT, JSON.stringify({ note: 'Value-free inventory of /api calls observed in REA browser scenarios. Shapes list keys and JSON types only.', endpoints: sorted }, null, 2));
fs.writeFileSync(WS_OUT, JSON.stringify(ws, null, 2));
console.log('endpoints:', Object.keys(sorted).length, '| ws commands:', Object.keys(ws.commands).length, '| ws updates:', Object.keys(ws.updates).length);
