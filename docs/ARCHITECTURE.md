# Tanuvintech IoT Platform: Architecture (Phase 2 draft)

**Status:** APPROVED by the owner on 2026-12-09, with every default in §12 (D1: fork the CE server). Changes after this point need a new owner decision recorded here.

**Inputs:**

- [LEDGER.md](LEDGER.md) (241 obligations)
- [discovery/PHASE1-SUMMARY.md](discovery/PHASE1-SUMMARY.md)
- [discovery/FLOWS.md](discovery/FLOWS.md)
- [WEBSOCKET.md](WEBSOCKET.md)
- [openapi.yaml](openapi.yaml)
- [discovery/AUTH.md](discovery/AUTH.md)

**Marking used in this document:**

- **Decision**: needs owner approval.
- **Assumption**: needs to be measured in a milestone.

## 1. Goals and limits

| Dimension | Target |
|---|---|
| Devices | 1,000 |
| Throughput | 100 messages/s sustained, 500 messages/s bursts (assumption: 4 keys per message, so 400 rows/s sustained and 2,000 rows/s in bursts) |
| Tenancy | 20 tenants, 100 customers, 200 users, 200 dashboards |
| Retention | 1 year of raw telemetry |
| Hardware | One server: 4 vCPU, 8 GB RAM, 200 GB disk |
| Deployment | `docker compose up`, with nginx and Let's Encrypt |
| UI | Fork of the Apache-2.0 ThingsBoard CE Angular UI (ui-ngx), in English and Tamil, branded "Tanuvintech" |

**Non-goals:**

- Clustering or high availability
- Kafka or any external message queue
- Multi-region deployment
- Billing
- Any hosted-service-only features (AI assistant, IoT Hub, Trendz)

## 2. Decision 1: where the backend comes from

The UI is a fork of ui-ngx, and ui-ngx calls a large REST and WebSocket surface: 77 endpoints observed and 155 found in its code. Whatever backend we build has to answer the same calls.

| | **Option A (recommended): fork the CE server** | Option B: write our own backend |
|---|---|---|
| What it is | Fork the Apache-2.0 ThingsBoard CE server at the same tag as ui-ngx. Run it in monolith mode. Strip unused modules. Add the Cloud-style features we rebuild (alarm-rule screens and so on) as new, clearly marked modules. | A clean-room Spring Boot modular monolith that implements the subset of the CE API that ui-ngx needs. |
| Stack fit | It is already a Java 17/21 Spring Boot monolith with an embedded Netty MQTT broker and PostgreSQL + TimescaleDB support. | Matches the brief exactly. |
| UI compatibility | Exact by construction | Has to be re-proved endpoint by endpoint (high risk) |
| Effort for M0–M10 | Fits | About 3–5 times larger. M3–M7 each become multi-session. |
| Risk | Merging later CE updates; it carries more code than we use | API drift between the backend and ui-ngx; many hidden UI calls |
| Licensing | Apache-2.0: keep NOTICE and headers, mark changed files | Our own code only |

**Recommendation: Option A.** All references to "the backend" below assume Option A. Under Option B the module layout in §4 is the same, but every module is written from scratch.

**PE source rule (both options):** no proprietary PE or Cloud source is used. Screens and features that exist only in Cloud or PE are rebuilt from the observed behaviour in LEDGER.md, using CE components and styles.

## 3. System overview

```
             Internet
                │ 443 (TLS, Let's Encrypt)      1883 / 8883 (MQTT, MQTTS)
          ┌─────▼──────┐                         │
          │   nginx    │ static UI, /api, /api/ws │
          └─────┬──────┘                         │
                │ http                           │
   ┌────────────▼────────────────────────────────▼───────────────┐
   │ tvt-server (one JVM, Spring Boot monolith)                    │
   │  transport-http  transport-mqtt (Netty)                       │
   │        │              │                                       │
   │        └──► ingest queue (bounded, in-process) ──► rule engine │
   │                                     │            (subset)     │
   │   REST API ◄── services (tenant-scoped) ──► telemetry writer   │
   │   WebSocket ◄── subscription manager ◄── event bus             │
   │   auth (JWT) · audit · notifications · calc fields · alarms    │
   └───────────────────────────────┬───────────────────────────────┘
                                   │ JDBC (Hikari)
                     ┌─────────────▼──────────────┐
                     │ PostgreSQL 16 + TimescaleDB │ entities, ts_kv hypertable,
                     │                             │ attributes, alarms, audit
                     └─────────────────────────────┘
```

**Containers** (`deploy/docker-compose.yml`):

| Container | Role |
|---|---|
| `nginx` | Serves the built UI, reverse-proxies `/api` and `/api/ws` |
| `certbot` | Renews Let's Encrypt certificates (`deploy/certs` is gitignored) |
| `tvt-server` | The backend |
| `postgres` | `timescale/timescaledb:2.x-pg16` |
| `backup` | Nightly `pg_dump` plus WAL archive to a mounted volume |

