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
// M3 applied D3 (OTA OUT), D10 (white labeling OUT), D11 (Tenant -> Customer only, no owner/groups) and N30 (OAuth 2.0 OUT, SECURITY.md).
OUT_PREFIX.push(/^\/api\/(oauth2|otaPackage)/, /^\/api\/ownerInfo/, /^\/api\/whiteLabel/);

const DECIDE_PREFIX = [];
const scopeOf = p => OUT_PREFIX.some(r => r.test(p)) ? 'OUT' : DECIDE_PREFIX.some(r => r.test(p)) ? 'DECIDE' : 'IN';

const NAV_SCOPE = {
  N2: 'OUT', N3: 'OUT', N7: 'OUT', N9: 'IN', N14: 'OUT', N15: 'OUT', N18: 'OUT', N19: 'OUT', N20: 'OUT', N23: 'OUT',
  N26: 'OUT', N29: 'IN', N30: 'OUT', N31: 'OUT', N32: 'OUT', N34: 'OUT', N35: 'OUT', N36: 'OUT', N38: 'IN',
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
]) add('Detail/editor', item, 'O', ev, 'IN', /AI models/.test(item) ? 'D9: Repository, Auto-commit and AI models tabs OUT (off in tvt/features.ts)' : '');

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
  add('Widget bundle', w, 'O', 'bundle-13-editors (picker)', /Edge|Device Emulator|Advanced|SCADA/.test(w) ? 'OUT' : /Gateway/.test(w) ? 'IN' : 'DECIDE', /SCADA/.test(w) ? 'D4' : /Gateway/.test(w) ? 'D2' : '');
// 8. Flows
for (const [f, prov] of [['F1 Device provisioning + credentials', 'O'], ['F2 MQTT/HTTP telemetry → charts', 'D'], ['F3 Rule chain → alarm → notification', 'O+D'],
  ['F4 Calculated field', 'O'], ['F5 Dashboard build (O) + public share (D)', 'O+D'], ['F6 Customer + user with roles', 'O'],
  ['F7 Integration + converter', 'S'], ['F8 White-label login page', 'S']])
  add('Flow', f, prov, 'discovery/FLOWS.md', /F7|F8/.test(f) ? 'OUT' : 'IN', /F8/.test(f) ? 'D10' : '');
