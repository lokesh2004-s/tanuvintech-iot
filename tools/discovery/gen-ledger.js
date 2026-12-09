// Generates docs/LEDGER.md: numbered reconstruction obligations with provenance and evidence links.
// Sources: docs/discovery/{NAVIGATION.md, api-observed.json, ws-observed.json, api-static-vs-observed.json}
// plus the hand-maintained lists below (entities, widget bundles, flows, unknowns).
// Usage: node tools/discovery/gen-ledger.js
const fs = require('fs');
const path = require('path');
const root = path.resolve(__dirname, '..', '..');
const rd = p => fs.readFileSync(path.join(root, p), 'utf8');

// Proposed Phase-2 scope. IN = build, OUT = not built, DECIDE = needs owner decision.
const OUT_PREFIX = [/^\/api\/(billing|analytics|ai|iot-hub|trendz|cloud|agent|edge)/, /^\/api\/tenant\/subscription/, /^\/api\/mobile\//, /^\/api\/(role|groupPermission|entityGroup|integration|converter|schedulerEvent|reportTemplate|v2\/report|entities\/vc|versions)/, /^\/api\/reportTemplateInfos/, /^\/api\/customMenu/];
// M2 applied D5 (2FA IN, TOTP only), D6 (self registration / sign-up OUT) and D7 (secrets storage OUT).
OUT_PREFIX.push(/^\/api\/(secret|noauth\/signup|signup|selfRegistration|noauth\/selfRegistration)/);
const DECIDE_PREFIX = [/^\/api\/(oauth2|otaPackage)/, /^\/api\/ownerInfo/, /^\/api\/whiteLabel/];
const scopeOf = p => OUT_PREFIX.some(r => r.test(p)) ? 'OUT' : DECIDE_PREFIX.some(r => r.test(p)) ? 'DECIDE' : 'IN';

const NAV_SCOPE = {
  N2: 'OUT', N3: 'OUT', N7: 'OUT', N9: 'DECIDE', N14: 'DECIDE', N15: 'OUT', N18: 'OUT', N19: 'OUT', N20: 'OUT', N23: 'OUT',
  N26: 'DECIDE', N29: 'IN', N30: 'OUT', N31: 'OUT', N32: 'OUT', N34: 'OUT', N35: 'OUT', N36: 'OUT', N38: 'IN',
  N39: 'OUT', N40: 'OUT', N41: 'OUT', N42: 'OUT', N43: 'OUT', N44: 'OUT'
};

const rows = [];
let n = 0;
const add = (cat, item, prov, evidence, scope, note = '') => rows.push({ id: 'L' + String(++n).padStart(3, '0'), cat, item, prov, evidence, scope, note });

// 1. Screens
for (const line of rd('docs/discovery/NAVIGATION.md').split('\n')) {
  const m = line.match(/^\| (N\d+) \| ([^|]*)\| ([^|]*)\| ([^|]*)\|/);
  if (!m) continue;
  const route = m[4].trim().replace(/`/g, '');
  add('Screen', `${m[1]} ${m[3].trim()} ${route !== '—' ? '(' + route + ')' : ''}`.trim(), 'O',
    'bundle-10-recapture (1920+1366)', NAV_SCOPE[m[1]] || 'IN', m[2].trim() === '—' ? '' : m[2].trim());
}
// 2. Detail panels / editors (from NAVIGATION.md sections)
for (const [item, ev] of [
  ['Device details drawer (10 tabs)', 'bundle-11-details'], ['Asset details drawer (9 tabs)', 'bundle-12-details'],
  ['Customer details drawer (9 tabs, Hierarchy)', 'bundle-12-details'], ['User details drawer (7 tabs)', 'bundle-12-details'],
  ['Device profile details (7 tabs) + 3-step create wizard', 'bundle-03/12'], ['Settings tabs (Home, Mail server, Notifications, Repository, Auto-commit, AI models)', 'bundle-12-details'],
  ['Dashboard editor (edit mode, widget bundle picker)', 'bundle-13-editors'], ['Rule chain editor (node palette, canvas)', 'bundle-13-editors'],
  ['Calculated field dialog + argument popover', 'bundle-07-create'], ['Alarm rule dialog + condition + argument filter editors', 'bundle-08-create'],
]) add('Detail/editor', item, 'O', ev, /AI models|Repository|Auto-commit/.test(item) ? 'DECIDE' : 'IN');

// 3. REST endpoints (observed)
const api = JSON.parse(rd('docs/discovery/api-observed.json'));
const eps = (Array.isArray(api.endpoints) ? api.endpoints : Object.values(api.endpoints)).sort((a, b) => a.path.localeCompare(b.path));
for (const e of eps) add('REST', `${e.method} ${e.path}`, 'O', (e.evidence || []).map(x => x.slice(0, 15)).join(', '), scopeOf(e.path));
// 4. REST static-only (in/decide scope only; OUT ones are summarised)
const sv = JSON.parse(rd('docs/discovery/api-static-vs-observed.json'));
let outStatic = 0;
for (const p of sv.static_not_observed) {
  const s = scopeOf(p);
  if (s === 'OUT') { outStatic++; continue; }
  add('REST (static)', p, 'S', 'bundle-14-static ev_85bb5dcdf681', s, 'method/shape unknown; design from CE reference (R)');
}
// 5. WebSocket
const ws = JSON.parse(rd('docs/discovery/ws-observed.json'));
for (const c of Object.keys(ws.commands).filter(c => !c.startsWith('__'))) add('WebSocket', `cmd ${c}`, 'O', ws.commands[c].evidence.slice(0, 15), 'IN');
add('WebSocket', 'authCmd first-frame authentication', 'O', ws.commands.__authCmd.evidence.slice(0, 15), 'IN');
for (const c of ['tsCmd time series', 'historyCmd', 'UNSUBSCRIBE', 'MARK_NOTIFICATIONS_AS_READ', 'error codes / limits / heartbeat / reconnect'])
  add('WebSocket', c, 'D', 'WEBSOCKET.md', 'IN', 'designed, not observed');
// 6. Entities
for (const [e, prov] of [['Tenant', 'D'], ['Customer', 'O'], ['User (TENANT_ADMIN, CUSTOMER_USER)', 'O'], ['Device', 'O'], ['Device credentials (access token)', 'O'],
  ['Device profile', 'O'], ['Asset', 'O'], ['Asset profile', 'O'], ['Entity view', 'O'], ['Dashboard', 'O'], ['Rule chain + metadata', 'O'], ['Calculated field', 'O'],
  ['Alarm rule', 'O'], ['Alarm', 'O'], ['Relation', 'O'], ['Attribute (client/shared/server scopes)', 'O'], ['Time series', 'D'], ['Notification', 'O'],
  ['Audit log entry', 'O'], ['Event (error/lifecycle/debug)', 'O'], ['Widget type / bundle', 'O'], ['Image / resource', 'O'], ['User settings', 'O']])
  add('Entity', e, prov, prov === 'O' ? 'api-observed.json / detail panels' : 'design', 'IN');
// 7. Widget bundles
for (const w of ['Charts', 'Cards', 'Alarm widgets', 'Tables', 'Count widgets', 'Maps', 'Analogue gauges', 'Buttons', 'Control widgets', 'Status indicators',
  'Liquid level', 'Digital gauges', 'Entity admin widgets', 'Input widgets', 'Entity widgets', 'Home page widgets', 'Navigation widgets', 'Date', 'HTML widgets'])
  add('Widget bundle', w, 'O', 'bundle-13-editors (picker)', 'IN', 'implementation from CE ui-ngx where available');
for (const w of ['SCADA symbols (+5 packs)', 'Gateway widgets', 'Edge widgets', 'GPIO widgets', 'Advanced analytics bundle', 'Device Emulator', 'Files'])
  add('Widget bundle', w, 'O', 'bundle-13-editors (picker)', /Edge|Device Emulator|Advanced/.test(w) ? 'OUT' : 'DECIDE');
// 8. Flows
for (const [f, prov] of [['F1 Device provisioning + credentials', 'O'], ['F2 MQTT/HTTP telemetry → charts', 'D'], ['F3 Rule chain → alarm → notification', 'O+D'],
  ['F4 Calculated field', 'O'], ['F5 Dashboard build (O) + public share (D)', 'O+D'], ['F6 Customer + user with roles', 'O'],
  ['F7 Integration + converter', 'S'], ['F8 White-label login page', 'S']])
  add('Flow', f, prov, 'discovery/FLOWS.md', /F7/.test(f) ? 'OUT' : /F8/.test(f) ? 'DECIDE' : 'IN');
// 9. Device API (designed)
for (const d of ['MQTT CONNECT with access token (username)', 'MQTT v1/devices/me/telemetry', 'MQTT v1/devices/me/attributes (+request/response)', 'MQTT RPC topics',
  'HTTP POST /api/v1/{token}/telemetry', 'HTTP POST /api/v1/{token}/attributes', 'Device provisioning by profile key/secret'])
  add('Device API', d, 'R/D', 'DEVICE_API.md (Phase 2)', /provisioning/.test(d) ? 'DECIDE' : 'IN', 'not observed: no telemetry sent');

// Closures: an obligation is closed by a test. Key = exact item text; value = [status, test link].
const AUTH_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtAuthHardeningIT.java';
const ISO_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtCrossTenantIsolationIT.java';
const CLOSED = {
  '/api/auth/login': ['closed (M2)', AUTH_IT + ' (lockout, rate limits, BCrypt, expiry, rotation)'],
  '/api/auth/2fa/providers': ['closed (M2)', AUTH_IT + '#totpIsTheOnlyTwoFactorProvider'],
  '/api/2fa/account/config/submit': ['closed (M2)', AUTH_IT + '#totpIsTheOnlyTwoFactorProvider'],
  '/api/2fa/account/settings': ['closed (M2)', AUTH_IT + '#totpIsTheOnlyTwoFactorProvider'],
  '/api/2fa/providers': ['closed (M2)', AUTH_IT + '#totpIsTheOnlyTwoFactorProvider'],
  '/api/2fa/settings': ['closed (M2)', AUTH_IT + '#totpIsTheOnlyTwoFactorProvider'],
  '/api/noauth/resetPasswordByEmail': ['closed (M2)', AUTH_IT + '#activationAndResetLinksAreHashedSingleUseAndExpire'],
  '/api/noauth/userPasswordPolicy': ['closed (M2)', AUTH_IT + '#passwordPolicyIsEnforced'],
};
// Backend parts done in M2; the screen or the rest of the obligation stays open.
const NOTES = {
  'N29 Two-factor authentication (/security-settings/2fa)': 'backend TOTP-only tested in TvtAuthHardeningIT (M2); screen open',
  'N33 Audit logs (/security-settings/auditLogs)': 'login, lockout and refresh-reuse audit entries tested in TvtAuthHardeningIT (M2)',
  'Device credentials (access token)': 'hashing deferred: see tvt_m2_device_token_hashing',
  'Audit log entry': 'LOCKOUT / LOGIN failure entries tested in TvtAuthHardeningIT (M2)',
};
for (const r of rows) {
  if (CLOSED[r.item]) { r.status = CLOSED[r.item][0]; r.evidence += '; test: ' + CLOSED[r.item][1]; }
  if (NOTES[r.item]) r.note = (r.note ? r.note + '; ' : '') + NOTES[r.item];
  if (r.cat === 'REST' && r.scope === 'IN') r.note = (r.note ? r.note + '; ' : '') + 'cross-tenant isolation tested (M2, TvtCrossTenantIsolationIT)';
}

// Unknowns (record_unknown registry, status open unless stated)
const unknowns = [
  ['unk_79e942f7e90d', 'high', 'Login / token refresh / logout requests and token lifetimes. RESOLVED BY DESIGN in M2 (designed, not observed on the reference): POST /api/auth/login → 15-min JWT access + 7-day refresh; POST /api/auth/token rotates the pair on every use (reuse of a used refresh token revokes the whole session); POST /api/auth/logout and any password change/reset revoke refresh tokens, which are stored as SHA-256 hashes. Lockout 5 failures/15 min; per-IP and per-user rate limits (429). See docs/SECURITY.md.', 'SECURITY.md; ' + AUTH_IT],
  ['unk_f1ac963e607b', 'high', 'Telemetry ingest → storage → live chart path', 'FLOWS.md F2'],
  ['unk_e36394a40873', 'medium', 'Alarm rule save request and body', 'FLOWS.md F3'],
  ['unk_9f008e6a0d14', 'medium', 'Rule chain → alarm → notification at runtime', 'FLOWS.md F3'],
  ['unk_edb4f1cefc9f', 'medium', 'Dashboard public share mechanism and URL', 'FLOWS.md F5'],
  // Found in M0 (not REA registry entries): flagged so they are never treated as observed.
  ['tvt_m0_fork_base', 'high', 'The fork base is CE v4.3.1.9, but the reference tenant runs 4.4.2 PAAS. Do the endpoints, payloads and screens observed on 4.4.2 match the 4.3.1.9 base?', 'PROVENANCE.md; verify per obligation in M3–M7'],
  ['tvt_m0_upstream_license', 'medium', 'ThingsBoard 4.4.0 and later is BUSL-1.1, so no upstream change after the 4.3.x Apache-2.0 line can be merged. How will security fixes be handled?', 'PROVENANCE.md; owner decision on update policy'],
  // Found in M1 (assumptions in the production deploy, not observed).
  ['tvt_m1_backup_disk', 'high', 'Backups default to the same 200 GB disk as the database. A year of telemetry (85–135 GB, §5) plus dumps, a base backup and up to a week of WAL may not fit, and a same-disk backup does not survive a disk loss. Size of nightly dumps and daily WAL at the real load is unmeasured.', 'OPERATIONS.md "Backups"; measure in M4; owner decision on a second volume / off-site target'],
  ['tvt_m1_mqtts_cert_reload', 'medium', 'The CE 4.3 MQTTS listener reads its certificate only at start (assumption from code reading; no hot reload found). Renewal therefore needs a tvt-server restart, which drops MQTT connections for about a minute every ~60 days.', 'deploy/scripts/mqtts-cert-reload.sh (smoke-tested); revisit if hot reload is added'],
  ['tvt_m1_csp_unsafe_eval', 'medium', "The CSP allows 'unsafe-eval' and 'unsafe-inline' scripts because the forked widget engine compiles widget code at runtime (new Function in the UI bundle). The CSP was checked by headers and a bundle scan only, not yet in a browser session with dashboards.", 'deploy/nginx/snippets/tvt-security-headers.conf; browser check in M5 E2E; tightening in M9'],
  // Found in M2 (designed, not observed).
  ['tvt_m2_device_token_hashing', 'medium', 'Device access tokens are still stored in plain text. Hashing them was not feasible in M2 without breaking ui-ngx: the "Manage credentials" dialog reads the token back and edits it, and /api/device-connectivity/{id} embeds the token in the ready-to-copy MQTT/HTTP/CoAP commands. Show-once hashing needs those screens changed first.', 'SECURITY.md "Out of scope"; design with the UI in M3'],
  ['tvt_m2_login_state_in_memory', 'medium', 'Login lockout counters and rate-limit buckets are in memory per server process. With one tvt-server (§3) that is exact; a restart clears them, and a second server would need shared state (Postgres or Valkey).', 'LoginGuard.java; revisit if the server is scaled out'],
  ['tvt_m2_refresh_reuse_grace', 'low', 'A used refresh token presented again within 10 s (tvt.security.refresh.reuse-grace-seconds) is refused but does not revoke the session, so two browser tabs refreshing at once do not log each other out. A thief who replays within those 10 s is refused but not detected.', 'RefreshTokenService.java; TvtAuthHardeningIT runs with grace 0'],
  ['tvt_m2_cross_tenant_403_vs_404', 'low', 'CE answers cross-tenant reads by id with 403 (permission denied) rather than 404, which confirms that the id exists. Ids are random UUIDs, so this leaks no data; changing it would touch every CE controller.', 'TvtCrossTenantIsolationIT report; SECURITY.md'],
  ['tvt_m2_upgrade_invalidates_tokens', 'low', 'Activation/reset tokens are now stored hashed and refresh tokens must be registered, so links and sessions issued before M2 stop working on upgrade (users log in again; pending links must be re-sent). No production data exists yet.', 'CHANGELOG M2'],
  ['tvt_m1_compression_ratio', 'medium', 'The restore test measured 2.9x compression on random synthetic values, far below the 10–20x assumed in §5. Real sensor data compresses better, but the ratio is still unmeasured.', 'tests/deploy/restore-test.sh (info line); M4 load test with the simulator'],
];

const cnt = (k, v) => rows.filter(r => r[k] === v).length;
const L = [];
L.push('# LEDGER: reconstruction obligations');
L.push('');
L.push('<!-- GENERATED by tools/discovery/gen-ledger.js. Edit the generator or its sources, then regenerate. -->');
L.push('');
L.push('Every screen, endpoint, entity, widget bundle and flow found in Phase 1, numbered as an obligation for the build.');
L.push('Read this file at the start of every milestone session.');
L.push('');
L.push('## Provenance');
L.push('');
L.push('- **O**: observed in controlled replays of the owner\'s own tenant (REA, 2026-12-09).');
L.push('- **S**: static string in the UI bundle only.');
L.push('- **R**: Apache-2.0 CE reference.');
L.push('- **D**: designed for Tanuvintech, not observed.');
L.push('');
L.push('**Never present a D or R item as observed.**');
L.push('');
L.push('## Scope');
L.push('');
L.push('Scope is a **proposal** until the owner approves ARCHITECTURE.md:');
L.push('');
L.push('- **IN**: build');
L.push('- **OUT**: not built');
L.push('- **DECIDE**: owner decision needed');
L.push('');
L.push('## Status');
L.push('');
L.push('Every obligation starts as **open**. A milestone closes an obligation by linking a test: **closed (M<N>)** with the test in the Evidence column.');
L.push('');
L.push('## Evidence');
L.push('');
L.push('Evidence bundles are in `docs/discovery/evidence/`, which is gitignored and local only. Ids are REA evidence-id prefixes.');
L.push('');
L.push('## Why REA\'s ledger builder wasn\'t used');
L.push('');
L.push('REA\'s `build_reconstruction_obligation_ledger` takes the evidence bundle inline. The bundles are 40–70 MB each, so this ledger is generated from the extracted, value-free evidence files instead.');
L.push('');
L.push('## Totals');
L.push('');
L.push('| | Count |');
L.push('|---|---|');
L.push(`| Obligations | ${rows.length} |`);
L.push(`| IN | ${cnt('scope', 'IN')} |`);
L.push(`| DECIDE | ${cnt('scope', 'DECIDE')} |`);
L.push(`| OUT | ${cnt('scope', 'OUT')} |`);
L.push(`| Closed | ${rows.filter(r => r.status).length} |`);
L.push(`| Observed (O) | ${cnt('prov', 'O')} |`);
L.push(`| Static only (S) | ${cnt('prov', 'S')} |`);
L.push(`| Designed / reference (D, R/D, O+D) | ${rows.length - cnt('prov', 'O') - cnt('prov', 'S')} |`);
L.push(`| Static-only endpoints left out as OUT, summarised in API-COVERAGE.md | ${outStatic} |`);
L.push('');
L.push('## Open unknowns');
L.push('');
L.push('These come from the REA `record_unknown` registry, plus `tvt_m<N>_*` items found while building each milestone. Each one is designed and flagged, never presented as observed.');
L.push('');
L.push('| Unknown | Severity | Question | Where designed |');
L.push('|---|---|---|---|');
for (const u of unknowns) L.push(`| ${u[0]}… | ${u[1]} | ${u[2]} | ${u[3]} |`);
L.push('');
for (const cat of [...new Set(rows.map(r => r.cat))]) {
  L.push(`## ${cat}`);
  L.push('');
  L.push('| ID | Item | Prov | Scope | Status | Evidence | Note |');
  L.push('|---|---|---|---|---|---|---|');
  for (const r of rows.filter(r => r.cat === cat)) L.push(`| ${r.id} | ${r.item.replace(/\|/g, '\\|')} | ${r.prov} | ${r.scope} | ${r.status || 'open'} | ${r.evidence} | ${r.note} |`);
  L.push('');
}
fs.writeFileSync(path.join(root, 'docs/LEDGER.md'), L.join('\n'));
console.log('obligations', rows.length, 'IN', cnt('scope', 'IN'), 'DECIDE', cnt('scope', 'DECIDE'), 'OUT', cnt('scope', 'OUT'));