The MQTT ports are published directly from `tvt-server`. MQTTS uses the same certificate, mounted read-only.

## 4. Backend modules

Each module is a package under `backend/` with an explicit public API. Rules:

- No cross-module access to another module's repositories. ArchUnit tests enforce this.
- Files from CE keep their Apache-2.0 header.
- CE files we change get a `Modified by Tanuvintech <year>: <reason>` line.
- New files carry a Tanuvintech header and live under `org.tanuvintech.*`.

| Module | Responsibility | Ledger areas |
|---|---|---|
| `core-tenancy` | Tenants, customers, users, roles (SYS_ADMIN, TENANT_ADMIN, CUSTOMER_USER), tenant scoping for every query | F6, Entity |
| `core-auth` | Login, JWT and refresh (rotating, revocable), lockout, password policy, activation and reset links, optional 2FA (TOTP, D5) | AUTH.md, unk_79e9 |
| `entities` | Devices, credentials, device and asset profiles, assets, entity views, relations, attributes | F1, Screens N8–N13 |
| `telemetry` | Time series write and read, latest values, TimescaleDB hypertable, compression and retention jobs | F2, unk_f1ac |
| `transport-mqtt` | Netty MQTT 3.1.1/5: token auth, telemetry, attributes, RPC topics | Device API |
| `transport-http` | `/api/v1/{token}/telemetry`, attributes, RPC | Device API |
| `rule-engine` | Rule chains and metadata, the in-scope node set (§7), debug events | F3 |
| `alarms` | Alarm lifecycle (create, ack, clear), alarm rules (Cloud-style editor) | F3, unk_e363, unk_9f00 |
| `calc-fields` | Calculated fields (script/simple), argument resolution, output to telemetry or attributes | F4 |
| `dashboards` | Dashboards, widget types and bundles, home dashboard, public share (§9) | F5, unk_edb4 |
| `ws` | `/api/ws` subscription manager (WEBSOCKET.md) | WebSocket |
| `notifications` | Inbox, bell counters, rule/target/template (minimal: in-app and email) | F3 |
| `audit` | Audit log of create/update/delete, logins and RPC; cannot be switched off from the UI | Security |
| `resources` | Images, JS library, files | N25–N28 |
| `ops` | Health, metrics (Micrometer/Prometheus), API usage page, rate limits | N38 |

## 5. Data and storage

**Entities** live in normal PostgreSQL tables. Every table carries `tenant_id`, and `customer_id` where it applies. UUIDs are time-based, as in CE.

**Telemetry:**

- `ts_kv(entity_id, key_id, ts, bool_v, long_v, dbl_v, str_v, json_v)` is a TimescaleDB hypertable, with 1-day chunks.
- `ts_kv_latest` holds the most recent value per entity and key.
- Compression runs on chunks older than 7 days, segmented by `entity_id` and `key_id`, ordered by `ts`.
- A retention policy drops chunks older than 365 days. Per-tenant retention can be lowered but not raised past the limit.
- Continuous aggregates (1-hour, 1-day averages) for long-range charts. **Decision:** their retention defaults to 2 years.

**Sizing** (assumption: 4 keys per message, about 80 bytes per row including index):

| Item | Estimate |
|---|---|
| Raw rows | 34.6 M/day, 12.6 B/year |
| Raw, uncompressed | about 1 TB/year, which does not fit |
| Compressed | 50–100 GB/year (assumption: 10–20× compression for sensor data) |
| Uncompressed 7-day window | about 20 GB |
| Entities, audit, events, WAL | about 15 GB |
| **Total at one year** | **about 85–135 GB of 200 GB** |

M4 measures the real compression ratio with the simulator. If it comes in below 8×, the fallback is to shorten the uncompressed window to 2 days and the raw retention per tenant (owner decision at that point).

**Measured in M4** (OPERATIONS.md §9; dev PC, scaled, extrapolated): compression 21–34×, but uncompressed rows are
about 165 bytes, so the 7-day window is about 40 GB and the database at one year about 120–157 GB of 200 GB. The
assumptions above are kept as written; the revision and the open decisions (compression window, backup volume) are in
LEDGER `tvt_m4_sizing_revised` and `tvt_m1_backup_disk`.

**Memory** (8 GB):

| Component | Allocation |
|---|---|
| JVM | `-Xmx2560m` |
| PostgreSQL | `shared_buffers=2GB`, `effective_cache_size=4GB`, `work_mem=16MB` |
| nginx and the OS | about 1 GB |
| Headroom | about 1.5 GB |

## 6. Message path and back-pressure