// 9. Device API (designed)
for (const d of ['MQTT CONNECT with access token (username)', 'MQTT v1/devices/me/telemetry', 'MQTT v1/devices/me/attributes (+request/response)', 'MQTT RPC topics',
  'HTTP POST /api/v1/{token}/telemetry', 'HTTP POST /api/v1/{token}/attributes', 'Device provisioning by profile key/secret'])
  add('Device API', d, 'R/D', 'DEVICE_API.md (Phase 2)', 'IN', /provisioning/.test(d) ? 'D8; not observed' : 'not observed: no telemetry sent');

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
const ENT_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtEntitiesParityIT.java';
const F1 = 'tests/e2e/specs/f1-device-provisioning.spec.ts';
const F6 = 'tests/e2e/specs/f6-customer-user.spec.ts';
const m3 = t => ['closed (M3)', ENT_IT + '#' + t];
Object.assign(CLOSED, {
  'POST /api/asset': m3('devicesProfilesAndAssets'), 'GET /api/asset/info/{id}': m3('devicesProfilesAndAssets'),
  'GET /api/assetInfos/all': m3('devicesProfilesAndAssets'), 'GET /api/assetProfileInfo/{id}': m3('devicesProfilesAndAssets'),
  'GET /api/assetProfileInfo/default': m3('devicesProfilesAndAssets'),
  'POST /api/customer': m3('customersAndUsers'), 'GET /api/customer/info/{id}': m3('customersAndUsers'), 'GET /api/customerInfos/all': m3('customersAndUsers'),
  'POST /api/device': m3('generatedTokenIsHashedAtRestAndShownOnlyToItsCreator'),
  'GET /api/device-connectivity/{id}': m3('tokenIsShownOnceUntilAcknowledged'),
  'POST /api/device-with-credentials': m3('deviceWithCredentialsHashesTheChosenToken'),
  'GET /api/device/{id}/credentials': m3('generatedTokenIsHashedAtRestAndShownOnlyToItsCreator'),
  'GET /api/device/info/{id}': m3('devicesProfilesAndAssets'), 'GET /api/deviceInfos/all': m3('devicesProfilesAndAssets'),
  'POST /api/deviceProfile': m3('devicesProfilesAndAssets'), 'GET /api/deviceProfile/{id}': m3('devicesProfilesAndAssets'),
  'GET /api/deviceProfileInfo/{id}': m3('devicesProfilesAndAssets'), 'GET /api/deviceProfileInfo/default': m3('devicesProfilesAndAssets'),
  'GET /api/deviceProfileInfos': m3('devicesProfilesAndAssets'), 'GET /api/deviceProfiles': m3('devicesProfilesAndAssets'),
  'GET /api/relations/info': m3('relationsAndAttributes'), '/api/relation': m3('relationsAndAttributes'),
  'POST /api/user': m3('customersAndUsers'), 'GET /api/user/{id}': m3('customersAndUsers'),
  'GET /api/user/{id}/activationLinkInfo': m3('customersAndUsers'), 'GET /api/user/info/{id}': m3('customersAndUsers'),
  'GET /api/userInfos/all': m3('customersAndUsers'),
  'Customer': m3('customersAndUsers'), 'User (TENANT_ADMIN, CUSTOMER_USER)': m3('customersAndUsers'), 'Device': m3('devicesProfilesAndAssets'),
  'Device credentials (access token)': ['closed (M3)', ENT_IT + ' (hashed at rest, shown once, migration, provisioning)'],
  'Device profile': m3('devicesProfilesAndAssets'), 'Asset': m3('devicesProfilesAndAssets'), 'Asset profile': m3('devicesProfilesAndAssets'),
  'Relation': m3('relationsAndAttributes'), 'Attribute (client/shared/server scopes)': m3('relationsAndAttributes'),
  'F1 Device provisioning + credentials': ['closed (M3)', F1 + '; ' + ENT_IT],
  'F6 Customer + user with roles': ['closed (M3)', F6 + '; ' + ENT_IT + '#customersAndUsers'],
  'N8 Devices (/entities/devices)': ['closed (M3)', F1], 'N11 Device profiles (/profiles/deviceProfiles)': ['closed (M3)', F1],
  'N16 Customers (/customers)': ['closed (M3)', F6],
  'Device profile details (7 tabs) + 3-step create wizard': ['closed (M3)', F1 + ' (wizard)'],
});
const DEV_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtDeviceApiIT.java';
const m4 = t => ['closed (M4)', DEV_IT + '#' + t];
Object.assign(CLOSED, {
  'MQTT CONNECT with access token (username)': m4('mqttAuthenticationGoodBadAndRevokedTokens'),
  'MQTT v1/devices/me/telemetry': m4('mqttTelemetryWithHashedToken'),
  'MQTT v1/devices/me/attributes (+request/response)': m4('mqttAttributesRequestResponseAndSharedUpdates'),
  'MQTT RPC topics': m4('mqttServerSideRpc'),
  'HTTP POST /api/v1/{token}/telemetry': ['closed (M4)', DEV_IT + '#httpTelemetryAttributesAndErrors, #httpRevokedTokenIsRefused, #backPressurePausesMqttAndAnswers429'],
  'HTTP POST /api/v1/{token}/attributes': m4('httpTelemetryAttributesAndErrors'),
  'Device provisioning by profile key/secret': ['closed (M4)', DEV_IT + '#provisioningOverHttpAndMqtt; ' + ENT_IT + '#provisioningReturnsThePlainTokenToTheDevice'],
  'Time series': ['closed (M4)', DEV_IT + '#mqttTelemetryWithHashedToken; load test in OPERATIONS.md "Load test"'],
});
const WS_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtWebSocketIT.java';
const PUB_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtPublicShareIT.java';
const WID_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtWidgetsIT.java';
const F5 = 'tests/e2e/specs/f5-dashboard-share.spec.ts';
const WID_E2E = 'tests/e2e/specs/widget-bundles.spec.ts';
const m5ws = t => ['closed (M5)', WS_IT + '#' + t];
const m5w = ['closed (M5)', WID_IT + '#installsInScopeBundlesOnlyAndCleansExistingDatabases; ' + WID_E2E];
Object.assign(CLOSED, {
  'cmd NOTIFICATIONS_COUNT': m5ws('notificationsCountAndMarkAsRead'),
  'cmd NOTIFICATIONS': m5ws('notificationsCountAndMarkAsRead'),
  'cmd ENTITY_DATA': ['closed (M5)', WS_IT + '#routesUpdatesByCmdIdForTsLatestAndHistory; ' + ISO_IT + ' (WebSocket probes)'],
  'cmd ALARM_COUNT': ['closed (M5)', 'CE engine unchanged; tenant scope via ' + ISO_IT + ' (WebSocket probes, ALARM_DATA/ENTITY_COUNT); subscription limit ' + WS_IT],
  'cmd ENTITY_COUNT': ['closed (M5)', ISO_IT + ' (WebSocket probes)'],
  'cmd ALARM_DATA': ['closed (M5)', ISO_IT + ' (WebSocket probes)'],
  'authCmd first-frame authentication': ['closed (M5)', WS_IT + '#firstFrameMustAuthenticate, #badTokenClosesWith1008, #tokenInUrlIsRefused'],
  'tsCmd time series': m5ws('routesUpdatesByCmdIdForTsLatestAndHistory'),
  'historyCmd': m5ws('routesUpdatesByCmdIdForTsLatestAndHistory'),
  'UNSUBSCRIBE': m5ws('subscriptionLimitAndUnsubscribeFreesSlot'),
  'MARK_NOTIFICATIONS_AS_READ': m5ws('notificationsCountAndMarkAsRead'),
  'error codes / limits / heartbeat / reconnect': ['closed (M5)', WS_IT + ' (#unknownCommandIsBadRequest, #expiredTokenGetsError2AndClose4401, #subscriptionLimitAndUnsubscribeFreesSlot, #pageSizeAboveCapIsRefused, #sessionsPerUserLimit, #serverPingsAndDropsSilentClients, #reconnectReplaysSubscriptionsWithSameCmdIds)'],
  'Charts': m5w, 'Cards': m5w, 'Alarm widgets': m5w, 'Tables': m5w, 'Count widgets': m5w, 'Maps': ['closed (M5)', WID_IT + '; ' + WID_E2E + ' (OSM default, env keys)'],
  'Analogue gauges': m5w, 'Buttons': m5w, 'Control widgets': m5w, 'Status indicators': m5w, 'Liquid level': m5w, 'Digital gauges': m5w,
  'Entity admin widgets': m5w, 'Input widgets': m5w, 'Entity widgets': m5w, 'Home page widgets': m5w, 'Navigation widgets': m5w, 'Date': m5w,
  'HTML widgets': m5w, 'Gateway widgets': m5w,
  'Dashboard': ['closed (M5)', F5 + '; ' + PUB_IT],
  'Widget type / bundle': m5w,
  'N4 Dashboards (/dashboards)': ['closed (M5)', F5 + ' (list, make public)'],
  'N24 Widgets (/resources/widgets-library)': ['closed (M5)', WID_IT + ' (system library content); ' + WID_E2E],
  'Dashboard editor (edit mode, widget bundle picker)': ['closed (M5)', F5 + ' (edit mode, apply); ' + WID_E2E + ' (a widget from every in-scope bundle)'],
  'POST /api/dashboard': ['closed (M5)', F5 + '; ' + PUB_IT + '#publicSessionIsReadOnly'],
  'GET /api/dashboard/{id}': ['closed (M5)', F5 + '; ' + PUB_IT + '#anonymousViewerReadsThePublicDashboardAndDevice'],
  'GET /api/widgetsBundles': ['closed (M5)', WID_E2E],
  '/api/auth/login/public': ['closed (M5)', PUB_IT + ' (#publicLoginHasItsOwnRateLimit, isolation); ' + F5],
  'F2 MQTT/HTTP telemetry → charts': ['closed (M5)', F5 + ' (simulator → live chart); ' + DEV_IT + '; latency in OPERATIONS.md "Live update latency"'],
  'F5 Dashboard build (O) + public share (D)': ['closed (M5)', F5 + '; ' + PUB_IT],
});
const SUB_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtRuleNodeSubsetIT.java';
const ALM_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtAlarmLifecycleIT.java';
const NTF_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtNotificationsIT.java';
const AN_ISO_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtAlarmNotificationIsolationIT.java';
const F3 = 'tests/e2e/specs/f3-alarm-notification.spec.ts';
const m6a = t => ['closed (M6)', ALM_IT + '#' + t + '; ' + AN_ISO_IT];
const m6n = t => ['closed (M6)', NTF_IT + '#' + t + '; ' + AN_ISO_IT];
Object.assign(CLOSED, {
  'N5 Alarms (/alarms)': ['closed (M6)', F3 + ' (active alarm listed, cleared alarm leaves the default filter)'],
  'N6 Notifications (/notification)': ['closed (M6)', F3 + ' (bell, mark as read); ' + NTF_IT],
  'N22 Rule chains (/ruleChains)': ['closed (M6)', F3 + '; ' + SUB_IT],
  'Rule chain editor (node palette, canvas)': ['closed (M6)', F3 + ' (§7 palette, TBEL only); ' + SUB_IT + '#paletteOffersExactlyTheSubset'],
  'GET /api/components': ['closed (M6)', SUB_IT + '#paletteOffersExactlyTheSubset'],
  'POST /api/ruleChain': ['closed (M6)', SUB_IT + ' (save refusals)'],
  'GET /api/ruleChain/{id}': ['closed (M6)', F3],
  'GET /api/ruleChain/{id}/metadata': ['closed (M6)', SUB_IT + '#outAndHiddenNodesAreRefusedOnSave'],
  'GET /api/ruleChains': ['closed (M6)', F3],
  'GET /api/notifications': m6n('manualRequestReachesTheBellAndTheMailboxAndCanBeMarkedRead'),
  'GET /api/v2/alarm/{entityType}/{id}': m6a('ruleChainRaisesAndClearsAlarmFromDeviceTelemetry'),
  'GET /api/v2/alarms': m6a('restLifecycleWithSeverityUpdateAckCommentsClearAndDelete'),
  '/api/alarmsQuery/find': m6a('alarmsQueryFindServesTheAlarmWidgets'),
  '/api/notification/deliveryMethods': m6n('deliveryMethodsAreInAppAndEmailOnly'),
  '/api/notification/request': m6n('manualRequestReachesTheBellAndTheMailboxAndCanBeMarkedRead'),
  '/api/notification/request/preview': m6n('manualRequestReachesTheBellAndTheMailboxAndCanBeMarkedRead'),
  '/api/notification/rule': m6n('f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears'),
  '/api/notification/settings/user': m6n('manualRequestReachesTheBellAndTheMailboxAndCanBeMarkedRead'),
  '/api/notification/target': m6n('outOfScopeTemplatesAndRecipientsAreRefused'),
  '/api/notification/template': m6n('outOfScopeTemplatesAndRecipientsAreRefused'),
  'cmd ALARM_COUNT': ['closed (M6)', ALM_IT + '#alarmCountIsPushedOverWebSocket; ' + AN_ISO_IT + ' (foreign device: error 3)'],
  'cmd ALARM_DATA': ['closed (M6)', AN_ISO_IT + ' (foreign device: error 3); ' + ISO_IT],
  'cmd NOTIFICATIONS': ['closed (M6)', NTF_IT + '#f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears; ' + WS_IT + '#notificationsCountAndMarkAsRead'],
  'MARK_NOTIFICATIONS_AS_READ': ['closed (M6)', NTF_IT + '#f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears; ' + WS_IT + '#notificationsCountAndMarkAsRead'],
  'Rule chain + metadata': ['closed (M6)', SUB_IT + '; ' + ALM_IT + '#ruleChainRaisesAndClearsAlarmFromDeviceTelemetry'],
  'Alarm': ['closed (M6)', ALM_IT + '; ' + AN_ISO_IT],
  'Notification': ['closed (M6)', NTF_IT + '; ' + AN_ISO_IT],
  'F3 Rule chain → alarm → notification': ['closed (M6)', F3 + '; ' + NTF_IT + '#f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears'],
});
const NOTES_M6 = {
  'Settings tabs (Home, Mail server, Notifications, Repository, Auto-commit, AI models)': 'M6: Mail server tab gone (TVT_MAIL_* only, OPERATIONS.md "Outgoing mail"); Notifications tab gone (Slack and mobile app OUT)',
  '/api/notification/settings': 'M6: system notification settings only configure Slack and the mobile app (OUT); page hidden, endpoint left as CE',
  'F3 Rule chain → alarm → notification': 'runtime path designed and tested in M6, not observed on the reference (unk_9f008e6a)',
};
// M7: calculated fields and alarm rules (CE 4.3 engine, R; dialogs are the CE 4.3 components, compared with the reference).
const CF_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtCalculatedFieldsIT.java';
const AR_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtAlarmRulesIT.java';
const F4 = 'tests/e2e/specs/f4-calculated-field.spec.ts';
const AR_E2E = 'tests/e2e/specs/alarm-rule.spec.ts';
Object.assign(CLOSED, {
  'N21 Calculated fields (/calculatedFields)': ['closed (M7)', F4 + ' (empty state, Simple/Script only, create from the page)'],
  'Calculated field dialog + argument popover': ['closed (M7)', F4 + ' (dialog, argument pop-up, validation); ' + CF_IT],
  'Alarm rule dialog + condition + argument filter editors': ['closed (M7)', AR_E2E + ' (dialog, trigger and clear conditions, argument-filter editor); ' + AR_IT],
  'GET /api/{entityType}/{id}/calculatedFields': ['closed (M7)', CF_IT + '#simpleFieldComputesFromLatestTelemetryIntoTimeSeries; ' + F4 + ' (device tab)'],
  'GET /api/alarm/rules': ['closed (M7)', AR_IT + '#ruleRaisesEscalatesDeescalatesAndClearsTheAlarm; ' + AR_E2E],
  'GET /api/alarm/rules/{entityType}/{id}': ['closed (M7)', AR_IT + '#ruleRaisesEscalatesDeescalatesAndClearsTheAlarm; ' + AR_E2E + ' (device tab)'],
  'POST /api/calculatedField': ['closed (M7)', F4 + ' (observed body shape); ' + CF_IT + '#outOfScopeTypesAndInvalidBodiesAreRefused'],
  'GET /api/calculatedFields': ['closed (M7)', CF_IT + '#simpleFieldComputesFromLatestTelemetryIntoTimeSeries; ' + F4],
  'POST /api/entitiesQuery/find/keys': ['closed (M7)', F4 + ' (key autocomplete in the argument pop-up)'],
  'Calculated field': ['closed (M7)', CF_IT + '; ' + F4],
  'Alarm rule': ['closed (M7)', AR_IT + '; ' + AR_E2E],
  'F4 Calculated field': ['closed (M7)', F4 + '; ' + CF_IT],
});
Object.assign(NOTES_M6, {
  'Calculated field': 'M7: Simple and Script (TBEL) only (tvt_m7_cf_types); alarm rules are type ALARM',
  'Alarm rule': 'M7: CE 4.3 ALARM calculated fields; save request designed from the CE reference, not observed (unk_e36394a40873); alarms use the M6 alarm service and notifications',
  'F4 Calculated field': 'M7: runtime evaluation designed and tested, not observed on the reference',
  'Calculated field dialog + argument popover': 'M7: CE 4.3 dialog; differences from the reference in FLOWS.md F4',
  'Alarm rule dialog + condition + argument filter editors': 'M7: CE 4.3 editors; differences from the reference in FLOWS.md F3',
});
// M8: Tamil locale, branding pass 2 and the Tanuvintech Home page (D: designed from N1, not a copy of the reference page).
const M8_TA = 'tests/e2e/specs/m8-tamil.spec.ts';
const M8_BRAND = 'tests/e2e/specs/m8-brand-runtime.spec.ts';
const M8_UNIT = 'ui/src/app/tvt/home/tvt-home-core.test.mjs';
Object.assign(CLOSED, {
  'N1 Home (/home)': ['closed (M8)', M8_TA + ' (cards, empty and loaded states, English and Tamil); ' + M8_UNIT],
  'GET /api/dashboard/home': ['closed (M8)', M8_TA + ' (no home dashboard: the Tanuvintech Home page is shown)'],
  'GET /api/user/dashboards': ['closed (M8)', M8_TA + ' (Dashboards card, last viewed and starred)'],
});
Object.assign(NOTES_M6, {
  'N1 Home (/home)': 'M8: cards Alarms, Dashboards, Devices, Activity, Get started, Notifications, Quick links, Usage; AI prompt, IoT Hub, mobile app, billing and Customize home left out (tvt_m8_home_skipped)',
  'GET /api/user/settings/GETTING_STARTED': 'M8: Get started marks are kept in the browser (localStorage), not in user settings (tvt_m8_home_skipped)',
  'GET /api/user/settings/QUICK_LINKS': 'M8: fixed quick links, not editable (tvt_m8_home_skipped)',
  'GET /api/usage': 'M8: the Home Usage card counts entities with the list endpoints; /api/usage not used',
});
// M9: operations and security hardening (audit log, API usage, metrics, rate limits, retention).
const OPS_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtOpsSecurityIT.java';
const M9_E2E = 'tests/e2e/specs/m9-usage-audit.spec.ts';
Object.assign(CLOSED, {
  'N33 Audit logs (/security-settings/auditLogs)': ['closed (M9)', M9_E2E + ' (failed login, login and a new device listed); ' + OPS_IT + '#auditLogRecordsLoginsCrudCredentialsAndRpc, #settingsChangesAreAuditedWithSecretsMasked, #noEndpointCanSwitchTheAuditLogOff, #auditRetentionDropsPartitionsOlderThanTheTtl'],
  'N38 API usage (/usage)': ['closed (M9)', M9_E2E + ' (transport messages and data points after device traffic); ' + OPS_IT + '#apiUsagePageShowsRealNumbers'],
  'GET /api/audit/logs/entity/{entityType}/{id}': ['closed (M9)', OPS_IT + '#auditLogRecordsLoginsCrudCredentialsAndRpc'],
  'GET /api/usage': ['closed (M9)', OPS_IT + '#apiUsagePageShowsRealNumbers; ' + M9_E2E],
  'Audit log entry': ['closed (M9)', OPS_IT + ' (LOGIN success and failure, ADDED, UPDATED, CREDENTIALS_UPDATED without the token, RPC_CALL, DELETED, settings UPDATED with secrets masked)'],
});
Object.assign(NOTES_M6, {
  'N38 API usage (/usage)': 'M9: CE usage dashboard; numbers come from the CE usage reporter (every USAGE_STATS_REPORT_INTERVAL, 60 s)',
  'N33 Audit logs (/security-settings/auditLogs)': 'login, lockout and refresh-reuse audit entries tested in TvtAuthHardeningIT (M2); M9: system-settings entries of the sysadmin are stored under the system tenant, which has no audit page in CE (tvt_m9_sysadmin_audit_no_ui)',
});
const NOTES_M5 = ({
  'SCADA symbols (+5 packs)': 'not installed; removed from existing databases at start (M5, docs/WIDGETS.md)',
  'Edge widgets': 'not installed (M5, docs/WIDGETS.md)',
  'GPIO widgets': 'hidden until decided: in tvt.widgets.excluded-bundles (M5, docs/WIDGETS.md)',
  'Files': 'no such bundle in the CE base (M5, docs/WIDGETS.md)',
  'Advanced analytics bundle': 'no such bundle in the CE base',
  'Device Emulator': 'no such bundle in the CE base',
  'GET /api/dashboard/home': 'served by CE; a configured home dashboard replaces the Tanuvintech Home page (M8)',
  'GET /api/dashboards/all': 'served by CE (tenant dashboards list); not exercised by an M5 test',
  'F5 Dashboard build (O) + public share (D)': 'public share designed, not observed (unk_edb4f1ce); see SECURITY.md §4b',
});
// M10: ledger closure. Every IN row ends as closed (test) or deferred (reason, owner decision); the generator fails otherwise.
const M10_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtLedgerClosureIT.java';
const CHART_IT = 'backend/application/src/test/java/org/tanuvintech/server/it/TvtChartAggregatesIT.java';
const M10_E2E = 'tests/e2e/specs/m10-screens.spec.ts';
const m10 = t => ['closed (M10)', M10_IT + '#' + t];
const m10e = t => ['closed (M10)', M10_E2E + (t ? ' (' + t + ')' : '')];
Object.assign(CLOSED, {
  'N9 Gateways (/entities/gateways)': m10e('the bundled dashboard loads and shows its widgets'),
  'N10 Assets (/entities/assets)': m10e('create, validation, list'),
  'N12 Asset profiles (/profiles/assetProfiles)': m10e('create, list, pick for an asset'),
  'N13 Entity views (/entities/entityViews)': m10e('create for a device, read telemetry through the view'),
  'N25 Images (/resources/images)': m10e('upload, list'),
  'N27 Scripts (/resources/javascript-library)': m10e('upload an extension, list'),
  'N28 Files (/resources/resources-library)': m10e('upload, list'),
  'N29 Two-factor authentication (/security-settings/2fa)': ['closed (M10)', M10_E2E + ' (system administrator page offers TOTP only, SMS refused); ' + AUTH_IT + '#totpIsTheOnlyTwoFactorProvider'],
  'N37 Settings (/settings)': m10e('only the Home tab; home dashboard saved and used'),
  'N46 User menu ("Tenant administrator")': m10e('name, role, Account, Logout'),
  'Device details drawer (10 tabs)': ['closed (M10)', M10_E2E + ' (every tab opens its content); ' + F1],
  'Asset details drawer (9 tabs)': m10e('every tab opens its content'),
  'Customer details drawer (9 tabs, Hierarchy)': ['closed (M10)', M10_E2E + ' (every tab opens its content); ' + F6],
  'User details drawer (7 tabs)': ['closed (M10)', M10_E2E + ' (every tab opens its content); ' + F6],
  'Settings tabs (Home, Mail server, Notifications, Repository, Auto-commit, AI models)': m10e('Home tab; the OUT tabs are gone'),
  'GET /api/resource/dashboard/system/gateways_dashboard.json': m10e('the Gateways page loads it'),
  'GET /api/dashboards/all': m10('dashboardListVisitsAndHomeDashboard'),
  'GET /api/tenant/dashboard/home/info': ['closed (M10)', M10_IT + '#dashboardListVisitsAndHomeDashboard; ' + M10_E2E],
  'GET /api/user/dashboards/{id}/VISIT': m10('dashboardListVisitsAndHomeDashboard'),
  'POST /api/events/{entityType}/{id}': m10('eventsAreListedFilteredAndCleared'),
  'Event (error/lifecycle/debug)': m10('eventsAreListedFilteredAndCleared'),
  'GET /api/system/params': m10('userSettingsArePerUserAndReachTheSystemParameters'),
  'PUT /api/user/settings': m10('userSettingsArePerUserAndReachTheSystemParameters'),
  'GET /api/user/settings/GETTING_STARTED': m10('userSettingsArePerUserAndReachTheSystemParameters'),
  'GET /api/user/settings/QUICK_LINKS': m10('userSettingsArePerUserAndReachTheSystemParameters'),
  'User settings': m10('userSettingsArePerUserAndReachTheSystemParameters'),
  '/api/entityView': m10('entityViewsExposeOnlyTheChosenKeys'), '/api/entityView/types': m10('entityViewsExposeOnlyTheChosenKeys'),
  '/api/entityViews': m10('entityViewsExposeOnlyTheChosenKeys'), 'Entity view': ['closed (M10)', M10_IT + '#entityViewsExposeOnlyTheChosenKeys; ' + M10_E2E],
  '/api/image': m10('imagesUploadPreviewExportAndImport'), '/api/image/import': m10('imagesUploadPreviewExportAndImport'),
  '/api/resource/upload': m10('resourcesUploadListAndDownload'),
  'Image / resource': ['closed (M10)', M10_IT + '#imagesUploadPreviewExportAndImport, #resourcesUploadListAndDownload; ' + M10_E2E],
  '/api/notification/settings': m10('systemAdministratorManagesTenantsAndProfiles'),
  '/api/tenantProfile': m10('systemAdministratorManagesTenantsAndProfiles'), '/api/tenantProfileInfo/default': m10('systemAdministratorManagesTenantsAndProfiles'),
  '/api/uiSettings/helpBaseUrl': m10('systemAdministratorManagesTenantsAndProfiles'), 'Tenant': m10('systemAdministratorManagesTenantsAndProfiles'),
  '/api/widgetType': m10('tenantWidgetsBundleAndType'), '/api/widgetsBundle': m10('tenantWidgetsBundleAndType'),
});
// Deferred: in scope, not built, listed for the owner with the reason and what covers the need today.
const DEFERRED = {
  'N17 Users (/users)': 'tenant-wide Users page not built: CE 4.3 has none and no flow (F1-F6) needs it. Today: Customers > Manage users per customer (F6 E2E), Tenants > Manage tenant admins, and GET /api/userInfos/all for the API (TvtEntitiesParityIT). Needs a new list page; owner decision (tvt_m3_users_page)',
  'N45 Search / "Go to..." combobox': 'global command palette not built: CE 4.3 has none (only the search field of each table) and no flow (F1-F6) needs it. Today: side menu plus the search field of every table. Needs a new component; owner decision (tvt_m10_goto_search)',
  'GPIO widgets': 'owner decision: in the CE base but hidden by tvt.widgets.excluded-bundles; removing "gpio_widgets" from that list turns them on',
  'Files': 'owner decision: no such bundle in the CE base, so it would be new work; files can be uploaded under Resources > Files',
};
// Rows that Phase 1 listed as IN and M10 moved to OUT; set here, not in OUT_PREFIX, so that no row disappears and the ids stay.
const M10_OUT = new Set(['GET /api/permissions/allowedPermissions', 'GET /api/translation/full/en_US', 'GET /api/resources/{id}/preview',
  '/api/noauth/whiteLabel/loginWhiteLabelParams', '/api/tenant/whiteLabelingAllowed']);
