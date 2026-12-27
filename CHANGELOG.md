# Changelog

All notable changes to the Tanuvintech IoT Platform. One entry per milestone (docs/ARCHITECTURE.md §11).

## New design for every page (2026-12-26)

### Changed

- Navigation: a navy bar on top instead of the CE side menu. The pages are sorted into areas (Home, Monitor, Equipment,
  People, Automation, Manage), each opening a drop-down; phones have them in a drawer. Pages and rights are the same.
  Notifications and account sit in the same bar.
- Lists of devices, customers, dashboards and so on are shown as cards. A button switches to the table; the browser
  remembers the choice. Logs, alarms and other lists without a details view stay tables.
- Details open over the whole page with their tabs as a list on the left. Add forms open as a sheet on the right.
  Input fields are white boxes with a line around them.
- Sign-in pages show an illustration beside the form (above it on phones).
- The page is white; tables and lists are one card with a line between the rows. Dialogs and details have a light header without a colour bar.
- The system administrator has an own Home page too (docs/HOME.md): server load, what is on the server, messages of the
  last 30 days, newest tenants, optional features.

### Fixed

- In Tamil some labels (device filter, items per page) could stay English on the first page opened.

### Removed

- The CE side-menu components and the three CE home dashboards (JSON). With the system administrator's dashboard went its
  upstream parts: the release and Community Grant card, the list of paid functions, the documentation links and the QR code
  of the upstream mobile app. A home dashboard chosen in Settings still replaces the Home page.

## Own Home page, no Cloud-style API paths (2026-12-24)

### Changed

- The Home page is a new design, the attention board (docs/HOME.md): one queue of alarms and devices that send no data,
  a setup path and your screens. It replaces the card page of M8, whose layout followed the reference tenant.
- The UI is in English until a user chooses another language in the profile. It used to follow the browser's language.

### Fixed

- The Add device and Add dashboard buttons of Home opened a page with the error "Invalid UUID string: all". They now open
  the add dialog.

### Removed

- Seven API aliases that copied paths of the reference: `/api/deviceInfos/all`, `/api/assetInfos/all`,
  `/api/customerInfos/all`, `/api/userInfos/all`, `/api/dashboards/all`, `/api/customer/info/{id}` and
  `/api/user/info/{id}`. Nothing in the UI or the mobile app used them. Use `/api/tenant/deviceInfos`,
  `/api/tenant/assetInfos`, `/api/customers`, `/api/users`, `/api/tenant/dashboards`, `/api/customer/{id}` and
  `/api/user/{id}`.

## Upstream name and logo in pictures (2026-12-13)

### Fixed

- Every picture that ships (widget and bundle previews, UI assets, SCADA symbols) was looked at by eye. Eight showed the
  upstream name, logo or a link and were replaced: the previews of the Gateway widgets and HTML widgets bundles and of the
  Markdown/HTML card, RPC debug terminal, RPC remote shell and Mobile app QR code widgets, the logo in the default content
  of the HTML value card, and the picture of the community-grant dialog (switched off, but the file shipped).
- `tb-brand-check` now finds these pictures by hash, also inside base64, and the name in embedded SVG text. It cannot read
  text in the pixels of a new picture: look at those by eye.

A stack installed before this change keeps the old pictures in its database, because system widgets are only loaded at the
first start. To replace them, sign in as the system administrator and upload the new pictures over the old ones (Resources,
Images), and correct the HTML value card in the widget editor. Dashboards that already use the card keep their own copy.

## Phase 4 fixes — V4, V6 to V13 of docs/VERIFICATION.md (2026-12-13)

### Security

- A used refresh token is always refused (V4). Within 10 s it used to be accepted, which started a second session. The
  tabs of a browser now take turns, so refreshing at the same moment does not sign anyone out.
- A login to a locked account answers 429 with `Retry-After`, as SECURITY.md says, no longer 401 (V9), and the login
  page shows the reason.
- A WebSocket that does not authenticate within 10 s is closed with 1008 (V11).

### Fixed

- A Windows clone with `core.autocrlf=true` starts: `.gitattributes` keeps LF in the files the containers use (V6).
- The widget picker no longer offers the IoT Hub (V7).
- The upstream name is gone from `/api/system/info` and the public API documentation, whose group is now
  `tanuvintech` (V8). Schemas were renamed with it (`ThingsboardErrorResponse` is `TanuvintechErrorResponse`): the API
  did not change, but a client generated from the document gets new class names. New tenants get no Edge notification
  rules.
- No console error on the login page, "0 of 0" under an empty table, and the alarm and inactive-device numbers on Home
  follow changes within about 10 s (V12).
- Documents: RPC status codes in DEVICE_API.md (V10), counts and test references (V13), what happens to stored API keys
  (OPERATIONS.md §7.1), and the README gaps the verification found.

## Phase 4 fixes — V1, V2, V3, V5 of docs/VERIFICATION.md (2026-12-13)

### Security

- Activation, password-reset and login links are built from `TVT_BASE_URL`, no longer from the `Host` header, which let
  anyone have a valid reset link to their own site mailed to a user (V1). Both compose files set the variable. The links
  now also keep the port (V5). Set it yourself if a local stack is opened from another machine.
- API keys are gone, as SECURITY.md already said (V2): CE's endpoints, the `ApiKey` sign-in, the card on the Security
  page and the tab in the user drawer. Keys created with an older build stop working.

### Fixed

- The Tanuvintech integration tests and CI run from a clean clone (V3): they no longer need LwM2M keystores that are not
  in the repository. CE's own certificate and LwM2M tests still do (docs/VERIFICATION.md lists them).

## M10 — Ledger closure, performance re-run, complete documentation (2026-12-12)

The last build milestone. The owner's Phase 4 verification follows.

### Ledger

- Every row in [docs/LEDGER.md](docs/LEDGER.md) now has a test or a recorded reason: 186 closed, 4 deferred for the
  owner, 51 out of scope (of 241). `gen-ledger.js` stops if a row in scope has neither, or if a linked test file does
  not exist; CI runs it.
- 41 rows closed in M10, by two new suites: `TvtLedgerClosureIT` (dashboards list and visits, events, user settings,
  entity views, images, resources, tenants and tenant profiles, widget types) and
  `tests/e2e/specs/m10-screens.spec.ts` (Gateways, Assets, Asset profiles, Entity views, Images, Scripts, Files,
  Two-factor authentication, Settings, User menu, and every tab of the device, asset, customer and user drawers).
- **Deferred, owner decides:** a tenant-wide Users page (L017), a global "Go to..." search (L045), the GPIO widgets
  (L223, one setting turns them on) and a Files widget bundle (L226).
- Five rows moved from IN to OUT with the reason in the row: PE permissions (D11), two white-label endpoints (D10) and
  two endpoints that exist only in 4.4 and have a CE 4.3 equivalent.

### Added

- Charts over more than the raw retention (365 days) now show data: aggregated queries read the hourly and daily
  continuous aggregates for the expired part (`TVT_TS_AGGREGATES_READ=expired`, the default; `long-range` and `off`
  are the alternatives, OPERATIONS.md §6.1). Deleting telemetry also deletes its aggregate rows. Resolves
  `tvt_m9_cagg_not_queried`. Tested on the production time-series DAO in `TvtChartAggregatesIT`.
- `GET /api/dashboards/all`, like the other `/all` list endpoints.
- `docs/openapi.yaml` marks the 14 operations that were seen on the reference but are not served here
  (`x-tvt-served: false` with the reason); the cross-tenant suite checks the marks against the server.