1. **Transport.** It authenticates the device token, which is looked up by hash and cached for 5 minutes. It parses the JSON payload.
2. **Ingest queue.** A bounded in-process queue holds 50,000 messages.
   - MQTT QoS 1 PUBACK and the HTTP 200 are sent once the message is queued.
   - When the queue is full, MQTT stops reading from that connection (Netty auto-read off), so TCP back-pressure slows the device down, and HTTP returns 429.
3. **Rule engine.** A worker pool with one ordered lane per device runs the tenant's root rule chain. The default chain is Input → device profile → save time series / save attributes → (alarm rules, calculated fields) → message type switch.
4. **Telemetry writer.** It batches up to 1,000 rows or 200 ms into JDBC batch inserts. Target: 2,000 rows/s in bursts with p99 under 1 s.
5. **Event bus.** It publishes the saved values to the WebSocket subscription manager and to calculated fields.

**Delivery guarantee (assumption flagged in LEDGER.md):** at-most-once across a server crash. Messages still in the queue are lost on a hard crash. This is acceptable for a single node.

**Decision:** if you need at-least-once delivery, add a PostgreSQL-backed queue table. The cost is about 2× database write load.

## 7. Rule-engine node scope

**IN:**

| Category | Nodes |
|---|---|
| Filter | message type switch, script, switch, check fields presence, device/asset profile switch, entity type switch, alarm status filter |
| Enrichment | originator attributes/fields/telemetry, customer attributes, related entity data, tenant attributes, calculate delta |
| Transformation | script, change originator, rename keys, copy/delete key-value pairs, deduplication, to email, json path |
| Action | save time series, save attributes, delete attributes, create alarm, clear alarm, create/delete relation, log, rpc call request, rpc call reply, math function, generator, device state, message count, calculated fields and alarm rules |
| External | send email, send notification, REST API call, MQTT |
| Flow | rule chain, output, checkpoint, acknowledge |

**OUT:** AI request, AWS/GCP/Azure, Kafka, RabbitMQ, Twilio, Slack (planned after M10), report generation, push to edge, integration downlink, group nodes, custom table.

**Scripts:** TBEL, the CE expression language, runs in-process with time and memory limits. **Decision:** JavaScript is off by default.

## 8. Front end (ui-ngx fork)

- **Fork base:** `ui/` is ui-ngx at the CE tag matching the backend. Its LICENSE and NOTICE are kept. A `ui/PROVENANCE.md` table lists every changed CE file.
- **New code** goes under `ui/src/app/tvt/`, with Tanuvintech headers. Changed CE files get a `// Modified by Tanuvintech: <reason>` comment.
- **Screens** (as built; checked against CE 4.3.1.9 on 2026-12-24):
  - The menu, the entity screens, the alarm-rule and calculated-field dialogs are CE's own components, trimmed by
    `tvt/features.ts`.
  - The Home page is Tanuvintech's own design (docs/HOME.md). The M8 version followed the reference's card layout and
    was replaced on 2026-12-24.
  - The emulator page was not built.
- **Branding:**
  - The name "Tanuvintech", logo, favicon and colours are set in one theme file plus `assets/`.
  - The "Powered by" footer is removed.
  - No ThingsBoard name, logo or marketing text ships. A CI grep check (`tb-brand-check`) fails the build if any appears in `ui/dist`.
- **i18n:**
  - `en_US` is the default.
  - We add `ta_IN` using the CE locale-file mechanism.
  - The language switch lives in the user profile.
  - A CI check reports missing Tamil keys. Machine-drafted Tamil strings are marked for human review.
- **Removed from navigation:** everything marked OUT in LEDGER.md (AI Assistant, IoT Hub, Trendz, Edge, Integrations, Roles, Scheduler, Reports, Version control, Mobile apps, Billing).
- **Hidden behind feature flags:** the DECIDE items.

## 9. Security

The full design goes in SECURITY.md (M2). Summary:

- **Auth** follows AUTH.md:
  - JWT access tokens last 15 minutes. Refresh tokens last 7 days, rotate on every use, are revocable and stored hashed.
  - Passwords use BCrypt with cost 12. Accounts lock for 15 minutes after 5 failed logins in 15 minutes.
  - Login is rate-limited by IP and by user.
- **Tenant isolation:**
  - Every query is scoped by `tenant_id` and, for customer users, `customer_id`.
  - Cross-tenant access returns 404.
  - A dedicated integration test suite tries cross-tenant reads and writes on every endpoint in openapi.yaml.
- **Device credentials:** access tokens are stored hashed and shown once. MQTTS on 8883. **Decision:** plain MQTT on 1883 can be turned off.
- **Public dashboards** (design, unk_edb4): a per-tenant "public" customer, read-only, limited to the dashboards assigned to it, with a separate rate limit.
- **Secrets:** environment variables only (`.env.example` holds placeholders). Nothing secret in the UI bundle or in git. A `gitleaks` check runs in CI.
- **Headers** via nginx: HSTS, CSP, X-Frame-Options and Referrer-Policy. TLS 1.2+ only.