const NOTES_M10 = {
  '/api/noauth/whiteLabel/loginWhiteLabelParams': 'D10: white labeling is not built; the login page carries the Tanuvintech brand (m8-brand-runtime E2E)',
  '/api/tenant/whiteLabelingAllowed': 'D10: white labeling is not built',
  'GET /api/permissions/allowedPermissions': 'D11: roles and group permissions are not built; access follows the authority (tested in TvtCrossTenantIsolationIT and F6)',
  'GET /api/translation/full/en_US': 'the UI ships its locale files (en_US, ta_IN) as static assets (m8-tamil E2E), so the server translation API of 4.4 is not needed',
  'GET /api/resources/{id}/preview': '4.4 path; CE 4.3 serves /api/images/{type}/{key}/preview (tested in TvtLedgerClosureIT#imagesUploadPreviewExportAndImport)',
  'Device details drawer (10 tabs)': 'M10: 9 tabs; the reference tab that is missing here is Version control (D9)',
  'Asset details drawer (9 tabs)': 'M10: the Version control tab is left out (D9)',
  'Customer details drawer (9 tabs, Hierarchy)': 'M10: no Hierarchy tab or button (D11: Tenant -> Customer only) and no Version control tab (D9)',
  'User details drawer (7 tabs)': '5 of the 6 tabs of CE 4.3; API keys are not provided (docs/SECURITY.md section 7)',
  'GET /api/dashboards/all': 'M10: alias over the CE list of the caller\'s own scope, like the other /all endpoints (tvt_m3_info_endpoints)',
  '/api/uiSettings/helpBaseUrl': 'M10: the default is /assets; it was the upstream GitHub address (tvt_m10_help_url)',
};
// Notes written before a row was finished; M10 closes the rows, so these would mislead.
const STALE = new Set(['N29 Two-factor authentication (/security-settings/2fa)', 'GET /api/dashboards/all', 'GET /api/permissions/allowedPermissions',
  'Device details drawer (10 tabs)', 'Customer details drawer (9 tabs, Hierarchy)', 'User details drawer (7 tabs)', 'N17 Users (/users)', 'GPIO widgets', 'Files']);