- `tools/docs-check`: fails if a document names a file, heading, variable or test that does not exist, or if a
  variable in `deploy/.env.example` is not documented. Runs in CI.
- `TVT_DEV_IMAGE_TAG`, so that a second local stack does not replace the images of the first.

### Fixed

- The help base URL and the IoT Hub address pointed at upstream servers by default; help now comes from the UI itself.
- Out-of-scope features that were still offered: the Version control tab in every entity drawer and its buttons in the
  dashboard and rule-chain editors (D9), and the SMS, email and backup-code providers on the two-factor page, which
  the server refuses (D5).
- OPERATIONS.md told the operator to refresh the aggregates without limits, which could have emptied the only copy of
  data older than the raw retention. It now gives a bounded window.
- `TvtDeviceApiIT` failed now and then: the server acknowledges an MQTT attribute subscription just before it is
  active. The test now allows for it and DEVICE_API.md tells devices to subscribe first and then request once
  (`tvt_m10_attribute_subscribe_gap`).
- The server could only be built inside a git checkout, so an unpacked release did not build. Found by the fresh-install
  check.
- README told local developers to copy the production `.env.example`, which put the stack on port 80 instead of 8080 and
  sent mail to a placeholder server instead of Mailpit. Found by the fresh-install check; the local stack needs one line.
- The load-test drivers could not start next to a running local stack (Mailpit port).

### Performance re-run

The M4 profile with the full, uninterrupted hour at 100 msg/s, after a first run with 20 minutes. Nothing failed in either,
no 429, no stall. Numbers and limits: OPERATIONS.md §9.5 and §10.

| p99 | M4 / M5 | M10, 20-minute run | M10, full hour |
|---|---|---|---|
| Ingest to storage, steady 100 msg/s | 207 ms | 192 ms | 211 ms |
| Ingest to storage, burst 500 msg/s for 5 minutes | 1,030 ms | 335 ms | 1,203 ms |
| Ingest to WebSocket, burst 500 msg/s (target under 2 s) | 509 ms | 591 ms | 718 ms |

### Verification

- Backend: 72 unit tests and 113 integration tests in 18 suites. E2E: 40 tests. Simulator, brand-check and locale tests.
- Restore, TLS smoke and TimescaleDB upgrade tests. The last one could fail when the database ran a compression job at
  the same moment as the test; the test now retries.
- License headers, brand check (UI and sources), Tamil missing-key check, docs-check, gitleaks over the full history, and
  the ZAP baseline (same result as M9).
- Fresh-install check: the files of this commit exported to an empty folder, server and UI built there as README says,
  `docker compose up --build`, F1 to F6 walked (15 E2E tests plus telemetry over MQTT), then removed. It used other host
  ports and the Maven and Yarn caches of this PC. It found the two install problems under "Fixed".
- Not run: a production host, a signed-in active security scan, a new Trivy scan (no
  dependency changed).

## M9 — Operations and security hardening (2026-12-12)

**Upgrade step for every existing stack (also local ones):** the TimescaleDB image moves from 2.22.1 to 2.32.3. Run
`ALTER EXTENSION timescaledb UPDATE` once (OPERATIONS.md §7.2). Until then new dumps do not restore with the new image.

### Retention, compression and aggregates

- Verified on TimescaleDB 2.32.3 with backdated data and jobs run by hand: raw `ts_kv` chunks compress after 7 days
  and drop after 365 days (unchanged defaults). `TVT_TS_COMPRESS_AFTER_DAYS=2` is a tested option; the default
  stays 7 (`tvt_m4_sizing_revised`).
- New continuous aggregates `ts_kv_1h` and `ts_kv_1d` (hierarchical; avg, min, max, sum, count of numeric values),
  with refresh policies, compression after 7 days and retention of 730 days (`TVT_TS_CAGGS`,
  `TVT_TS_CAGG_RETENTION_DAYS`). They outlive the raw data. Bug found and fixed while testing: aggregate compression
  and retention jobs need an integer-now function on the materialization hypertable. The CE charts do not read the
  aggregates yet (`tvt_m9_cagg_not_queried`).
- `TVT_INSTALL_ONLY=true` installs the schema and policies and exits (used by the restore test).

### Backups

- `tests/deploy/restore-test.sh` re-run on the current schema: install from the current images, aggregates, all
  policy jobs on backdated data, dump → new server and same server, PITR to a timestamp.
- Separate backup volume and off-site copy documented (OPERATIONS.md §4.4). New `deploy/scripts/offsite-sync.sh`
  (rsync to `TVT_OFFSITE_RSYNC_TARGET`, `--check` alarms on a stale copy), tested against a local target. The owner
  still picks the volume and the target (`tvt_m1_backup_disk`).

### Metrics

- `/actuator/prometheus` (only this endpoint), protected by `TVT_METRICS_TOKEN` (404 without a token, 401 without
  the right bearer token, never through nginx). Gauges: ingest rate (`tvt_usage_total`), queue depth and
  back-pressure, WebSocket sessions and subscriptions, Hikari pool, disk free, database and telemetry size.
- Optional compose profile `monitoring`: Prometheus and Grafana (loopback only, admin password required) with the
  *Tanuvintech overview* dashboard.
- The API usage page (N38) shows real numbers: usage reporting was already on; now covered by tests.

### Rate limits

- REST per tenant and per customer and device messages and data points per tenant and per device are set on the
  default tenant profile from `TVT_RATE_*` at start (`TVT_RATE_LIMITS_APPLY_ON_START=fill|force|off`; CE ships them
  empty). The HTTP device API answers 429 with `Retry-After` on a limit hit (CE: 500).
- Every limit (login, lockout, REST, device, back-pressure, public, WebSocket, metrics) and its variable is in one
  table in SECURITY.md §5a.

### Audit log

- Logs logins, failed logins, CRUD, RPC and credential changes (CE) plus system settings changes (general, security,
  JWT, 2FA, refused mail saves) with secrets masked. Notification rules, targets and templates are audited too.
- It cannot be switched off from the UI or the API; the deployment guard refuses to start with audit logging off or
  with an entity type not audited. Retention 365 days by default (`TVT_AUDIT_RETENTION_SECONDS`; CE kept it
  forever).

### Security review

- OWASP ZAP baseline against the local production stack, dependency audit and gitleaks: results and accepted risks
  in SECURITY.md §8. No high or critical finding is left without a fix or a recorded reason. The dependency audit uses Trivy instead of OWASP dependency-check, whose NVD download is not
  practical here.
- Updates: TimescaleDB 2.32.3 (PostgreSQL 16.16), nginx 1.30.9, OS packages at image build, cross-spawn 7.1.2,
  dompurify 3.5.1. Bug found and fixed while testing the upgrade: `restore-dump.sh` created the target database from
  `template1`, which keeps the old extension version after an image upgrade, so restores failed on upgraded servers.
  `backup-dump.sh` now warns when the extension update is missing.
- Containers: every service drops all capabilities except the few it needs and runs with `no-new-privileges`;
  `tvt-server` runs as uid 799 with a read-only root filesystem (`tvt_m9_container_readonly_partial`).

### Tests

- New: `TvtTimescalePoliciesIT`, `TvtOpsSecurityIT` (audit, settings audit, audit retention, REST and device limits,
  metrics, API usage), `TvtMetricsAccessFilterTest`, `TvtSettingsAuditTest`, `DeploymentGuardTest#auditLogCannotBeSwitchedOff`,
  E2E `tests/e2e/specs/m9-usage-audit.spec.ts`; `smoke-tls.sh` checks hardening and the monitoring profile;
  `tests/deploy/timescale-upgrade-test.sh` (2.22.1 volume to the current image).