## 10. Testing and verification

| Level | Tooling | Gate |
|---|---|---|
| Unit | JUnit 5, Jasmine/Karma (UI) | Every module and component |
| Integration | Testcontainers (Postgres + Timescale), Spring Boot tests | Every REST endpoint we change, WebSocket flows, tenant isolation |
| Device API | Simulator (`simulator/`, Java or Node): MQTT + HTTP, 1,000 virtual devices | M4 load: 100 msg/s for 1 h, 500 msg/s bursts for 5 min; p99 ingest-to-WebSocket under 2 s |
| E2E | Playwright against `docker compose up` | Each flow F1–F6 |
| Security | Cross-tenant suite, ZAP baseline scan, dependency audit, gitleaks, brand check | M9 |
| Ledger | `tools/discovery/gen-ledger.js` plus a closure report | An obligation closes only with a linked test |

Every feature includes error handling, loading states, empty states and input validation, following the brief. These are part of each obligation's definition of done.

## 11. Milestones (one per session, each ends with tests, a commit and a CHANGELOG entry)

| M | Scope | Done when |
|---|---|---|
| M0 | Repo bootstrap: fork the CE server and ui-ngx at a pinned tag; PROVENANCE, NOTICE and headers; rebrand pass 1; CI (build, tests, brand check, gitleaks) | `docker compose up` starts a branded, empty platform locally |
| M1 | Production deploy: nginx + Let's Encrypt, Postgres 16 + Timescale tuning, `.env.example`, backups, seed config with demo credentials | Fresh server deploy documented in OPERATIONS.md; restore test passes |
| M2 | Auth and tenancy hardening (AUTH.md design), SECURITY.md, cross-tenant suite | All auth and isolation tests green |
| M3 | Entities parity: devices, credentials, profiles, assets, customers, users, relations, attributes (ledger Screens and REST rows) | F1 and F6 E2E green |
| M4 | Device API: MQTT/HTTP telemetry, attributes and RPC; DEVICE_API.md; simulator; load test; compression measured | Load targets met; sizing assumption confirmed or revised |
| M5 | WebSocket + dashboards + in-scope widget bundles; WIDGETS.md | Live chart updates under 2 s; F5 build E2E green |
| M6 | Rule engine node subset, alarms, notifications; RULE_NODES.md | F3 E2E green |
| M7 | Calculated fields + alarm-rule screens (rebuilt) | F4 E2E green; alarm-rule obligations closed |
| M8 | Tamil (`ta_IN`) complete, branding pass 2, Home page | Missing-key report empty; brand check clean |
| M9 | Ops: retention and compression jobs, backups, metrics, rate limits, audit; security review | OPERATIONS.md complete; ZAP and dependency audit clean |
| M10 | Hardening: ledger closure for IN items, performance re-run, docs complete (openapi, WEBSOCKET, DEVICE_API, RULE_NODES, WIDGETS, LEDGER, OPERATIONS, SECURITY), README | Every IN obligation is closed with a test or deferred with a recorded reason |

Phase 4 verification runs at the end of every milestone and again after M10.

## 12. Decisions needed from you

| # | Decision | My default |
|---|---|---|
| D1 | Backend source (§2) | **Option A: fork the CE server** |
| D2 | Gateways | IN (CE supports them; low extra cost) |
| D3 | OTA updates | OUT for v1 |
| D4 | SCADA symbols and packs | OUT for v1 |
| D5 | 2FA | IN (TOTP only) |
| D6 | Self registration and sign-up | OUT |
| D7 | Secrets storage | OUT (use environment variables) |
| D8 | Device provisioning by key/secret | IN |
| D9 | Settings tabs: Repository, Auto-commit, AI models | OUT |
| D10 | Per-tenant white labeling | OUT (build-time Tanuvintech branding only) |
| D11 | Ownership model ("Owner and groups", entity groups) | OUT: Tenant → Customer only, as in CE |
| D12 | Delivery guarantee (§6) | At-most-once, in-memory queue |
| D13 | Script engine | TBEL only; JavaScript disabled |
| D14 | Plain MQTT port 1883 | On (8883 also on) |
| D15 | Integrations + converters (F7) | OUT for v1 |

## 13. Open unknowns carried into the build

Each one is designed in this document and flagged in LEDGER.md. None is presented as observed.

| Unknown | Design here |
|---|---|
| Login/refresh/logout (high) | §9 + AUTH.md |
| Telemetry path (high) | §6 + DEVICE_API.md (M4) |
| Alarm-rule save shape | `alarms` module; the shape follows the CE reference where it exists, otherwise our own DTO, which the rebuilt UI uses |
| Alarm → notification at runtime | §7 nodes + `notifications` module |
| Public share | §9 |