// Backend parts done; the screen or the rest of the obligation stays open.
const NOTES = {
  'N29 Two-factor authentication (/security-settings/2fa)': 'backend TOTP-only tested in TvtAuthHardeningIT (M2); screen open',
  'N33 Audit logs (/security-settings/auditLogs)': 'login, lockout and refresh-reuse audit entries tested in TvtAuthHardeningIT (M2)',
  'Device profile details (7 tabs) + 3-step create wizard': 'CE 4.3 wizard steps are Details, Transport, Device provisioning (see tvt_m3_device_profile_wizard_steps)',
  'N17 Users (/users)': 'CE 4.3 has no tenant-wide users page; customer users tested via Customer > Manage users (F6). See tvt_m3_users_page',
  'Device details drawer (10 tabs)': 'credentials dialog and check-connectivity tested in F1 (M3); other tabs not yet',
  'Customer details drawer (9 tabs, Hierarchy)': 'drawer opens with its tabs in F6 (M3); per-tab behaviour not yet',
  'User details drawer (7 tabs)': 'user creation and activation tested in F6 (M3); drawer tabs not yet',
  'Device provisioning by profile key/secret': 'REST provisioning service (M3) and the HTTP and MQTT device paths (M4) tested; still not observed on the reference',
  'F2 MQTT/HTTP telemetry → charts': 'ingest → storage over MQTT and HTTP tested in TvtDeviceApiIT and load-tested (M4); live chart over WebSocket in the F5 E2E (M5)',
  ...NOTES_M5,
  ...NOTES_M6,
  'Audit log entry': 'LOCKOUT / LOGIN failure entries tested in TvtAuthHardeningIT (M2)',
};
for (const k of M10_OUT) { const r = rows.find(x => x.item === k); if (!r) throw new Error('no ledger row is called: ' + k); r.scope = 'OUT'; }
for (const k of [...Object.keys(CLOSED), ...Object.keys(DEFERRED), ...Object.keys(NOTES_M10)])
  if (!rows.some(r => r.item === k)) throw new Error('no ledger row is called: ' + k);