- LEDGER: N33 Audit logs, N38 API usage, `GET /api/usage`, `GET /api/audit/logs/entity/{entityType}/{id}` and Audit
  log entry closed; new items `tvt_m9_cagg_not_queried`, `tvt_m9_transport_ip_limits_off`,
  `tvt_m9_container_readonly_partial`, `tvt_m9_sysadmin_audit_no_ui`, `tvt_m9_metrics_token`,
  `tvt_m9_csp_https_sources`, `tvt_m9_spring_cves`, `tvt_m9_image_cves`, `tvt_m9_hugerte_dompurify`.

## M8 — Tamil locale, branding pass 2, Home page (2026-12-11)

### Tamil (ta_IN)

- `ui/src/assets/locale/locale.constant-ta_IN.json`: Tamil for every in-scope en_US key (4,505 keys; scope in
  `ui/i18n/ta_IN.scope.json`, out-of-scope screens fall back to English). **Every string is a machine draft and not
  reviewed** (`tvt_m8_ta_review`): the review sheet is `docs/i18n/ta_IN-review.tsv` (all rows `machine-draft`) with
  the glossary and the review steps in `docs/i18n/ta_IN-review.md`.
- Language switch: *தமிழ் (இந்தியா)* in the profile's language list, stored per user (`additionalInfo.lang`), applied
  at sign-in. Dates and numbers follow the language (Angular `ta` locale and moment `ta`; Western digits kept);
  the date picker stays en-GB (`tvt_m8_datepicker_locale`).
- Missing-key check `tools/i18n/ta-in-check.mjs` (CI `ui` job): fails on any missing in-scope key and on placeholder,
  HTML-tag or ICU-plural differences; reports values identical to English. Report today: 0 missing, 0 errors.

### Branding pass 2

- Original Tanuvintech wordmark and icon (teal tile, white T, saffron signal dot; no upstream shapes) in
  `ui/src/assets/tvt/`: SVG logos for light and dark backgrounds, favicon ICO/SVG/PNG 16–512, apple-touch icon and
  web manifest (rendered by `tools/brand/render-icons.mjs`). Brand colours through `ui/src/scss/constants.scss`
  (teal `#0F5C63` primary, saffron `#E8833A` accent).
- Mail templates (activation, password reset, lockout, state changes and others), mail subjects and the default
  sender name say Tanuvintech; upstream image links removed. Backup-code print title, browser tab, nginx 404/50x pages
  (`deploy/nginx/errors/`, English and Tamil) and `/docs` show Tanuvintech. Swagger title, description and contact
  say Tanuvintech. Product name removed from user-visible server strings and system widget texts.
- The CE gateway dashboard sync is off by default (`TB_GATEWAY_DASHBOARD_SYNC_ENABLED=false`): it downloaded the
  gateway widgets and dashboard from the upstream repository every 24 h and replaced the local, rebranded copies.
  The gateway widgets now come from the shipped data (`tvt_m8_gateway_sync_off`). Rule-node help links point at
  the local `/docs` instead of the upstream site.
- Brand check: `tools/brand-check/tb-brand-check.mjs --sources` scans mail templates, server messages, system data,
  error pages and `/docs` (CI); `tests/e2e/specs/m8-brand-runtime.spec.ts` scans the running UI, API responses,
  emails (Mailpit) and error pages. API identifiers that stay are listed in `tvt_m8_api_identifiers`; databases
  created earlier keep stored texts until the system widgets are reloaded (`tvt_m8_existing_db_text`).

### Home page (N1)

- Tenant administrators and customer users get the Tanuvintech Home page when no home dashboard is configured:
  greeting and summary, Alarms, Dashboards (last viewed / starred), Devices (active / inactive filter and table),
  Activity (30 days), Get started (6 steps, detected from data or marked), Notifications, Quick links and Usage. Each
  card has loading, empty and error (with retry) states; long Tamil labels wrap instead of clipping. The system
  administrator keeps the CE home dashboard. Left out: `tvt_m8_home_skipped`.

### Tests

- Unit: `tools/i18n/ta-in-check.test.mjs`, `ui/src/app/tvt/i18n/tvt-locale-core.test.mjs` (locale switch),
  `ui/src/app/tvt/home/tvt-home-core.test.mjs`, `tools/brand-check/tb-brand-check.test.mjs` (sources mode).
- E2E: `tests/e2e/specs/m8-tamil.spec.ts` (Home cards in English, profile switch to Tamil persisted per user, Tamil
  walk of Home, Devices, Dashboards, Alarms, Rule chains, Calculated fields, the user menu and a dialog: no raw keys,
  no untranslated en_US strings, no clipped controls), `tests/e2e/specs/m8-brand-runtime.spec.ts`.
- LEDGER: N1 Home, `GET /api/dashboard/home`, `GET /api/user/dashboards` closed; new items `tvt_m8_ta_review`,
  `tvt_m8_ta_scope`, `tvt_m8_ta_phase2`, `tvt_m8_home_skipped`, `tvt_m8_api_identifiers`,
  `tvt_m8_datepicker_locale`, `tvt_m8_existing_db_text`.

## M7 — Calculated fields and alarm rules (2026-12-10)

### Calculated fields

- The CE 4.3 calculated-field engine, with the N21 page, the calculated-field dialog and the argument pop-up from
  CE. Only Simple and Script (TBEL) fields can be created; Geofencing, Propagation and the aggregation types are
  refused on save (400, nothing changed) and are not offered in the UI (`TvtCalculatedFieldScope`,
  `tvtCalculatedFieldTypes`, `tvt_m7_cf_types`).
- Arguments: attribute, latest telemetry and rolling time series (time window and limit), on the entity itself or
  another entity. Output to time series or attributes (scope, decimals), processing strategy immediate or through
  the rule chain. Fields can sit on a device or on a device profile (they then apply to every device of the profile).
- Script fields run in TBEL under the M6 `TVT_SCRIPT_*` limits.
- *Add from IoT Hub* is hidden on the calculated-field and alarm-rule pages (IoT Hub is OUT, L003).

### Alarm rules (`/api/alarm/rule(s)`)

- The CE 4.3 alarm rules (ALARM calculated fields): the alarm-rule dialog, the condition editor (simple, duration,
  repeating; argument filters or a TBEL expression; schedule) and the argument-filter editor, on the Alarm rules page
  and on the device and device-profile *Alarm rules* tabs.
- Alarms from rules use the M6 lifecycle and notifications: raise, escalate, de-escalate and clear, with the bell and
  an email on create and clear.
- `unk_e36394a40873` (the save request) is resolved by design and tested, not observed. The device-profile wizard
  keeps its three CE steps; alarm rules go on the profile's *Alarm rules* tab (`tvt_m3_device_profile_wizard_steps`).
  Where the dialogs differ from the reference is recorded in `tvt_m7_dialogs_vs_reference`.

### F4 (designed and tested)

- A Simple calculated field converts simulator telemetry (°C → °F) and the value shows on the device's latest
  telemetry ([FLOWS.md F4](docs/discovery/FLOWS.md)). An alarm rule raises a critical alarm from simulator telemetry,
  notifies the bell and by email, and clears on a normal reading.

### Tests

- ITs: `TvtCalculatedFieldsIT`, `TvtAlarmRulesIT` (own Mailpit container); both probe every endpoint from another
  tenant's admin and from a customer. Unit: `TvtCalculatedFieldScopeTest`.
- E2E: `tests/e2e/specs/f4-calculated-field.spec.ts`, `tests/e2e/specs/alarm-rule.spec.ts` (empty states,
  validation, creation through the dialogs, the computed value / alarm, bell and email).
