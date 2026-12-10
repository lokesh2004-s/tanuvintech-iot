# Feature flow traces (Phase 1)

These are the 8 flows from the brief, traced from runtime evidence in the owner's own tenant.

## Tags

- **O**: observed.
- **S**: static string in the UI bundle only.
- **R**: from the Apache-2.0 CE reference.
- **D**: designed for Tanuvintech.

## Screen and source references

- Screen ids (N-numbers) are in [NAVIGATION.md](NAVIGATION.md).
- Endpoint details are in [../openapi.yaml](../openapi.yaml).
- The WebSocket protocol is in [../WEBSOCKET.md](../WEBSOCKET.md).

## Method note

REA's `trace_application_feature` needs a local JavaScript application graph, which would mean saving the vendor's scripts to disk. I didn't build one. These traces come from controlled browser replays (bundles 03–13) plus the static bundle scan (bundle 14).

## Summary

| # | Flow | Status | Coverage |
|---|---|---|---|
| F1 | Device provisioning + credentials | **O** | Full create path; credentials read path |
| F2 | MQTT/HTTP telemetry → charts | **D** | Not observed (no telemetry sent); open unknown |
| F3 | Rule chain → alarm → notification | Partial **O**, mostly **D** | Editor and empty lists observed; runtime path designed and tested in M6, not observed on the reference |
| F4 | Calculated field | **O** | Create path observed |
| F5 | Dashboard build + public share | Build **O**, share **D** | Share is an open unknown |
| F6 | Customer + user with roles | **O** | Create path observed; roles page only |
| F7 | Integration + converter | Screens **O**, API **S** | PE feature; not exercised |
| F8 | White-label login page | Screens **O**, API **S** | Login page never shown (already signed in) |

## F1. Device provisioning + credentials (O)

**Steps:**

1. Device profiles (N11) → "Add device profile" opens a 3-step wizard (Device profile → Transport configuration → Alarm rules), moved through with "Next: …" buttons. Saved with `POST /api/deviceProfile`.
2. Devices (N8) → Add → menu (Add new device / Add emulator / Import / Add from IoT Hub).
3. The Add new device dialog has Name, Label, Device profile and Is gateway, plus Credentials and "Owner and groups" steps.
   - Saving uses `POST /api/device-with-credentials` when the Credentials step was visited, otherwise `POST /api/device`.
4. Saving opens a "Device created. Let's check connectivity!" dialog.
   - It shows the access token and ready-made connection commands.
   - Backing calls: `GET /api/device-connectivity/{id}` and `GET /api/device/{id}/credentials`.
5. Device drawer → "Manage credentials", "Check connectivity", "Copy access token".

**WebSocket:** `ENTITY_DATA` and `ENTITY_COUNT` refresh the device list and Home counters.

**Gaps:**

- Device provisioning by profile key/secret (the "Device provisioning" profile tab): the screen was observed, the protocol is **D**.
- X.509 credentials: **D**.

## F2. Telemetry over MQTT/HTTP → storage → live charts (D)

**Observed so far:**

- Every telemetry tab shows "No telemetry found".
- The `ENTITY_DATA` WebSocket update shape is captured: `latest.TIME_SERIES.<key> = {ts, value}`.
- Device state was "Inactive" throughout.

**Design (see DEVICE_API.md in Phase 2):**

- **MQTT:** `v1/devices/me/telemetry` and `v1/devices/me/attributes` (R). The device's access token is the MQTT username.
- **HTTP:** `POST /api/v1/{token}/telemetry` (R).
- **Pipeline:** ingest → rule engine (Input node, "save time series") → TimescaleDB → WebSocket fan-out by entity id.

Open unknown: `unk_f1ac963e…`. Since M5 the whole path is built and tested, but it is still not observed on the
reference: ingest (M4), then the live chart over WebSocket (F5 E2E), with latency in OPERATIONS.md "Live update
latency".

## F3. Rule chain → alarm → notification (partial O)

**Observed (O):**

- Rule chains list (N22) → create via `POST /api/ruleChain`.
- The editor `/ruleChains/{id}` loads `GET /api/ruleChain/{id}`, `GET /api/ruleChain/{id}/metadata` and `GET /api/components`. It shows the node palette (NAVIGATION.md § Editors). The only node on the canvas is Input.
- Alarm rules exist as a separate feature. The observed API reads are `GET /api/alarm/rules` and `GET /api/alarm/rules/{entityType}/{id}`. The editor is mapped, but the save request was not observed (`unk_e36394a4…`).
- Alarm lists: `GET /api/v2/alarms` and `GET /api/v2/alarm/{entityType}/{id}`. Over the WebSocket, `ALARM_DATA` and `ALARM_COUNT`.
- Notifications: the bell uses `NOTIFICATIONS` / `NOTIFICATIONS_COUNT` over the WebSocket and `GET /api/notifications`.

**Static only (S):**

- `/api/alarm`, `/api/alarmsQuery/find`
- `/api/notification/{rule,target,template,request,settings}`