for (const k of STALE) delete NOTES[k];
for (const [k, v] of Object.entries(NOTES_M10)) NOTES[k] = NOTES[k] ? NOTES[k] + '; ' + v : v;
for (const r of rows) {
  if (DEFERRED[r.item]) { r.status = 'deferred (M10)'; r.deferred = DEFERRED[r.item]; r.note = (r.note ? r.note + '; ' : '') + DEFERRED[r.item]; }
  if (CLOSED[r.item]) { r.status = CLOSED[r.item][0]; r.evidence += '; test: ' + CLOSED[r.item][1]; }
  if (NOTES[r.item]) r.note = (r.note ? r.note + '; ' : '') + NOTES[r.item];
  if (r.cat === 'REST' && r.scope === 'IN') r.note = (r.note ? r.note + '; ' : '') + 'cross-tenant isolation tested (M2, TvtCrossTenantIsolationIT)';
}

// Unknowns (record_unknown registry, status open unless stated)
const unknowns = [
  ['unk_79e942f7e90d', 'high', 'Login / token refresh / logout requests and token lifetimes. RESOLVED BY DESIGN in M2 (designed, not observed on the reference): POST /api/auth/login → 15-min JWT access + 7-day refresh; POST /api/auth/token rotates the pair on every use (reuse of a used refresh token revokes the whole session); POST /api/auth/logout and any password change/reset revoke refresh tokens, which are stored as SHA-256 hashes. Lockout 5 failures/15 min; per-IP and per-user rate limits (429). See docs/SECURITY.md.', 'SECURITY.md; ' + AUTH_IT],
  ['unk_f1ac963e607b', 'high', 'Telemetry ingest → storage → live chart path. PARTLY RESOLVED BY DESIGN in M4 (designed and tested in Tanuvintech, still NOT observed on the reference, which was never sent telemetry): MQTT and HTTP ingest with hashed access tokens → in-memory queue → ts_kv / ts_kv_latest, with a back-pressure gate (MQTT reads paused, HTTP 429). Topics and payloads follow the CE 4.3 reference (R). RESOLVED BY DESIGN in M5 for the live chart (still not observed on the reference): the CE subscription manager pushes saved telemetry over /api/ws to ENTITY_DATA subscriptions; the F5 E2E shows simulator telemetry arriving in a time-series chart, and the ingest-to-WebSocket latency is measured in OPERATIONS.md "Live update latency".', 'DEVICE_API.md; WEBSOCKET.md; ' + DEV_IT + '; ' + F5 + '; OPERATIONS.md "Load test", "Live update latency"; FLOWS.md F2'],
  ['unk_e36394a40873', 'medium', 'Alarm rule save request and body. RESOLVED BY DESIGN in M7 (designed and tested in Tanuvintech, NOT observed on the reference): the CE 4.3 reference (R) shape is used: POST /api/alarm/rule with {entityId, name (= alarm type), debugSettings, configurationVersion, additionalInfo:{description}, configuration:{type:"ALARM", arguments:{<name>:{refEntityKey:{key, type}, defaultValue}}, createRules:{<SEVERITY>:{condition:{type:SIMPLE|DURATION|REPEATING, expression:{type:SIMPLE, operation, filters:[{argument, valueType, operation, predicates}]} or {type:TBEL, expression}, schedule}, alarmDetails, dashboardId}}, clearRule, propagate, propagateToOwner, propagateToTenant, propagateRelationTypes}}; the answer is the saved rule with its id. Stored as a calculated field of type ALARM; reads at /api/alarm/rules(/{entityType}/{id}), delete at DELETE /api/alarm/rule/{id}.', 'FLOWS.md F3 "Alarm rules (M7)"; ' + AR_IT + '; ' + AR_E2E],
  ['unk_9f008e6a0d14', 'medium', 'Rule chain → alarm → notification at runtime. RESOLVED BY DESIGN in M6 (designed and tested in Tanuvintech but not observed on the reference): device telemetry → root rule chain → TBEL script filter → create alarm (CE 4.3 alarm service); a normal reading → clear alarm; a notification rule (Alarm trigger: created, cleared) → tenant administrators → in-app notification over /api/ws (NOTIFICATIONS, NOTIFICATIONS_COUNT, mark as read) and email through the TVT_MAIL_* server. Tested with the simulator and a Mailpit catcher.', 'FLOWS.md F3; RULE_NODES.md "Threshold alarm"; ' + NTF_IT + '#f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears; ' + F3],
  ['unk_edb4f1cefc9f', 'medium', 'Dashboard public share mechanism and URL. RESOLVED BY DESIGN in M5 (designed, not observed on the reference): the CE public customer is kept (dashboard and devices assigned to it; link /dashboard/{id}?publicId={publicCustomerId}; anonymous POST /api/auth/login/public), made read-only (READ, READ_ATTRIBUTES, READ_TELEMETRY only; other requests 403), with its own rate limits (per IP, per tenant, public logins, WebSocket sessions per public customer) and isolation tests.', 'SECURITY.md §4b; ' + PUB_IT + '; ' + F5],
  // Found in M0 (not REA registry entries): flagged so they are never treated as observed.
  ['tvt_m0_fork_base', 'high', 'The fork base is CE v4.3.1.9, but the reference tenant runs 4.4.2 PAAS. Do the endpoints, payloads and screens observed on 4.4.2 match the 4.3.1.9 base?', 'PROVENANCE.md; verify per obligation in M3–M7'],
  ['tvt_m0_upstream_license', 'medium', 'ThingsBoard 4.4.0 and later is BUSL-1.1, so no upstream change after the 4.3.x Apache-2.0 line can be merged. How will security fixes be handled?', 'PROVENANCE.md; owner decision on update policy'],
  // Found in M1 (assumptions in the production deploy, not observed).
  ['tvt_m1_backup_disk', 'high', 'Backups default to the same 200 GB disk as the database, and a same-disk backup does not survive a disk loss. MEASURED in M4 at 100 msg/s (dev PC, scaled; extrapolated to a year): database about 120–157 GB, one nightly dump about 38 GB (≈ 2.9 bytes per compressed row), a base backup close to the database size, WAL archive 6.3–7.5 GB/day (44–53 GB per week). Backups need roughly 290–320 GB beyond the database at one year: they do not fit. M9: the separate-volume procedure (TVT_BACKUP_DIR) and the off-site copy (deploy/scripts/offsite-sync.sh with TVT_OFFSITE_RSYNC_TARGET, plus a --check freshness alarm) are documented and tested against a local target in restore-test.sh. Still open: the owner picks the volume (at least 350 GB, 250 GB with one dump) and the off-site target.', 'OPERATIONS.md §4.2, §4.4, §9; deploy/scripts/offsite-sync.sh; tests/deploy/restore-test.sh'],
  ['tvt_m1_mqtts_cert_reload', 'medium', 'The CE 4.3 MQTTS listener reads its certificate only at start (assumption from code reading; no hot reload found). Renewal therefore needs a tvt-server restart, which drops MQTT connections for about a minute every ~60 days.', 'deploy/scripts/mqtts-cert-reload.sh (smoke-tested); revisit if hot reload is added'],
  ['tvt_m1_csp_unsafe_eval', 'medium', "The CSP allows 'unsafe-eval' and 'unsafe-inline' scripts because the forked widget engine compiles widget code at runtime (new Function in the UI bundle). M5 checked it in Chromium: a dashboard with one widget from each of the 20 in-scope bundles renders under the production CSP with no violations and no widget errors; without 'unsafe-eval' 175 eval calls are blocked and all 20 widgets fail. So 'unsafe-eval' is still required; removing it needs precompiled widgets.", 'deploy/nginx/snippets/tvt-security-headers.conf; ' + WID_E2E + '; WIDGETS.md "Content-Security-Policy"; M9: still required, recorded as an accepted risk of the ZAP baseline (SECURITY.md §8)'],
  // Found in M2 (designed, not observed).
  ['tvt_m2_device_token_hashing', 'medium', 'Device access tokens were stored in plain text. RESOLVED BY DESIGN in M3 (designed, not observed): stored as h1$ SHA-256 hashes, existing rows migrated on start; the plaintext is shown once to the user who set it (Check connectivity / credentials dialog) and to a provisioning device, then masked; connection commands show a placeholder. See docs/SECURITY.md §4a.', 'SECURITY.md §4a; backend/application/src/test/java/org/tanuvintech/server/it/TvtEntitiesParityIT.java'],
  ['tvt_m2_login_state_in_memory', 'medium', 'Login lockout counters and rate-limit buckets are in memory per server process. With one tvt-server (§3) that is exact; a restart clears them, and a second server would need shared state (Postgres or Valkey).', 'LoginGuard.java; revisit if the server is scaled out'],
  ['tvt_m2_refresh_reuse_grace', 'low', 'A used refresh token presented again within 10 s (tvt.security.refresh.reuse-grace-seconds) is refused but does not revoke the session, so two browser tabs refreshing at once do not log each other out. A thief who replays within those 10 s is refused but not detected.', 'RefreshTokenService.java; TvtVerificationFixesIT (grace 10 s), TvtAuthHardeningIT (grace 0), tests/e2e/specs/verification-fixes.spec.ts (two tabs)'],
  ['tvt_m2_cross_tenant_403_vs_404', 'low', 'CE answers cross-tenant reads by id with 403 (permission denied) rather than 404, which confirms that the id exists. Ids are random UUIDs, so this leaks no data; changing it would touch every CE controller.', 'TvtCrossTenantIsolationIT report; SECURITY.md'],
  ['tvt_m2_upgrade_invalidates_tokens', 'low', 'Activation/reset tokens are now stored hashed and refresh tokens must be registered, so links and sessions issued before M2 stop working on upgrade (users log in again; pending links must be re-sent). No production data exists yet.', 'CHANGELOG M2'],
  ['tvt_m1_compression_ratio', 'medium', 'The restore test measured 2.9x compression on a tiny table of random values, far below the 10–20x assumed in §5. RESOLVED BY MEASUREMENT in M4 (synthetic values, not real sensors): a full day at production density compresses 34x for a random walk (5.0 bytes/row) and 21x for independent random values (8.1 bytes/row); the live load-test data 22x (7.4 bytes/row). Above the 8x fallback threshold. Text or JSON values were not measured.', 'OPERATIONS.md §9.2; simulator/loadtest/loadtest.mjs'],
  // Found in M3 (designed, not observed).
  ['tvt_m3_mqtt_basic_password', 'medium', 'MQTT basic credentials (client id / user name / password) keep the CE storage in credentials_value and are not hashed by Tanuvintech code. Only ACCESS_TOKEN credentials are hashed and shown once.', 'SECURITY.md §4a "Not covered"'],
  ['tvt_m3_reveal_in_memory', 'low', 'The shown-once plaintext token is kept in server memory for at most tvt.device-token.reveal-seconds (default 300) for the user who set it. A server restart in that window loses it (the user generates a new token); a second server would not see it.', 'DeviceTokenRevealStore.java; revisit if the server is scaled out'],
  ['tvt_m3_preprovisioned_token', 'low', 'Provisioning a pre-created device (allow-create off, device name exists) issues a fresh access token because the stored one is hashed; any token set earlier for that device stops working. CE returned the existing token.', 'DeviceProvisionServiceImpl.java; TvtEntitiesParityIT#provisioningReturnsThePlainTokenToTheDevice'],
  ['tvt_m3_device_profile_wizard_steps', 'low', 'The reference (4.4.2) shows Alarm rules as the third step of the device-profile wizard. CE 4.3 has Details, Transport configuration, Device provisioning; alarm rules are a separate feature planned for M7. M7: the wizard keeps its three CE steps; alarm rules for a profile are added on the saved profile\'s Alarm rules tab or on Alarms > Alarm rules (entity type Device profile), which TvtAlarmRulesIT#tbelConditionOnADeviceProfileRule covers. Adding a wizard step is an owner decision.', 'tests/e2e/specs/f1-device-provisioning.spec.ts; ' + AR_IT],
  ['tvt_m3_users_page', 'medium', 'The reference has a tenant-wide Users page (N17 /users). CE 4.3 manages users per customer (Customer > Manage users), which F6 tests. A tenant-wide page is not built. DEFERRED in M10: owner decision.', 'LEDGER N17 (Deferred); owner decision whether to build it'],
  // Found in M4 (designed, not observed).
  ['tvt_m4_sizing_revised', 'high', 'ARCHITECTURE.md §5 sizing revised by the M4 load test (dev PC, scaled, extrapolated linearly from 1.5 M live and 6.9 M sample rows): uncompressed rows are about 165 bytes, not 80, so the 7-day uncompressed window is about 40 GB, not 20 GB; compressed telemetry is 64–102 GB/year (assumed 50–100 GB); the database at one year is about 120–157 GB of 200 GB (assumed 85–135 GB). Compressing after 2 days instead of 7 would bring it to 90–129 GB. Owner decision on the compression window; the backup volume is tvt_m1_backup_disk. M9: TVT_TS_COMPRESS_AFTER_DAYS=2 is a tested option (TvtTimescalePoliciesIT); the default stays 7.', 'OPERATIONS.md §6.1, §9.3; ARCHITECTURE.md §5'],
  ['tvt_m4_loadtest_partial', 'medium', 'The M4 load test is not a clean full-scale run: the PC slept for 29 minutes (08:57:30–09:26:18 UTC) in the steady 100 msg/s hour, leaving 31.2 minutes of clean running and 30.2 minutes of valid measurement in two windows; the driver was killed 70 s into the burst and re-attached, so CPU and memory for the steady hour were not sampled; memory limits were about half of production on a 4 vCPU Docker VM. Measured: 100 msg/s and 500 msg/s stored in full, ingest-to-storage p99 207 ms steady and 1,030 ms in the burst, no 429. Not measured: a production host, a continuous hour. M5 added ingest-to-WebSocket at the same scaling: p99 509 ms in a 500 msg/s burst (OPERATIONS.md §10). M10 ran the full hour without interruption on the same PC: nothing failed, ingest-to-storage p99 211 ms steady and 1,203 ms in the burst (335 ms in a shorter run the same day), ingest-to-WebSocket p99 718 ms in the burst. Still open: the production host with its memory settings and months of data.', 'OPERATIONS.md §9.1, §9.4, §9.5; repeat on the production host before go-live'],
  ['tvt_m4_at_most_once_ingest', 'medium', 'The monolith uses the CE in-memory queue (§6). A message is acknowledged to the device (MQTT PUBACK, HTTP 200) once it is queued, before it is stored, so a tvt-server crash or restart loses what is still queued (at most the back-pressure capacity, 50,000 messages by default; normally under a second of traffic). Devices that need delivery guarantees must resend on reconnect.', 'DEVICE_API.md §6; ARCHITECTURE.md §6; revisit with a persistent queue if the server is scaled out'],
  ['tvt_m4_gate_counts_all_topics', 'low', 'The back-pressure gate compares the total backlog of all in-memory queue topics (rule engine, core, notifications as well as telemetry) with tvt.ingest.queue-capacity. A rule chain that falls behind therefore also pauses device ingest. That is intended (it protects memory) but means the threshold is not a pure telemetry queue length.', 'IngestGate.java; TvtDeviceApiIT#backPressurePausesMqttAndAnswers429'],
  ['tvt_m4_token_in_url', 'medium', 'The HTTP device API carries the access token in the URL path (CE design, R). The nginx access log now redacts it, but the nginx error log and any proxy in front of nginx can still record it. MQTT keeps the token out of URLs.', 'deploy/nginx/tvt-log.conf; DEVICE_API.md §2'],
  // Found in M5 (designed, not observed).
  ['tvt_m5_ws_page_cap', 'low', 'WEBSOCKET.md designed a cap of 100 entities per ENTITY_DATA page, but the CE dashboard UI requests pages of 1024 entities (entity aliases), so the cap is 1024 (TVT_WS_MAX_ENTITIES_PER_PAGE). Larger pages get error 4.', 'WEBSOCKET.md "Limits"; ' + WS_IT + '#pageSizeAboveCapIsRefused'],
  ['tvt_m5_ws_merge', 'low', 'The designed per-subscription merging (at most one update per 500 ms, latest value wins) is not built: the CE engine sends time-series increments that charts append, so merging would drop points. CE\'s per-session update rate limit and queue limit stay. Revisit if a busy dashboard floods browsers.', 'WEBSOCKET.md "Limits"'],
  ['tvt_m5_ws_token_expiry', 'low', 'An expired access token is detected when the client next sends a command (error 2, close 4401). A session that only receives keeps receiving after its token expires, as in CE, until it next sends a command or reconnects. The UI refreshes its token and reconnects quietly.', 'TbWebSocketHandler.java; ' + WS_IT + '#expiredTokenGetsError2AndClose4401'],
  ['tvt_m5_ws_replay_ids', 'low', 'On reconnect the CE UI re-sends its subscriptions with cmdIds renumbered from 1 in subscription order, so they equal the earlier ids only when the order is unchanged. The server accepts any ids; nothing depends on the ids staying the same.', 'websocket.service.ts; ' + WS_IT + '#reconnectReplaysSubscriptionsWithSameCmdIds'],
  ['tvt_m5_public_embed', 'low', 'frame-ancestors \'self\' and X-Frame-Options SAMEORIGIN stop other sites from embedding a public dashboard in an iframe. Owner decision whether embedding should be allowed (it needs a per-deployment frame-ancestors list).', 'SECURITY.md §4b; tvt-security-headers.conf'],
  ['tvt_m5_scada_images', 'low', 'Databases created before M5 keep the SCADA symbol images in the image library after the SCADA bundles and widget types are removed at start. They are unused and can be deleted in the UI.', 'WIDGETS.md "Library scope"; TvtWidgetScope.java'],
  ['tvt_m5_google_maps_csp', 'low', 'Google map layers load https://maps.googleapis.com scripts, which the production CSP blocks unless TVT_CSP_SCRIPT_SRC_EXTRA adds it. OpenStreetMap (default) and HERE tiles need no CSP change. Google and HERE keys are browser keys, visible to dashboard viewers; restrict them by referrer.', 'WIDGETS.md "Map keys", "Content-Security-Policy"'],
  // Found in M6 (designed, not observed).
  ['tvt_m6_hidden_nodes', 'low', 'ARCHITECTURE.md §7 lists the IN rule nodes; 18 further CE nodes that are neither IN nor OUT (assign/unassign customer, copy to entity view, check relation, GPS geofencing, customer/tenant details, device profile, split array, REST call reply, delay, synchronization, …) are hidden too. Old chains that use them are refused on save and the nodes are not started. Owner decision if any of them should be IN.', 'RULE_NODES.md "Not available"; TvtRuleNodeScopeTest#hiddenNodesAreExactlyTheDocumentedOnes'],
  ['tvt_m6_env_only_mail', 'low', 'The mail server is set only by TVT_MAIL_* (D: secrets via environment). The CE Mail server page, its stored settings, OAuth2 mail (Gmail / Office 365 tokens) and per-node SMTP servers are gone; one SMTP relay with a password serves every tenant.', 'OPERATIONS.md "Outgoing mail"; ' + NTF_IT + '#mailServerIsSetByTheEnvironmentOnly'],
  ['tvt_m6_js_flag_build_time', 'low', 'TVT_SCRIPTS_JS_ENABLED=true lets the server accept JavaScript scripts, but the UI hides the JavaScript choice at build time (tvtFeatureFlags.jsScripts) and the monolith runs no JS executor, so JavaScript nodes would still fail. JavaScript is not supported; the flag exists for a later decision.', 'RULE_NODES.md "Scripts: TBEL only"; ui/src/app/tvt/features.ts'],
  ['tvt_m6_legacy_js_nodes', 'low', 'A chain imported from elsewhere with JavaScript nodes (or old configs without scriptLang) cannot be saved until each script is rewritten in TBEL; the node editor shows the old script but saving explains the refusal. No automatic conversion.', 'RULE_NODES.md; ' + SUB_IT + '#javaScriptIsRefusedAndTbelAccepted'],
  // Found in M7 (designed, not observed).
  ['tvt_m7_cf_types', 'low', 'CE 4.3 has seven calculated-field types. ARCHITECTURE.md §4 scopes calc-fields to Simple and Script; Alarm (alarm rules) is the third type kept. Geofencing, Propagation, Related entities aggregation and Time series data aggregation are not offered and are refused on save (400). Owner decision if any of them should be IN.', 'TvtCalculatedFieldScope.java; ' + CF_IT + '#outOfScopeTypesAndInvalidBodiesAreRefused; ui/src/app/tvt/features.ts'],
  ['tvt_m7_dialogs_vs_reference', 'low', 'The calculated-field and alarm-rule dialogs are the CE 4.3 components. Every label observed on the reference (bundle-07/08: Create new calculated field, argument pop-up fields, Process right away, Use latest timestamp; Create new alarm rule, Trigger conditions, Active all the time, Clear condition, Advanced settings, Argument filters) exists in them. Not compared: field order, the entity picker (the reference shows Entity type + Device profile, CE a combined entity selector), Add from IoT Hub (hidden, IoT Hub OUT), and the four out-of-scope calculated-field types (hidden).', 'FLOWS.md F3, F4; ' + F4 + '; ' + AR_E2E],
  ['tvt_m3_info_endpoints', 'medium', 'The reference calls GET /api/deviceInfos/all, /assetInfos/all, /customerInfos/all, /customer/info/{id}, /userInfos/all and /user/info/{id}, which the CE 4.3 base does not have. M3 adds them as aliases over the CE lists of the caller\'s own scope (tenant, or a customer user\'s customer; D11) returning the CE models: no owner-name or entity-group fields. Response shapes beyond those were not compared with the reference.', 'TvtEntityInfoController.java; TvtEntitiesParityIT#devicesProfilesAndAssets, #customersAndUsers'],
  // Found in M8 (designed, not observed).
  ['tvt_m8_ta_review', 'high', 'All ta_IN strings (4,505 keys) are machine drafts and NOT reviewed. The UI must not present them as reviewed; the owner (a Tamil reader) or a translator reviews them with docs/i18n/ta_IN-review.tsv.', 'docs/i18n/ta_IN-review.md; tools/i18n/ta-in-check.mjs (CI missing-key check)'],
  ['tvt_m8_ta_scope', 'medium', 'Which en_US keys need Tamil: ui/i18n/ta_IN.scope.json leaves out keys of OUT features (Edge, SCADA, PE, mobile app and others) and values that stay the same in Tamil (protocol, product and language names). Out-of-scope screens fall back to English.', 'ui/i18n/ta_IN.scope.json; tools/i18n/ta-in-check.mjs'],
  ['tvt_m8_ta_phase2', 'low', 'Not translated in M8: widget settings help (src/assets/help/*), server-side mail templates and notification texts, rule-node descriptions from the server, and CE JSON home dashboards (sysadmin). They stay English.', 'docs/i18n/ta_IN-review.md'],
  ['tvt_m8_home_skipped', 'low', 'Home cards on the reference that Tanuvintech leaves out: AI prompt, IoT Hub, Mobile app, billing / Upgrade, Customize home, the Usage card API-call toggle and limits. Get started marks are kept per browser (localStorage), not per user on the server. The Devices table shows Added (created time) because DeviceInfo has no last-activity field.', 'ui/src/app/tvt/home/'],
  ['tvt_m8_api_identifiers', 'low', 'Upstream names that are identifiers, not branding, remain in API responses: org.thingsboard.* Java class names (rule-node clazz), the service types TB-CORE, TB-RULE-ENGINE and TB-TRANSPORT, the SCADA XML namespace and upstream source links in the code-editor completions (widget and script editors). Renaming them would break the API and stored rule chains.', 'tests/e2e/specs/m8-brand-runtime.spec.ts (excluded explicitly); tools/brand-check/allowlist.txt'],
  ['tvt_m8_datepicker_locale', 'low', 'The Material date picker keeps MAT_DATE_LOCALE en-GB; dates and numbers in tables, cards and pipes follow the UI language (Tamil month and day names, Western digits).', 'ui/src/app/tvt/i18n/tvt-locale.ts'],
  ['tvt_m8_gateway_sync_off', 'medium', 'CE downloads the gateway widgets, the gateway extension module and the gateways dashboard from the upstream GitHub repository at start and every 24 h (DashboardSyncService), replacing the local copies and bringing back the upstream product name. Tanuvintech turns it off by default; gateway widget updates now come with Tanuvintech releases. Turning it on (TB_GATEWAY_DASHBOARD_SYNC_ENABLED=true) restores upstream texts.', 'backend/application/src/main/resources/thingsboard.yml; tests/e2e/specs/m8-brand-runtime.spec.ts'],
  ['tvt_m8_existing_db_text', 'low', 'Databases created before M8 keep the old product name in data they already hold (system widget descriptions, the stored mail sender name) until the system widgets are reloaded (upgrade) or the owner edits them. New installs get the Tanuvintech text.', 'OPERATIONS.md (upgrade); CHANGELOG M8'],
  // Found in M9 (designed, not observed).
  ['tvt_m9_cagg_not_queried', 'medium', 'The hourly and daily continuous aggregates were built but never read. RESOLVED in M10: charts and aggregated queries read ts_kv_1h / ts_kv_1d for the part of the range older than the raw retention (TVT_TS_AGGREGATES_READ=expired, the default), and optionally for every range of 7 days or more (long-range). Deleting telemetry also deletes its aggregate rows. Limits: numeric keys only, buckets of one hour or more, no raw (NONE) values past the raw retention.', CHART_IT + '; OPERATIONS.md §6.1; deploy/server/sql/tvt-timescale-policies.sql; backend/application/src/test/java/org/tanuvintech/server/it/TvtTimescalePoliciesIT.java'],
  // Found in M10 (designed, not observed).
  ['tvt_m10_aggregates_mode', 'low', 'TVT_TS_AGGREGATES_READ=expired keeps every chart inside the raw retention exact. long-range is faster for week-to-year charts but shows data that arrives more than 3 days late only after the aggregates are refreshed by hand, so it is not the default. Owner decision per installation.', 'OPERATIONS.md section 6.1; ' + CHART_IT + '#longRangeModeMatchesTheRawRowsAndOffNeverUsesTheAggregates'],
  ['tvt_m10_tests_used_sql_dao', 'low', 'The integration tests before M10 ran the plain PostgreSQL time-series DAO (database.ts.type=sql), not the TimescaleDB DAO of production. TvtChartAggregatesIT now covers save, latest, history, aggregation and delete on the production DAO; the E2E flows and the load test always used it.', CHART_IT],
  ['tvt_m10_help_url', 'low', 'The default help base URL pointed at the upstream GitHub repository and the IoT Hub address at the upstream service, although the help pages ship with the UI. RESOLVED in M10: /assets and an address that never resolves.', 'backend/application/src/main/resources/thingsboard.yml; ' + M10_IT + '#systemAdministratorManagesTenantsAndProfiles'],
  ['tvt_m10_vc_and_2fa_leftovers', 'low', 'Screens still offered two OUT features: a Version control tab in every entity drawer plus buttons in the dashboard and rule-chain editors (D9), and the SMS, email and backup-code providers on the 2FA page, which the server refuses (D5). RESOLVED in M10: removed from the UI.', 'ui/src/app/tvt/features.ts; ' + M10_E2E],
  ['tvt_m10_attribute_subscribe_gap', 'low', 'The server acknowledges an MQTT subscription to v1/devices/me/attributes before the device actor has registered it (CE design, R), so a shared-attribute change saved within that moment (usually milliseconds) is not pushed. Devices should subscribe first and then request the attributes once. Found by a failed run of TvtDeviceApiIT.', 'DEVICE_API.md section 4; ' + DEV_IT + '#mqttAttributesRequestResponseAndSharedUpdates'],
  ['tvt_m10_goto_search', 'low', 'The reference has a global command palette in the top bar (N45). CE 4.3 has none. DEFERRED in M10: owner decision.', 'LEDGER N45 (Deferred)'],
  ['tvt_m9_transport_ip_limits_off', 'low', 'CE\'s per-IP transport block (TB_TRANSPORT_IP_RATE_LIMITS_ENABLED) stays off: device tokens are 24 random characters, so guessing is impractical, and devices behind one NAT address would block each other. Device floods are limited per device and per tenant instead (TVT_RATE_DEVICE_*).', 'SECURITY.md §5a'],
  ['tvt_m9_container_readonly_partial', 'low', 'Only tvt-server and Prometheus run with a read-only root filesystem. postgres, nginx, backup, certbot and Grafana write their configuration or state into the image at start; making them read-only needs extra tmpfs or volume mounts per image. All services drop every capability they do not need and run with no-new-privileges.', 'SECURITY.md §5c; deploy/docker-compose.prod.yml; tests/deploy/smoke-tls.sh'],
  ['tvt_m9_sysadmin_audit_no_ui', 'low', 'System settings changes (general, security, JWT, 2FA, refused mail saves) are audited under the system tenant. CE has no audit page for the system administrator, so these entries are only visible with SQL (SECURITY.md §6).', 'SECURITY.md §6; ' + OPS_IT + '#settingsChangesAreAuditedWithSecretsMasked'],
  ['tvt_m9_metrics_token', 'low', 'The metrics endpoint uses one static bearer token (TVT_METRICS_TOKEN, at least 32 characters) shared by tvt-server and Prometheus. Rotating it means changing deploy/.env and restarting both. nginx never exposes /actuator.', 'SECURITY.md §5b; ' + OPS_IT + '#prometheusEndpointNeedsTheTokenAndCarriesTheKeyGauges'],
  ['tvt_m9_csp_https_sources', 'low', 'The production CSP allows any HTTPS host for images (img-src https:) and any HTTPS or WSS host for requests (connect-src), which the ZAP baseline reports as a medium wildcard. Map widgets load tiles and styles from hosts the dashboard author chooses, and widgets may call external APIs. Accepted; a deployment with a fixed tile host could narrow it.', 'SECURITY.md §8.1; deploy/nginx/snippets/tvt-security-headers.conf'],
  ['tvt_m9_spring_cves', 'medium', 'Spring Framework 6.2.19 has CVE-2026-47884, CVE-2026-47890 and CVE-2026-47892 (rated critical by Trivy). The fix is only in 7.0.9, which needs Spring Boot 4 and does not fit CE 4.3.1.9. Not reachable: the server source uses no XsltView, no server-sent events with view fragments and no WebFlux functional endpoints. Check again when those are added or when CE moves to Spring 7.', 'SECURITY.md §8.2'],
  ['tvt_m9_image_cves', 'low', 'High and critical findings left in pinned upstream images after the M9 updates: the Go standard library in gosu (postgres and backup), busybox (postgres, Grafana), OpenSSL, tempo and openfga (Grafana, optional, loopback only) and the setuptools copy inside pip (certbot). None is reachable from outside. Re-scan and raise the pins at each release.', 'SECURITY.md §8.2'],
  ['tvt_m9_hugerte_dompurify', 'low', 'The HugeRTE editor bundles DOMPurify 3.4.14, affected by CVE-2026-144292 only with SAFE_FOR_TEMPLATES, which neither HugeRTE nor the shipped bundle sets. Update HugeRTE when a release carries a newer copy. A lockfile scan does not see this copy.', 'SECURITY.md §8.2'],
];