- LEDGER: 12 obligations closed (N21, the calculated-field and alarm-rule dialogs and endpoints, F4); new unknowns
  `tvt_m7_cf_types`, `tvt_m7_dialogs_vs_reference`.

## M6 — Rule engine subset, alarms, notifications (2026-12-10)

### Rule engine ([docs/RULE_NODES.md](docs/RULE_NODES.md))

- Only the ARCHITECTURE.md §7 IN nodes (46) are offered and run. OUT nodes (AI, AWS/Google/Azure connectors, Kafka,
  RabbitMQ, SMS, Slack, push to edge/cloud, custom table) and 18 further CE nodes outside the §7 list
  (`tvt_m6_hidden_nodes`) are not registered, are refused on save (400, nothing changed) and are not started if
  already stored.
- Scripts are TBEL only. JavaScript is refused on save, in *Test script* and at node start, and the UI does not offer
  it (`TVT_SCRIPTS_JS_ENABLED=false`, `tvt_m6_js_flag_build_time`, `tvt_m6_legacy_js_nodes`). Limits from the
  environment: `TVT_SCRIPT_TIMEOUT_MS` (500), `TVT_SCRIPT_MAX_MEMORY_MB` (8), `TVT_SCRIPT_MAX_ERRORS` (3).
- New tenants no longer get the CE edge rule chain (Edge OUT; it uses push-to-cloud).

### Alarms

- The CE 4.3 alarm lifecycle, tested end to end: raise and clear from a rule chain on device telemetry, create,
  severity update, acknowledge, comments (add, edit, delete), clear, delete; the Alarms page; `ALARM_COUNT` and
  `ALARM_DATA` over the WebSocket; `/api/alarmsQuery/find` for the alarm widgets; customer scoping. Alarm rules and
  calculated fields (M7) use the same alarm service.

### Notifications and mail

- In-app (the bell, over `/api/ws`) and email only: other delivery methods and Slack / Teams recipients are refused,
  and the UI offers only these (`TVT_NOTIFICATION_DELIVERY_METHODS`, default `WEB,EMAIL`).
- The mail server comes from `TVT_MAIL_*` only (OPERATIONS.md §12 "Outgoing mail", `tvt_m6_env_only_mail`): stored
  CE mail settings are ignored, saving them is refused, the password is never returned, the Mail server and system
  Notifications settings pages are hidden, and the *send email* node cannot carry its own SMTP server.
- The dev stack runs Mailpit (an SMTP catcher, `http://127.0.0.1:8025`); production passes the `TVT_MAIL_*`,
  `TVT_SCRIPT_*` and notification variables through (`deploy/.env.example`).

### F3 (designed and tested, not observed on the reference: `unk_9f008e6a`)

- Simulator telemetry over a threshold → TBEL rule chain → alarm → bell notification + email in the catcher; a
  normal reading clears the alarm and notifies again ([FLOWS.md F3](docs/discovery/FLOWS.md)).

### Tests

- ITs: `TvtRuleNodeSubsetIT`, `TvtAlarmLifecycleIT`, `TvtNotificationsIT` (own Mailpit container),
  `TvtAlarmNotificationIsolationIT` (another tenant's admin, another tenant's customer and another customer of the
  same tenant probe every alarm, comment and notification endpoint and the alarm WebSocket commands).
- E2E: `tests/e2e/specs/f3-alarm-notification.spec.ts`. Unit: `TvtRuleNodeScopeTest`, `TvtNotificationScopeTest`.
- LEDGER: 28 obligations closed (alarms, notifications, rule chains, F3); new unknowns `tvt_m6_*`.

## M5 — WebSocket, widgets, public dashboards (2026-12-10)

### WebSocket `/api/ws` ([docs/WEBSOCKET.md](docs/WEBSOCKET.md))

- The CE command set (ENTITY_DATA, ENTITY_COUNT, ALARM_DATA, v1 TIMESERIES/ATTRIBUTES/HISTORY, notifications) with
  the designed error codes: 1 bad request, 2 unauthorized, 3 forbidden, 4 limit reached, 5 internal.
- The first frame must authenticate; a token in the URL is refused; a failed auth closes with 1008. A command that
  arrives after the access token expired gets error 2 and close 4401, and the UI reconnects quietly with a fresh
  token (expiry is checked when a command arrives, `tvt_m5_ws_token_expiry`).
- Limits (env, defaults): 10 sessions per user (`TVT_WS_MAX_SESSIONS_PER_USER`), 200 subscriptions per session
  (`TVT_WS_MAX_SUBSCRIPTIONS_PER_SESSION`, unsubscribe frees the slot), page size at most 1024
  (`tvt_m5_ws_page_cap`). Merging subscriptions is not built (`tvt_m5_ws_merge`).
- Scope: explicit entity filters (single entity, entity list, v1 entity ids) are checked against the session's tenant
  and customer before CE runs them: error 3, no data. Broad type filters stay CE-scoped.
- Heartbeat: server ping every 30 s, a silent client is dropped after 90 s (`TB_SERVER_WS_PING_TIMEOUT`, close 4500).
  UI reconnect backoff 1 s to 30 s.
- Tests: `TvtWebSocketIT` (12). The cross-tenant suite now probes every subscription type as another tenant's admin,
  another tenant's customer and another customer of the same tenant, and checks every frame for victim data.

### Widgets ([docs/WIDGETS.md](docs/WIDGETS.md))

- The 20 in-scope CE bundles are installed. SCADA (D4), Edge and GPIO bundles are not installed, and an upgrade
  removes them from existing databases (`tvt.widgets.excluded-bundles`).
- The upstream shared Google and HERE map keys are removed from the widget definitions and the UI. Operators set
  `TVT_MAP_GOOGLE_API_KEY` / `TVT_MAP_HERE_API_KEY`; without a key the map widgets fall back to OpenStreetMap.
  Google Maps needs `TVT_CSP_SCRIPT_SRC_EXTRA` in production (`tvt_m5_google_maps_csp`).

### Public dashboards (F5, designed, `unk_edb4f1ce`; [docs/SECURITY.md](docs/SECURITY.md) §4b)

- "Make public" uses the CE public customer. Public sessions are read-only (writes answer 403), user lists and audit
  logs are refused, and they get their own limits: requests per IP and per tenant (`TVT_PUBLIC_RATE_PER_IP`,
  `TVT_PUBLIC_RATE_PER_TENANT`, 429 with `Retry-After`), public logins per IP (`TVT_PUBLIC_LOGIN_RATE_PER_IP`) and
  WebSocket sessions per public customer (`TVT_WS_MAX_SESSIONS_PER_PUBLIC_CUSTOMER`).
- Embedding a public dashboard in another site stays blocked by `frame-ancestors` (`tvt_m5_public_embed`).
- Tests: `TvtPublicShareIT` (6) and the F5 E2E.

### CSP, latency

- **CSP checked in a browser** (`tests/e2e/specs/widget-bundles.spec.ts`): one widget from each of the 20 in-scope
  bundles renders under the production CSP with no violations. Without `'unsafe-eval'` all 20 fail (175 blocked
  `eval` calls), so it stays (`tvt_m1_csp_unsafe_eval`, OPERATIONS.md §11).
- **Ingest-to-WebSocket latency** (`simulator/loadtest/ws-latency.mjs`, M4 scaling, 1,000 devices, one dashboard-like
  subscriber over all devices): p99 **509 ms** in the 500 msg/s burst (p50 148 ms), against a 2 s target
  (OPERATIONS.md §10).

### Fixes