**Not observed:** an alarm actually being raised, its lifecycle (active/cleared, acknowledged), and notification delivery. Open unknown: `unk_9f008e6a…`.

**Since M6: designed and tested in Tanuvintech, not observed on the reference (D).** The runtime path is built from
the CE 4.3 alarm and notification engines (R) and tested end to end; the reference's own behaviour is still unseen.

1. A device posts `{"temperature": 36.6}` (HTTP device API or MQTT; the F3 E2E uses the HTTP API like the simulator).
2. Root rule chain: *Save Timeseries* → TBEL script filter `temperature > 30` → *create alarm* "High Temperature"
   (CRITICAL). A reading at or under 30 → TBEL filter → *clear alarm* (docs/RULE_NODES.md "Threshold alarm").
3. The alarm appears on the Alarms page (`GET /api/v2/alarms`) and in `ALARM_COUNT` / `ALARM_DATA` over the WebSocket.
4. A notification rule (trigger *Alarm*, notify on created and cleared) → target *tenant administrators* → template
   with WEB and EMAIL. The bell gets the notification over `NOTIFICATIONS` / `NOTIFICATIONS_COUNT`; mark-as-read is
   `MARK_NOTIFICATIONS_AS_READ` or `PUT /api/notification/{id}/read`.
5. The email goes through the mail server from `TVT_MAIL_*` (OPERATIONS.md "Outgoing mail"); tests catch it in
   Mailpit.
6. Clearing: the cleared alarm sends a second notification and email.

Tests: `TvtNotificationsIT.f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears`, `TvtAlarmLifecycleIT`,
`TvtAlarmNotificationIsolationIT` (other tenant and other customer), `tests/e2e/specs/f3-alarm-notification.spec.ts`.

### Alarm rules (M7: screens O, save request D)

Observed: the Alarm rules tab (`/alarms/alarm-rules`), the per-entity Alarm rules tabs, the reads `GET /api/alarm/rules`
and `GET /api/alarm/rules/{entityType}/{id}`, and the editor labels (NAVIGATION.md "Alarm rule dialog"). The save request
was not observed (`unk_e36394a4…`).

**Built in M7 from the CE 4.3 reference (R); the save request is designed and tested, not observed (D):**

1. Alarms → Alarm rules → Add → "Create new alarm rule". The dialog has Alarm type (the rule name is the alarm type),
   the entity (Device, Asset, Customer, Device profile or Asset profile), Arguments (the calculated-field argument
   pop-up; rolling arguments are not allowed), Trigger conditions (one per severity), an optional Clear condition, and
   Advanced settings (propagation).
2. Each condition opens the condition editor: mode Simple (argument filters with And/Or and a preview) or Script (TBEL,
   with *Test script* → `POST /api/alarm/rule/testScript`); condition type Simple, Duration or Repeating; schedule
   "Active all the time", specific times or custom. The argument-filter editor picks the argument, the value type and
   one or more predicates with a static value or another argument.
3. Saved with `POST /api/alarm/rule` (LEDGER `unk_e36394a4…` has the body). The rule is a calculated field of type ALARM.
4. At runtime the CE engine evaluates the rule on every new argument value. A matching trigger raises or updates the
   alarm (severity follows the highest matching trigger); the clear condition clears it. Alarms go through the M6 alarm
   service, so the lifecycle, the Alarms page, `ALARM_COUNT` / `ALARM_DATA` and notification rules with the *Alarm*
   trigger (bell + email) work as in F3 above.

Where the CE dialog differs from the reference: `tvt_m7_dialogs_vs_reference` (entity picker, Add from IoT Hub hidden).
The device-profile create wizard keeps its three CE steps (`tvt_m3_device_profile_wizard_steps`).

Tests: `TvtAlarmRulesIT` (raise, severity change, clear, repeating count, schedule, TBEL condition on a device profile,
invalid bodies, bell + email, cross-tenant and customer probes), `tests/e2e/specs/alarm-rule.spec.ts` (rule built in the
editor → simulator telemetry → alarm → bell + email → clear).

## F4. Calculated field (O)

1. Calculated fields (N21) → Add → "Create new calculated field".
2. The dialog has Title, Entity type, Device profile and Type.
   - Arguments use an argument pop-up: Current entity, Latest telemetry, key, name, default.
   - Then the expression, the output (type, key, decimals), "Use latest timestamp", and a processing strategy (Process right away / via Rule Chains).
3. While you pick a key, the dialog calls `POST /api/entitiesQuery/find/keys`.
4. Saved with `POST /api/calculatedField`. Body shape: `{entityId, name, type, debugSettings, configuration:{arguments:{<name>:{…}}, expression, output:{name,type,decimalsByDefault,strategy}, useLatestTs, type}}`.
5. The per-entity tab reads `GET /api/{entityType}/{id}/calculatedFields`.

**Gap:** evaluating the expression at runtime, with no telemetry, is **D**.

**Built in M7 from the CE 4.3 engine and dialog (R); runtime designed and tested, not observed (D):**