// Done when no row in scope is left without a test or a reason.
const open = rows.filter(r => r.scope !== 'OUT' && !r.status);
if (open.length) throw new Error('open rows without a test or a reason: ' + open.map(r => r.id + ' ' + r.item).join(', '));
const missing = rows.filter(r => /^closed/.test(r.status || '')).flatMap(r => (r.evidence.match(/(backend|tests|ui)\/[\w/.-]+\.(java|ts|mjs)/g) || []))
  .filter(f => !fs.existsSync(path.join(root, f)));
if (missing.length) throw new Error('linked tests that do not exist: ' + [...new Set(missing)].join(', '));
for (const r of rows) if (r.scope === 'OUT' && !r.status) r.status = 'out of scope';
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
L.push('Scope follows the owner\'s decisions D1-D15 in ARCHITECTURE.md:');
L.push('');
L.push('- **IN**: in scope');
L.push('- **OUT**: not built');
L.push('- **DECIDE**: owner decision needed (listed under Deferred)');
L.push('');
L.push('## Status');
L.push('');
L.push('- **closed (M<N>)**: built, with the test named in the Evidence column.');
L.push('- **deferred (M10)**: in scope or undecided, not built; the reason is in the Note and under Deferred.');
L.push('- **out of scope**: not built, by an owner decision or because the CE 4.3 base has no such feature.');
L.push('');
L.push('M10 closed the ledger: the generator stops if a row in scope has neither a test nor a reason, or if a linked test file does not exist.');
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
L.push(`| Closed (with a test) | ${rows.filter(r => /^closed/.test(r.status)).length} |`);
L.push(`| Deferred (owner decides) | ${rows.filter(r => r.deferred).length} |`);
L.push(`| Open without a test or a reason | ${open.length} |`);
L.push(`| Observed (O) | ${cnt('prov', 'O')} |`);
L.push(`| Static only (S) | ${cnt('prov', 'S')} |`);
L.push(`| Designed / reference (D, R/D, O+D) | ${rows.length - cnt('prov', 'O') - cnt('prov', 'S')} |`);
L.push(`| Static-only endpoints left out as OUT, summarised in API-COVERAGE.md | ${outStatic} |`);
L.push('');
L.push('## Deferred: owner decisions');
L.push('');
L.push('| ID | Item | Reason and what covers it today |');
L.push('|---|---|---|');
for (const r of rows.filter(r => r.deferred)) L.push(`| ${r.id} | ${r.item} | ${r.deferred} |`);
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
  for (const r of rows.filter(r => r.cat === cat)) L.push(`| ${r.id} | ${r.item.replace(/\|/g, '\\|')} | ${r.prov} | ${r.scope} | ${r.status} | ${r.evidence} | ${r.note} |`);
  L.push('');
}
fs.writeFileSync(path.join(root, 'docs/LEDGER.md'), L.join('\n'));
console.log('obligations', rows.length, 'IN', cnt('scope', 'IN'), 'DECIDE', cnt('scope', 'DECIDE'), 'OUT', cnt('scope', 'OUT'),
  'closed', rows.filter(r => /^closed/.test(r.status)).length, 'deferred', rows.filter(r => r.deferred).length);