- nginx: `/api/ws` was shadowed by the `/api` regex location, which dropped the `Upgrade` header, so WebSocket
  handshakes through nginx failed with 400 (since the configs were written in M0/M1). The location is now `^~ /api/ws` (dev and production configs).
  Found by the F5 E2E, the first test to open a dashboard through nginx.
- A WebSocket session refused by a CE tenant-profile limit no longer keeps its Tanuvintech session slot.
- v1 ATTRIBUTES and all-keys TIMESERIES subscriptions to a foreign entity now answer error 3, not 5.

### Other

- The make-public dialog no longer shares with the upstream product hashtag.
- gitleaks: the map model files are no longer allowlisted; only the M0 import commit's copies of the upstream map keys
  are (commit-scoped `[[allowlists]]`, the format gitleaks 8.28 needs).
- Unit tests for the WebSocket limits, the public-access guard, rate buckets and JWT expiry.

## M4 — Device API, simulator, load test (2026-12-10)

### Device API on the CE transports ([docs/DEVICE_API.md](docs/DEVICE_API.md))

- **MQTT** (port 1883, access token as the CONNECT user name): `v1/devices/me/telemetry`, `v1/devices/me/attributes`
  with request/response and shared-attribute updates, server-side RPC (client-side RPC topics are CE code, not
  tested). Works with the M3 hashed
  tokens; a replaced or deleted token closes open sessions at once. CONNACK codes as the CE base sends them: unknown
  token `5`, no user name `2`.
- **HTTP:** `POST /api/v1/{token}/telemetry` and `/attributes`, `GET /attributes`, RPC by long poll. Malformed JSON and
  wrong shapes now answer 400 instead of 500 (`DeviceApiController`).
- **Provisioning (D8)** over HTTP and MQTT tested end to end.
- Topics and payloads follow the CE 4.3 reference (R); back-pressure, error mapping and token handling are designed
  (D). None of it is observed on the reference tenant, which was never sent telemetry (`unk_f1ac963e`).

### Back-pressure (ARCHITECTURE.md §6, designed)

- `IngestGate` (new, `org.tanuvintech.server.transport`) watches the in-memory queue backlog. Above
  `TVT_INGEST_QUEUE_CAPACITY` (default 50,000) it closes; it opens again below `TVT_INGEST_RESUME_RATIO` × capacity
  (0.8).
- While closed, MQTT sessions stop reading (`setAutoRead(false)`, messages already read are held, not dropped) and
  resume by themselves; HTTP device POSTs get **429** with `Retry-After` and `INGEST_QUEUE_FULL`, before the token
  lookup.
- The queue stays at-most-once on a crash (`tvt_m4_at_most_once_ingest`); the gate counts all queue topics
  (`tvt_m4_gate_counts_all_topics`).

### Device tokens kept out of logs

- nginx access logs use a redacting format (`deploy/nginx/tvt-log.conf`): `/api/v1/<token>/…` and the
  `accessToken` / `activateToken` / `resetToken` query values. Found when the load-test log showed seeded tokens in
  plain text. The error log still can (`tvt_m4_token_in_url`).
- The device-credentials cache TTL default drops from 24 h to 5 min (`CACHE_SPECS_DEVICE_CREDENTIALS_TTL`).

### Simulator ([simulator/](simulator/README.md), new, Node 22, no dependencies)

- `tvt-sim seed` creates a tenant administrator (or uses `TVT_SIM_TENANT_*`) and up to 1,000 devices with random
  tokens, written to `simulator/.tokens/` (git-ignored, mode 600). Never committed.
- `tvt-sim run`: MQTT 3.1.1 (own client) and HTTP, rate profiles such as `100@3600,500@300`, keys per message, walk or
  random values, ack latency, 429 handling and a JSON report.
- `simulator/loadtest/`: the load-test driver (throwaway compose project `tvt-loadtest`, random DB password, latency
  trigger, docker stats, WAL and dump measurements). It detects stalls (gaps over 30 s between probe rows) and
  reports valid windows, and `--attach <out dir>` finishes a run whose driver died. The seeder retries a dropped
  connection (device upsert is idempotent).

### Load test ([docs/OPERATIONS.md](docs/OPERATIONS.md) §9)

Profile 100 msg/s for 1 h, 500 msg/s for 5 min, 100 msg/s for 5 min; 1,000 devices (800 MQTT, 200 HTTP), 4 keys.
Dev PC: Docker VM 4 vCPU / 3.9 GB, container memory about half of production.

- **Interrupted and only partly valid:** the PC slept for 29 minutes (08:57:30–09:26:18 UTC) during the steady
  hour, leaving 31.2 minutes of clean running (30.2 min measured after a 60 s settle) in two windows. 172,584 messages
  were never sent and 82 HTTP requests failed at the moment of sleep. The driver was also killed 70 s into the burst;
  it was re-attached with the new `--attach` mode, but CPU and memory for the steady hour were not sampled. See
  OPERATIONS.md §9.1 and `tvt_m4_loadtest_partial`.
- Stored in full: 100.1 msg/s steady, 500.1 msg/s in the burst; no 429, the back-pressure gate never closed.
- Ingest-to-storage p99: **207 ms** steady (valid windows), **1,030 ms** in the burst, 224 ms after it.
  Ingest-to-WebSocket is not measured (M5).
- Burst: PostgreSQL 1 vCPU average (3.2 at peak), tvt-server 0.54 vCPU, 1.7 GB of its 1.8 GB limit.
- Compression **21–34×** (5.0–8.1 bytes/row) on a full day at production density, 22× on the live data; resolves
  `tvt_m1_compression_ratio`. Uncompressed rows are about 165 bytes, twice the 80 assumed.
- Backups: about 2.9 bytes per compressed row in the nightly dump (≈ 38 GB per dump at one year), WAL archive
  6.3–7.5 GB/day. At one year the database is about 120–157 GB and the backups need roughly 290–320 GB more:
  **they do not fit on the 200 GB disk** (`tvt_m1_backup_disk`, owner decision). §5 sizing revised in
  `tvt_m4_sizing_revised`; ARCHITECTURE.md §5 points to it.

### Fresh-install fixes (bugs from M2 and M3, found by the load test's empty database)

The dev database was installed in M0, so no suite ran the installer after M2:

- **M3:** the installer context did not scan `org.tanuvintech.server.dao`, so `DeviceTokenRevealStore` was missing and
  the install failed (`ThingsboardInstallApplication`).
- **M2:** the BCrypt encoder bean read its `@Value` strength during a circular reference, got 0 and failed with "Bad
  strength". The factory is now static with the strength as a parameter (`DefaultSystemDataLoaderService`).

The M1 restore and TLS smoke tests install from scratch too, so they would have hit these bugs. They were not rerun
in M4 (see "Tests"); the load test's fresh install is what now covers the installer.

### Docs, ledger, CI

- DEVICE_API.md (new); OPERATIONS.md §9 "Load test" and §4.2 disk budget with measured numbers; PROVENANCE lists the
  changed CE files (`MqttTransportHandler`, `MqttTransportContext`, `DeviceApiController`, `thingsboard.yml`,
  `ThingsboardInstallApplication`, `DefaultSystemDataLoaderService`) and the new ones; README lists the Device API IT
  and the simulator.
- LEDGER (generator updated): 8 obligations closed with links to `TvtDeviceApiIT` (the seven Device API rows, Time
  series); F2 noted as tested up to storage, live chart open for M5. `unk_f1ac963e` updated: designed and tested in
  Tanuvintech, still not observed on the reference. `tvt_m1_backup_disk` and `tvt_m1_compression_ratio` carry the
  measured numbers. New flagged items: `tvt_m4_sizing_revised`, `tvt_m4_loadtest_partial`,
  `tvt_m4_at_most_once_ingest`, `tvt_m4_gate_counts_all_topics`, `tvt_m4_token_in_url`.