- The page, dialog and argument pop-up are the CE 4.3 components; the steps above work as observed. Differences from
  the reference: the entity is picked with one entity selector (entity type, then the entity) instead of Entity type +
  Device profile; the Type list offers Simple and Script (TBEL) only (`tvt_m7_cf_types`); "Add from IoT Hub" is hidden
  (IoT Hub OUT). See `tvt_m7_dialogs_vs_reference`.
- Arguments: attribute (server, client or shared scope), latest telemetry, and rolling time series (Script only: a time
  window and a point limit), from the current entity or another entity of the same tenant.
- Output to time series or attributes, with decimals. Processing strategy: "Process right away" saves the result
  directly; "via Rule Chains" sends it through the root rule chain.
- Script fields run in TBEL with the M6 limits (`TVT_SCRIPT_TIMEOUT_MS`, `TVT_SCRIPT_MAX_MEMORY_MB`); a runaway script
  writes nothing and other fields keep working.

Tests: `TvtCalculatedFieldsIT` (Simple and Script, attribute / latest / rolling arguments, time-series and attribute
output, device-profile fields, TBEL limits, refused types, cross-tenant and customer probes),
`tests/e2e/specs/f4-calculated-field.spec.ts` (created from the page, simulator telemetry → computed value on the
device's Latest telemetry tab).

## F5. Dashboard build + public share (build O, share D)

1. Dashboards (N4) → Add → create / import / AI.
2. Saved with `POST /api/dashboard?entityGroupIds=…`, which navigates to `/dashboards/all/{id}`.
3. An empty dashboard opens in edit mode: Layouts, States, Add widget, Save/Cancel.
   - "Add new widget" opens a picker with 31 system bundles (`GET /api/widgetsBundles`).
   - Opening a dashboard calls `GET /api/dashboard/{id}` and `GET /api/user/dashboards/{id}/VISIT` (recent-dashboards tracking).
4. **Not observed:** adding a widget, saving the layout, and the public share action and link. Open unknown: `unk_edb4f1ce…`.

**Built in M5 (D for the share, never observed):**

- Dashboards, the editor and the widget library are the CE 4.3 ones. The installed bundles are the in-scope set in
  [WIDGETS.md](../WIDGETS.md). The fork has no entity groups (D11), so the save is `POST /api/dashboard` without
  `entityGroupIds`, and the route is `/dashboards/{id}`.
- Share: Dashboards list → "Make public" assigns the dashboard to the tenant's public customer and shows the link
  `/dashboard/{id}?publicId={publicCustomerId}`. The devices the dashboard shows are made public the same way. An
  anonymous viewer signs in with `POST /api/auth/login/public`, gets a read-only session with its own rate limits, and
  sees live updates over `/api/ws` ([SECURITY.md §4b](../SECURITY.md)).
- E2E: `tests/e2e/specs/f5-dashboard-share.spec.ts`. Simulator telemetry feeds a live time-series chart. The
  dashboard is saved, made public, and opened anonymously in a fresh browser context: live points arrive, and writes
  answer 403.

## F6. Customer + user with roles (O)

1. Customers (N16) → Add. The dialog has Title, address fields, Phone, Email, Allow white labeling, Home dashboard and Description, plus an "Owner and groups" tab. Saved with `POST /api/customer`.
2. Users (N17) → Add. The dialog has Email, First/Last name, Description, Customer, and authority (Customer user), plus "Owner and groups".
   - Saved with `POST /api/user?sendActivationMail=false&entityGroupIds=…`.
   - Saving then shows a "User activation link" dialog (`GET /api/user/{id}/activationLinkInfo`).
3. The customer drawer has Manage users / devices / assets / dashboards / … and a Hierarchy tab. The user drawer has Login as Customer User and an API keys tab.
4. Roles (N18): the page was observed. Role CRUD is **S** (`/api/role`, `/api/groupPermission`). This is PE RBAC and out of scope by default.

## F7. Integration + converter (screens O, API S)

- The Integrations (N19) and Data converters (N20) pages were observed, with empty lists.
- Static paths only: `/api/integration`, `/api/integration/check`, `/api/converter`, `/api/integrations/converters/info`.
- This is a PE feature and was not exercised. It's proposed out of scope (API-COVERAGE.md). If it's kept in scope, an HTTP-webhook integration with a JavaScript uplink converter would be the minimal design (**D**).

## F8. White-label login page (screens O, API S)

- White labeling (N23) lands on `/white-labeling/whiteLabel`. The observed read is `GET /api/whiteLabel/whiteLabelParams`.
- Static paths only: `/api/noauth/whiteLabel/loginWhiteLabelParams`, `/api/whiteLabel/{login,current,preview}WhiteLabelParams`, `/api/whiteLabel/mailTemplates`.
- The login page itself was never shown, because you were already signed in.

**Tanuvintech design (D):** branding (name, logo, colours, favicon) is fixed at build time to "Tanuvintech" and configured by environment. Runtime white-labeling per tenant or customer is out of scope unless approved.