- CI: the Testcontainers job also runs `TvtDeviceApiIT`; the UI job runs the simulator tests.

### Tests

Run locally on 2026-12-10, one suite at a time:

| Suite | Result |
|---|---|
| Tanuvintech unit tests (incl. new `IngestGateTest`) | 45 passed |
| `TvtAuthHardeningIT` / `TvtCrossTenantIsolationIT` / `TvtEntitiesParityIT` / `TvtDeviceApiIT` (new) | 15 / 1 / 11 / 9 passed (36) |
| E2E F1 + F6 (Playwright, dev stack rebuilt with M4) | 7 passed |
| Simulator tests (`node --test`) | 8 passed |
| Brand check and its tests | 0 findings; 7 passed |
| License headers (`license-maven-plugin:check`) | clean |
| gitleaks (history of 4 commits + the staged M4 changes) | no leaks |
| Load test | recorded with its interruptions (OPERATIONS.md §9) |
| `tests/deploy/restore-test.sh`, `smoke-tls.sh` (M1) | **not run**: this PC has no bash with Docker access (Git Bash removed, Docker Desktop's WSL integration off) |

`TvtDeviceApiIT` covers: MQTT telemetry, attributes request/response and shared updates, server-side RPC; HTTP
telemetry, attributes, errors (401, 400) and RPC by long poll; good, unknown, hash-as-token, replaced and deleted
tokens over both transports; provisioning over HTTP and MQTT; back-pressure (MQTT reads paused and resumed with
nothing lost, HTTP 429 with `Retry-After`).

## M3 — Entities parity (2026-12-10)

### Device access tokens: hashed at rest, shown once (resolves `tvt_m2_device_token_hashing`)

- **At rest:** `device_credentials.credentials_id` holds `h1$` + SHA-256 (base64url) for ACCESS_TOKEN credentials.
  Existing plain tokens are hashed on start (idempotent SQL, `DeviceTokenHashMigration`). Devices keep working: the
  transport lookup hashes the presented token first, then falls back to the raw id for X.509 / MQTT basic / LwM2M.
- **Format:** 16–256 characters of `A-Za-z0-9 . _ ~ -`; generated tokens are 24 random alphanumerics (server and UI).
- **Shown once:** the plaintext is kept in memory for the user who set it (`DeviceTokenRevealStore`, at most
  `TVT_DEVICE_TOKEN_REVEAL_SECONDS`, default 300). The "Check connectivity" dialog after creating a device shows it with
  a copy button; closing the dialog calls the new `DELETE /api/device/{id}/credentials/reveal`. Afterwards:
  - `GET /api/device/{id}/credentials` returns the mask `tvt-hidden:<8 chars>`. Saving the mask keeps the token.
  - Connection commands and the gateway docker-compose show `YOUR_ACCESS_TOKEN`; "Copy access token" is hidden.
  - "Manage credentials" shows the mask with a hint and generates a replacement.
- **Provisioning (D8):** the device receives its plaintext token in the provision response. A pre-provisioned device
  gets a fresh token, because the stored one cannot be read back (`tvt_m3_preprovisioned_token`).
- Not covered: MQTT basic passwords keep the CE storage (`tvt_m3_mqtt_basic_password`). See SECURITY.md §4a.

### Entities (server; new code in `org.tanuvintech.server.{device,entity}`, changed CE files marked)

- Devices, credentials, device and asset profiles, assets, customers, users, relations and attributes checked
  against the observed REST rows.
- CE 4.3 lacks six endpoints the reference calls. They are added as aliases over the CE lists of the caller's own
  scope (tenant, or a customer user's customer; D11): `GET /api/deviceInfos/all`, `/assetInfos/all`,
  `/customerInfos/all` (tenant admin), `/customer/info/{id}`, `/userInfos/all`, `/user/info/{id}`
  (`TvtEntityInfoController`, `tvt_m3_info_endpoints`).

### UI (`ui/src/app/tvt/`, changed CE files marked)

- **Navigation** trimmed to IN scope (`tvt/features.ts`): IoT Hub, version control, mobile center, Trendz, OAuth 2.0,
  edge management and rule-chain templates are hidden; OTA updates, SCADA symbols and the Repository, Auto-commit and
  AI models settings are behind flags that are off (D3, D4, D9); Gateways (D2) and device provisioning (D8) are on.
  Empty groups are dropped, and a hidden route redirects to `/home`. "Add from IoT Hub" is removed from the add menus.
- Device credentials: secure generation, the new validation message, the masked-token hint, and the shown-once panel
  in "Check connectivity".

### Fixes found by the E2E run

- `deploy/server/entrypoint.sh`: the server now also gets `install.data_dir`. Without it, creating a tenant failed
  with 500 ("Not valid working directory: /data") because CE loads the default rule chains from that directory.
- The toolbar no longer shows the upstream GitHub star badge (it named the upstream project and called
  api.github.com).
### Docs, ledger, CI

- SECURITY.md §4a "Device credentials"; PROVENANCE and ui/PROVENANCE list the changed and new files; README lists
  the IT and E2E commands.
- LEDGER (generator updated): D2, D3, D4, D8, D9, D10, D11 and OAuth (N30) applied to scope; 42 obligations closed
  with test links (REST rows, entities, flows F1 and F6, screens N8, N11, N16, the device-profile wizard). New flagged
  items: `tvt_m3_mqtt_basic_password`, `tvt_m3_reveal_in_memory`, `tvt_m3_preprovisioned_token`,
  `tvt_m3_device_profile_wizard_steps`, `tvt_m3_users_page`, `tvt_m3_info_endpoints`.
- CI: the Testcontainers job also runs `TvtEntitiesParityIT`; new job `e2e` starts the compose stack and runs
  Playwright.

### Tests

All of these pass locally (2026-12-10).

- **Unit tests:** 42/42 (the 32 from M0–M2 plus `DeviceTokenRevealStoreTest` (6) and `DeviceAccessTokensTest` (4)).
- **`TvtEntitiesParityIT`:** 11/11. It covers hashing at rest, shown once to the creator only, the acknowledge
  endpoint, mask round trip and validation, device-with-credentials, the gateway docker-compose, the migration,
  provisioning (generated, device-chosen, pre-provisioned), MQTT basic, and the entity REST rows with validation and
  customer-user scoping.
- **`TvtAuthHardeningIT`:** 15/15. **`TvtCrossTenantIsolationIT`:** 0 failures over 219 probes; the fork now serves
  58 of the 73 openapi.yaml operations, including the six new endpoints.
- **E2E (Playwright, `tests/e2e`, against `docker compose up`):** 7/7, twice in a row on the same stack.
  - F1 (4): navigation trimming and hidden-route redirect; the 3-step device-profile wizard with validation; device
    creation with the empty state, token validation, the token shown once, HTTP telemetry accepted with it and refused
    with a wrong one; afterwards the mask, the placeholder, no copy button, and a regenerated token replacing the old one.
  - F6 (3): customer validation, creation and drawer; a customer user with the activation link; device assignment; the
    customer user sees only the assigned device, has no add button, and gets 403/404 for the other device by API.
- **Checks:** the license check, the brand check (0 findings; its 7 tests pass) and gitleaks are clean.
## M2 — Auth hardening and tenant isolation (2026-12-09)

### Authentication (server; new code in `org.tanuvintech.server.security`, changed CE files marked)

- **Tokens:** access JWT 15 minutes, refresh 7 days, issuer `tanuvintech`.
  - Refresh tokens rotate on every use. Each is recorded only as a SHA-256 hash in the new table `tvt_refresh_token`
    (created on start).
  - Reusing a used refresh token revokes the whole session and writes an audit entry (10 s grace for concurrent tabs).
  - Logout revokes the session. A password change or reset revokes all of the user's sessions.
- **Passwords:** BCrypt cost 12, with old hashes upgraded at the next login. Policy: 10–72 characters.
- **Activation and reset tokens** are stored as SHA-256 hashes, work once and last at most 24 h. "Display activation
  link" issues a fresh token.
- **Lockout:** 5 failed logins in 15 minutes lock the username for 15 minutes; unknown usernames are locked the same
  way. 20 failures from one IP lock that IP.
- **Rate limits:** 30 login attempts per minute per IP, 10 per username. Both answer 429 with `Retry-After`. CE's
  permanent "disable after N failures" is set to 0.
- **2FA (D5):** TOTP only (issuer `Tanuvintech`); other providers are refused with 400.
- **Security baseline:** applied to the stored settings on every start. Weaker security, JWT or 2FA settings are
  refused with 400.
- **Impersonation** (`/api/user/{id}/token`) is off.
- Every value is set by a `TVT_SECURITY_*` variable (`thingsboard.yml` `tvt.security`, `deploy/.env.example`, prod
  compose).
- nginx overwrites `X-Forwarded-For` with the client address, so rate limits cannot be dodged by spoofing it.

### Not done: device access-token hashing

- Device tokens are still stored in plain text. ui-ngx's credentials dialog and `/api/device-connectivity` read the
  token back, so hashing would break those screens.
- Recorded as `tvt_m2_device_token_hashing`, to design with the UI in M3.

### Docs and ledger

- New `docs/SECURITY.md`: threat model, auth design, tenant isolation with the test results, secrets, headers, audit
  log, out of scope.
- PROVENANCE lists every changed CE file and the new files.
- LEDGER (generator updated):
  - 8 auth obligations closed with test links.
  - D5–D7 applied: 2FA IN; self registration, sign-up and secrets storage OUT.
  - `unk_79e942f7` now describes the M2 login/refresh/logout design (designed, not observed).
  - New flagged items: `tvt_m2_device_token_hashing`, `tvt_m2_login_state_in_memory`, `tvt_m2_refresh_reuse_grace`,
    `tvt_m2_cross_tenant_403_vs_404`, `tvt_m2_upgrade_invalidates_tokens`.
- CI: new job `backend-security-it` runs the `*IT` suites with Testcontainers and uploads the isolation report.

### Tests

All of these pass locally (2026-12-09).

- **Unit tests:** 32/32. These are the 9 from M0/M1 plus `LoginGuardTest` (9), `SecurityPolicyTest` (7) and
  `RefreshTokenServiceTest` (7).
- **`TvtAuthHardeningIT`:** 15/15, against TimescaleDB in Testcontainers. It covers:
  - token lifetimes and issuer;
  - expired tokens;
  - rotation, and reuse revoking the session (with the audit entry);
  - logout;
  - password change revoking other sessions;
  - hashed refresh storage;
  - lockout, unknown-user lockout and unlock;
  - the per-IP and per-user 429 limits;
  - BCrypt cost 12 and the upgrade from cost 10;
  - the password policy;
  - activation and reset links;
  - the TOTP-only enrolment and login;
  - impersonation off.
- **`TvtCrossTenantIsolationIT`:** 0 failures over 219 probes and 14 extra probes.
  - It probes all 73 openapi.yaml operations, of which the fork serves 52. Three attackers are used: another tenant's
    admin, another tenant's customer user, and another customer of the same tenant.
  - Probes check reads, writes (with the victim's entity re-checked afterwards) and leaks of the victim's ids and
    names.
  - Results are in SECURITY.md §3; the report is at `backend/application/target/tvt-cross-tenant-report.md`.
- **Checks:** the license check, the brand check (0 findings) and gitleaks on the changed files are clean.

### Upgrade note

Activation and reset links and refresh tokens issued before M2 stop working after the upgrade: users log in again,
and pending links must be re-sent.

## M1 — Production deploy (2026-12-09)

### Production compose (`deploy/docker-compose.prod.yml`)

- **nginx** (`TVT_NGINX_MODE=production`): TLS 1.2/1.3 only (Mozilla intermediate ciphers) on 443, HTTP→HTTPS
  redirect on 80 except the ACME challenge path, HSTS (1 year), CSP, X-Frame-Options, Referrer-Policy,
  X-Content-Type-Options, Permissions-Policy, no version in the `Server` header. It reloads by itself when the
  certificate changes. The same image keeps M0's plain-HTTP config in local mode.
- **cert-init** (one-shot) and **certbot** (profile `letsencrypt`, image `certbot/certbot:v5.11.0`): a self-signed
  placeholder certificate lets the stack start, then Let's Encrypt HTTP-01 issuance (ECDSA) and a renewal attempt
  every 12 hours. Domain, email and agreement to the Let's Encrypt terms come from `deploy/.env`. Certificates live
  in `deploy/certs/` (gitignored).
- **MQTTS 8883** on the same certificate (CE PEM credentials). Plain MQTT 1883 stays on (D14) and can be turned off with
  `TVT_MQTT_PLAIN_BIND=127.0.0.1`. `deploy/scripts/mqtts-cert-reload.sh` (host cron) restarts the server only when
  MQTTS serves an outdated certificate.
- **PostgreSQL 16 + TimescaleDB 2.22.1** tuned for 8 GB: `shared_buffers=2GB`, `effective_cache_size=4GB`,
  `work_mem=16MB`, `maintenance_work_mem=512MB`, WAL compression, `max_wal_size=4GB`, data checksums, timescaledb-tune
  off, telemetry off. Memory limits: postgres and server 3.5 GB each. Log rotation on every container.
- **Server**: `-Xms1g -Xmx2560m`, G1, exit on OOM. 1-day `ts_kv` chunks. New
  `deploy/server/sql/tvt-timescale-policies.sql`, applied idempotently on every start: compression after 7 days
  (segment by `entity_id, key`) and retention 365 days, set by `TVT_TS_COMPRESS_AFTER_DAYS` and `TVT_TS_RETENTION_DAYS`.
- **Production seeding**: the production compose never reads `deploy/seed/demo.env`. The entrypoint refuses to
  install with missing seed credentials or with the demo account (`*@tanuvintech.local`) when `TVT_PROFILE=production`.
- **backup** container (same TimescaleDB image, so tool versions always match): nightly `pg_dump` with SHA-256 and a
  version metadata file, a weekly `pg_basebackup`, and a continuous gzip WAL archive (`archive_mode=on`,
  `archive_timeout=900`). Pruning keeps 3 dumps and 1 base backup, and drops archived WAL older than the oldest base
  backup kept. It takes a first dump and base backup on first start, and its health check fails when the last dump is
  over 26 hours old. `restore-dump.sh` refuses to overwrite a database without `--force`, checks the checksum and
  the TimescaleDB version, and wraps the restore in `timescaledb_pre_restore()`/`post_restore()`.
  `pitr-prepare.sh` prepares a point-in-time recovery.
- `deploy/.env.example` covers every production variable with placeholders only. `deploy/scripts/disk-check.sh` is a
  cron alert for disk usage and stale dumps.
- `.dockerignore` lets the new deploy files into the build context. `deploy/backups/` and `deploy/.smoke/` are gitignored.

### Docs

- New `docs/OPERATIONS.md`: fresh-server deploy, certificates (issue, renew, staging, own certificate), backups and
  disk budget, restore from a dump (same and new server), point-in-time recovery, upgrades (release, TimescaleDB
  minor, PostgreSQL major), disk monitoring, and how to run the deployment tests.
- LEDGER: four new flagged items: `tvt_m1_backup_disk` (high), `tvt_m1_mqtts_cert_reload`, `tvt_m1_csp_unsafe_eval`,
  `tvt_m1_compression_ratio`. The generator now names them `tvt_m<N>_*`.

### Tests (both pass locally)

- `tests/deploy/restore-test.sh` (21 checks):
  - Loads the real CE `ts_kv` schema and the policies; checks the 1-day chunks and the policy settings.
  - Runs the retention job (rows past 365 days dropped) and the compression job (23 of 23 old chunks compressed).
  - Dump → brand-new server, matching on data fingerprint, compressed chunks, policy jobs and table count.
  - Restore without `--force` refused; re-restore with `--force`; restore into a second database on the live server.
  - PITR from base backup + WAL to a timestamp: exactly the state at that moment.
  - The documented production PITR procedure (§5.2) was also run by hand against the test stack.
- `tests/deploy/smoke-tls.sh` (72 checks): the full production stack with a self-signed certificate on high ports:
  - Production seed guard.
  - Redirect, ACME path and all security headers on UI, static files and API.
  - Seed sysadmin login; the demo login is absent.
  - TLS 1.0/1.1 refused and 1.2/1.3 (ECDHE) accepted on 443 and 8883.
  - Same certificate on MQTTS, verified for the domain; MQTT/MQTTS CONNACK.
  - PostgreSQL settings, data checksums, WAL archiving, policies on the installed schema.
  - JVM `-Xmx2560m`, memory limits, first backups.
  - Simulated renewal: nginx reloads by itself, and the MQTTS reload script restarts the server once and is a
    no-op afterwards.
  - Published host ports.
- gitleaks clean; brand check clean (0 findings).

### Known gaps carried forward

- Backups share the database disk by default and need an off-site copy (LEDGER `tvt_m1_backup_disk`, owner decision).
- Real Let's Encrypt issuance is not exercised (no public domain here). The certbot flow is covered only up to
  the deploy hook. Run the first deploy with `TVT_LETSENCRYPT_STAGING=true`.
- The CSP was not checked in a live browser session: the in-app browser does not open self-signed sites. Due with
  the M5 dashboard E2E.
- Compression ratio on real data unmeasured (M4). The synthetic random data in the restore test compresses 2.9×.
- `.gitattributes` forcing LF for `deploy/**` is not added yet. Git stores these files with LF. With
  `core.autocrlf=true`, a Windows checkout gets CRLF copies, and images built from that checkout would get
  broken scripts. Build images from Linux checkouts, or add the attribute.
- TimescaleDB stays at 2.22.1. M0 deferred revisiting the pin, and M1 did not change it.

## M0 — Repository bootstrap (2026-12-09)

### Fork base

- **Pinned ThingsBoard CE tag `v4.3.1.9`** (commit `d13c25a6f73880a6a4cd65fe5bcac981cda822b7`) for both the server
  (`backend/`) and the UI (`ui/`). This is the newest Apache-2.0 release. ThingsBoard **4.4.0 and later is
  BUSL-1.1**: every 4.4.x tag, including the 4.4.2 that the reference tenant runs, has a BUSL `LICENSE`
  and 3,690 `SPDX-License-Identifier: BUSL-1.1` headers. Its additional use grant also requires keeping the
  ThingsBoard name, logo and "Powered by" credit, which conflicts with the rebrand. No 4.4.x code is used.
  Both consequences are flagged in docs/LEDGER.md (`tvt_m0_fork_base`, `tvt_m0_upstream_license`).
- Upstream `LICENSE` kept at `backend/`, `ui/` and the root; a root `NOTICE` added (upstream had none).
  Every upstream file keeps its SPDX header. Provenance: docs/PROVENANCE.md, ui/PROVENANCE.md.

### Server (monolith, PostgreSQL 16 + TimescaleDB)

- Maven build trimmed to the monolith: removed `msa/` (cluster images, black-box tests), `monitoring/`,
  standalone `transport/` and `edqs/` services, `docker/` (cluster compose files), and the deb/rpm/Windows
  packaging steps. The UI is no longer bundled into the server jar.
- Defaults: TimescaleDB for time series and latest values, in-memory queue, monolith service type.
  Disabled by default (code kept, removal not low-risk): CoAP, LwM2M, SNMP transports, Edge, the upstream
  update check, the upstream community-grant licence portal.
- New `org.tanuvintech.server.config.DeploymentGuard`: the server refuses to start unless it is a monolith
  with the in-memory queue and TimescaleDB.
- New `org.tanuvintech.server.seed.SysAdminSeed`: the installer creates the first sysadmin from
  `TVT_SEED_SYSADMIN_EMAIL` / `TVT_SEED_SYSADMIN_PASSWORD` instead of the hard-coded upstream login.
- License-header check extended: `org.tanuvintech.**` files must carry the Tanuvintech header.

### UI (rebrand pass 1)

- Product name "Tanuvintech" in the title, environment, TOTP issuer and all 28 locale files (values only).
- Placeholder logo and favicon in `ui/src/assets/tvt/`; brand constants in `ui/src/app/tvt/brand.ts`.
  Upstream logo and favicon files deleted.
- "Powered by" dashboard footer removed; footer now reads "© Tanuvintech".
- All links to upstream documentation and marketing pages point at `/docs/`, which nginx serves as a
  placeholder until Tanuvintech documentation exists.

### Tooling

- `tools/brand-check/tb-brand-check.mjs` (+ tests): fails on the upstream product name, its domains,
  "Powered by" credits and the upstream logo/favicon (by SHA-256) in the built UI.
- `.github/workflows/ci.yml`: server build with license check and unit tests, UI build, brand check,
  gitleaks, Docker image build. `.gitleaks.toml` with a reviewed allowlist.
- `deploy/docker-compose.yml` (TimescaleDB pg16, server, nginx + UI), `deploy/.env.example` (placeholders only),
  `deploy/seed/demo.env` (local demo sysadmin credentials only).
- Verified locally: `docker compose up` on an empty database installs the schema and system data, starts the
  server (deployment guard passes), serves the branded UI through nginx, accepts the seed sysadmin login and rejects
  the upstream default login; the platform is empty (0 tenants, 0 devices, 1 sysadmin).
- TimescaleDB image pinned to `2.22.1-pg16` (PostgreSQL 16.10). `2.24.0-pg16` was the first choice; its local copy
  was corrupted by a full disk during M0, so the pin moved to the newest tag verified here. Revisit in M1.

### Known gaps carried forward

- Out-of-scope screens (IoT Hub, Edge, PE/Cloud upsell pages, SCADA, community grant) are still in the
  UI navigation and some of their texts now read "Tanuvintech ..." (for example "Tanuvintech Professional
  Edition"). They are removed with navigation clean-up in M3/M8.
- Branding pass 2 (M8): server-side text (Swagger page, email templates, system widget and rule-node
  descriptions served from the database), the lower-case `thingsboard` identifiers the brand check reports,
  the jar name, colours and final artwork.
- Map widgets still default to the public map-provider API keys that upstream ships (Google, HERE, in system
  widget JSON and UI map models). They must be replaced by owner-configured keys from the environment (M5).
  gitleaks allowlists these unchanged upstream files with that reason.
- CE integration test suites are not run yet (need PostgreSQL/Testcontainers; from M2).
- JavaScript in rule nodes is still available upstream-style; TBEL-only (D13) lands in M6.
