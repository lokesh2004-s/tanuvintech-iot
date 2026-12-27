# Security

This file covers how the Tanuvintech IoT Platform handles security as of M2: the threat model, how authentication
works, how tenants are kept apart, how secrets and HTTP headers are handled, the audit log, and what is out of
scope. It expands ARCHITECTURE.md §9.

Provenance follows LEDGER.md. Everything here is **designed (D)** for Tanuvintech on top of the CE 4.3.1.9 fork.
None of it was observed on the reference tenant: the reference login, refresh and logout requests were never
captured (`unk_79e942f7`). Wherever this file says "tested", it links the test that shows it.

## 1. Threat model

| Asset | Threat | Main controls |
|---|---|---|
| User accounts | Password guessing, credential stuffing | BCrypt cost 12, password policy, lockout, per-IP and per-user rate limits, TOTP 2FA (§2) |
| Sessions | Stolen access or refresh token | 15-minute access tokens, refresh rotation with reuse detection, revoked on logout and password change, refresh tokens stored only as hashes (§2) |
| Activation and reset links | Leaked mail or database read | Tokens stored as SHA-256 hashes, single use, valid at most 24 h (§2) |
| Tenant data | A user of tenant A reads or changes tenant B; a customer user reads another customer's data | CE tenant/customer scoping on every query, checked endpoint by endpoint in `TvtCrossTenantIsolationIT` (§3) |
| Device data | A forged device writes telemetry | Device access tokens, stored hashed and shown once (§4a, M3); MQTTS on 8883; plain MQTT 1883 can be turned off (D14) |
| Secrets | Secrets in git, images or the UI bundle | Environment variables only, `.env.example` placeholders, gitleaks in CI (§4) |
| Browser | XSS, clickjacking, downgrade | CSP, X-Frame-Options, HSTS, TLS 1.2+ (§5) |
| Accountability | Actions without a trace | CE audit log, plus lockout and refresh-reuse entries (§6) |
| Server | A tenant administrator's rule-chain script runs away or reaches outside | TBEL only, time and memory limits, node subset (§4c, M6) |

Attackers in scope: anonymous internet clients, users with valid accounts in another tenant or another customer,
and anyone holding a leaked token or a database dump. Out of scope: a compromised host or a compromised
sysadmin account. Sysadmins can read every tenant by design.

## 2. Authentication

The baseline is CE's JWT login, hardened. New code lives in `org.tanuvintech.server.security`. Changed CE files
carry a `Modified by Tanuvintech 2026` line and are listed in PROVENANCE.md.

### Requests

| Request | What it does |
|---|---|
| `POST /api/auth/login` `{username, password}` | Checks lockout and rate limits **before** the password. Returns `{token, refreshToken}`. With 2FA on, it returns a short pre-verification token and the client goes on with `/api/auth/2fa/*` |
| `POST /api/auth/token` `{refreshToken}` | Uses the refresh token once and returns a **new** pair in the same session |
| `POST /api/auth/logout` | Revokes every refresh token of the session. Access tokens of the session stop working within a second (CE's token-outdating cache) |
| `POST /api/auth/changePassword`, `POST /api/noauth/resetPassword` | Revokes **all** of the user's refresh tokens and sessions. The change response carries a fresh pair for the caller |

### Tokens

- **Access token:** HS512 JWT, valid 900 s, issuer `tanuvintech`. CE generates a random signing key at install and
  keeps it in the database. The `JWT_TOKEN_SIGNING_KEY` default in `thingsboard.yml` is never used as a key.
- **Refresh token:** JWT, valid 604,800 s (7 days). Each one is recorded in table `tvt_refresh_token`. Only its
  SHA-256 hash is stored (`h1$` + base64url), with the session id (the family), the user, and when it was created,
  used, expires or was revoked.
- **Rotation:** every refresh marks the presented token used and issues a new pair in the same family.
  - A **used** token presented again is reuse, which suggests theft. The whole family is revoked, every access token
    of that session stops working, and an audit entry is written.
  - One exception: a token reused within `TVT_SECURITY_REFRESH_REUSE_GRACE_SECONDS` (default 10) is refused but does
    not revoke the session, so two tabs refreshing at once don't log each other out (`tvt_m2_refresh_reuse_grace`).
    The tabs of a browser take turns and share the new pair, and a refused tab uses the pair the other one got. If the
    answer to a refresh is lost on the network, the user has to sign in again.
  - Unknown, expired, revoked or wrong-session tokens are refused with 401.
  - Expired rows are deleted one day after they expire.
- If the token store is missing, refresh **fails closed**.

### Passwords

- BCrypt with cost 12 (`TVT_SECURITY_BCRYPT_STRENGTH`). Older hashes (CE's cost 10) are re-hashed at the next
  successful login.
- Policy: at least 10 characters (`TVT_SECURITY_MIN_PASSWORD_LENGTH`) and at most 72 (BCrypt's limit). Admins may make
  it stricter (character classes, reuse history) in Security settings, but not weaker.
- **Activation and reset links:** the token in the link is random and stored only as a SHA-256 hash. It works once
  and is valid at most 24 h (`TVT_SECURITY_LINK_TTL_HOURS`). "Display activation link" issues a new token, so the
  mailed link stops working. Activation and reset answers do not reveal whether an email exists.
- **Where links point:** to the configured public address, never to the `Host` header of the request, which an
  attacker can forge. Both compose files set `TVT_BASE_URL` (production: `https://TVT_DOMAIN`). A base URL in the
  general settings wins only if "Prohibit to use hostname from the client request headers" is ticked there. The server
  does not start with a malformed value.

### Lockout and rate limits (`LoginGuard`)

| Control | Default | Variable |
|---|---|---|
| Lockout: failures per username in a 900 s window | 5 → locked 900 s | `TVT_SECURITY_LOCKOUT_MAX_FAILURES`, `..._WINDOW_SECONDS`, `..._DURATION_SECONDS` |
| Lockout: failures per client IP | 20 → locked 900 s | `TVT_SECURITY_LOCKOUT_IP_MAX_FAILURES` |
| Rate limit per client IP | 30 attempts / 60 s | `TVT_SECURITY_LOGIN_RATE_PER_IP` |
| Rate limit per username | 10 attempts / 60 s | `TVT_SECURITY_LOGIN_RATE_PER_USER` |

- Throttled or locked logins get **429** with `Retry-After`, before any password check.
- Usernames that don't exist are counted and locked exactly like real ones, so lockout reveals nothing about which
  accounts exist.
- The user lockout is temporary. CE's permanent "disable after N failures" is set to 0 by the baseline, so an attacker
  cannot disable an account for good.
- The client IP is the one nginx saw: nginx overwrites `X-Forwarded-For` with `$remote_addr`, so a client cannot spoof
  it.
- `TVT_SECURITY_LOGIN_RATE_EXEMPT_IPS` skips the rate limits, never the lockout. It is meant for test harnesses and
  stays empty in production.
- The state is in memory, which is exact for the single server in §3 (`tvt_m2_login_state_in_memory`).

### Two-factor authentication (D5)

- TOTP is the only provider (issuer `Tanuvintech`). SMS, email and backup-code providers cannot be saved; the API
  answers 400.
- 2FA is opt-in per user (not enforced).
- The verification code check is limited to 5 per 900 s. Ten failed verifications lock the user, which is CE
  behaviour; an administrator unlocks them.

### Security baseline

- `SecurityPolicy` holds the limits above. `SecurityBaseline` writes them into the stored security, JWT and 2FA
  settings at every start (`TVT_SECURITY_BASELINE_APPLY_ON_START`).
- Saving weaker settings through the API or UI is refused with 400 ("Security baseline: …").
- Impersonation (`/api/user/{id}/token`, "Login as") is off: `security.user_token_access_enabled=false`.

### Tests

[`TvtAuthHardeningIT`](../backend/application/src/test/java/org/tanuvintech/server/it/TvtAuthHardeningIT.java) runs
against TimescaleDB in Testcontainers. It covers:

- baseline lifetimes and issuer;
- expired access and refresh tokens;
- rotation, and reuse revoking the session (with the audit entry);
- logout;
- password change revoking other sessions;
- hashed storage of refresh tokens;
- lockout, unknown-user lockout and unlock;
- the per-IP and per-user 429 limits;
- BCrypt cost 12 and the upgrade from cost 10;
- the password policy;
- hashed, single-use and expiring activation and reset links;
- a reset link that ignores a forged `Host` header;
- API keys being off;
- the full TOTP enrolment and login, with SMS refused;
- impersonation being off.

[`TvtVerificationFixesIT`](../backend/application/src/test/java/org/tanuvintech/server/it/TvtVerificationFixesIT.java)
runs with the default 10 s and covers a replayed refresh token and four simultaneous refreshes. Two browser tabs are
covered by [`verification-fixes.spec.ts`](../tests/e2e/specs/verification-fixes.spec.ts).

The unit tests are `LoginGuardTest`, `RefreshTokenServiceTest` and `SecurityPolicyTest`.

## 3. Tenant isolation

- CE scopes every entity by `tenant_id`, and customer users additionally by `customer_id`. The permission checker
  (`AccessControlService`) runs on every controller call before data is returned.
- Tanuvintech adds no roles (D11): there are sysadmins, tenant admins and customer users, as in CE.

### The cross-tenant suite

[`TvtCrossTenantIsolationIT`](../backend/application/src/test/java/org/tanuvintech/server/it/TvtCrossTenantIsolationIT.java)
reads `docs/openapi.yaml` and fails if any operation has no probe.

**Victim:** tenant 1 with customer C1. Fixtures: customer user, inactive user, device and asset assigned to C1, device
and asset profiles, dashboard, rule chain, calculated field, alarm, relation, telemetry key, widgets bundle and user
settings.

**Attackers**, each with a valid session: the tenant admin of tenant 2, a customer user of tenant 2, and a user of
another customer (C2) in tenant 1.

For every operation the fork serves (decided by Spring's own handler mapping):

- **Reads by id** must answer 403 or 404.
- **Lists and queries** may answer 200, but only with the caller's own data.
- **Writes** of the victim's entity (renamed to a marker) must answer 403 or 404, and the victim's entity must be
  unchanged afterwards.
- Every response is searched for the victim's ids and names, apart from ids the attacker sent itself.
- Operations the fork does not serve (seen on the 4.4.2 reference only, e.g. `/api/ai/*`, `/api/whiteLabel/*`) must
  answer 4xx without data.

Extra probes cover:

- deleting, unassigning and reading the telemetry of the victim's device;
- a create carrying the victim's `tenantId`, which lands in the caller's tenant;
- a calculated field or relation pointing at the victim's device;
- assigning the victim's device to a customer of tenant 2.

Results of the M2 run are below; the full table is written to `backend/application/target/tvt-cross-tenant-report.md`
(a CI artifact).

**M2 run (2026-12-09): 0 failures.** M3 re-run (2026-12-10): 0 failures over the same 219 probes; the fork now serves
58 operations, because M3 added the six `*/all` and `*/info/{id}` aliases (`TvtEntityInfoController`). Those answer
200 with the caller's own data only, or 403/404. These aliases, and `/api/dashboards/all` of M10, were removed on
2026-12-24; the same suite now probes the CE lists that clients use instead.

| | Count |
|---|---|
| Operations in docs/openapi.yaml | 73 |
| Served by the fork | 52 |
| Not served (observed on the 4.4.2 reference only, e.g. `/api/ai/*`, `*/all` lists, `/api/whiteLabel/*`): all answer 404 | 21 |
| Probes (operations × 3 attackers) | 219 |
| Extra probes | 14 |

- **Reads by id:** every one answers 403 or 404 for all three attackers. The only exceptions are the two shared
  profile infos for the same-tenant customer user, as described below.
- **Writes:** every write of a victim entity answers 403 or 404, and the entity was unchanged afterwards. This covers
  asset, customer, dashboard, device, device with credentials, device profile, rule chain, calculated field and user.
- **Lists, queries and "own" endpoints:** these answer 200 or 403 and contain none of the victim's ids or names.
- **Victim telemetry:** reading it answers 404 (other tenant) or 403 (other customer).
- **Other cross-tenant actions:** delete, unassign, re-assign to a tenant-2 customer, and a relation or calculated
  field pointing at the victim's device are all refused.
- **Spoofed tenant id:** a create carrying the victim's `tenantId` lands in the caller's own tenant.

### Known differences from the design

- **403, not 404:** ARCHITECTURE.md §9 says cross-tenant access returns 404. CE answers reads by id with **403** in
  most controllers. This confirms that a random UUID exists but leaks no data, so it is accepted and flagged
  (`tvt_m2_cross_tenant_403_vs_404`). The suite accepts either code.
- **Profiles are shared inside a tenant:** customer users of the same tenant can read device and asset profile
  *infos* (name, image, default dashboard), because they need them for their own devices. This is CE design. The
  suite allows these reads for the same-tenant attacker only and still checks that no customer data leaks.
- **Widget bundles are shared inside a tenant:** customer users can list their tenant's widget bundles, because their
  dashboards need the widgets. This is CE design. Bundles are tenant markers only: the other tenant never sees them.

## 4. Secrets

- Secrets come only from environment variables (D7). `deploy/.env.example` holds placeholders. The real `deploy/.env`
  is gitignored.
- The seed sysadmin password is read once at install (M1). The production entrypoint refuses demo credentials.
- The JWT signing key is random per installation, stored in the database and never in the image.
- The database stores only hashes of passwords (BCrypt), refresh tokens, activation and reset tokens, and device
  access tokens (SHA-256, §4a).
- gitleaks runs in CI on the whole history (`.gitleaks.toml`). Nothing secret is in the UI bundle.
- CE's "Secrets storage" screen and API (N32) are OUT (D7).
- M6: the SMTP server and its password come only from `TVT_MAIL_*` (OPERATIONS.md "Outgoing mail"). The CE mail
  settings in the database are ignored, `GET /api/admin/settings/mail` never returns the password, saving mail
  settings is refused, and a *send email* rule node cannot carry its own SMTP server or password.

## 4a. Device credentials (M3)

Design, not observed on the reference (it shows the token in plain text). Closes `tvt_m2_device_token_hashing`.

**At rest.** `device_credentials.credentials_id` holds `h1$` + base64url(SHA-256(token)) for access tokens
(`DeviceAccessTokens`, the same scheme as refresh tokens). Tokens written before M3 are hashed on every start
(`DeviceTokenHashMigration`, idempotent); devices keep working with the same token. X.509 (certificate hash), MQTT
basic and LwM2M credentials keep CE behaviour.

**Lookup.** The transports hash the presented token and look it up by hash (`DeviceCredentialsServiceImpl`). The cache
is keyed by the stored id, so no plaintext token is a cache key. Presenting the stored hash itself is refused.

**Format.** A token chosen by a user (UI, API, CSV import, provisioning request) must be 16–256 characters of
`A-Z a-z 0-9 - _ . ~`, so it is safe in URLs, shell commands, JSON and YAML. Generated tokens are 24 characters from
`SecureRandom` (server) or `crypto.getRandomValues` (UI); CE used non-cryptographic generators.

**Shown once.** When a token is set, its plaintext is kept in server memory only (`DeviceTokenRevealStore`), for the
user who set it, until the first of:

- that user closes the dialog that showed it (`DELETE /api/device/{id}/credentials/reveal`);
- `TVT_DEVICE_TOKEN_REVEAL_SECONDS` (default 300) pass;
- the token is replaced, the device deleted, or the server restarted.

Meanwhile `GET /api/device/{id}/credentials`, `GET /api/device-connectivity/{id}` and the gateway docker-compose
download show the plaintext to that user only. Everyone else, and that user afterwards, gets:

- in credentials: a mask `tvt-hidden:` + 8 characters of the hash. Sending the mask back unchanged keeps the token
  (what the "Manage credentials" dialog does on save); any other value replaces it.
- in commands and docker-compose: `YOUR_ACCESS_TOKEN`.

The stored hash never leaves the server. Losing a token means generating a new one.

**Provisioning (D8).** The device receives the plaintext of the token set in that request. A *pre-provisioned* device
cannot be given the token the administrator set (only its hash exists), so provisioning issues a fresh token and the
old one stops working (`tvt_m3_preprovisioned_token`).

**Tests.** `TvtEntitiesParityIT` (hash at rest, lookup, creator-only reveal, acknowledgement, mask round trip,
validation, replacement, gateway compose, migration, provisioning), `DeviceTokenRevealStoreTest`,
`DeviceAccessTokensTest`, and the F1 E2E (`tests/e2e/specs/f1-device-provisioning.spec.ts`).

**Not covered.** MQTT basic passwords are still stored as CE stores them, in `credentials_value`
(`tvt_m3_mqtt_basic_password`).

## 4b. Public dashboards (M5)

This is a design (ARCHITECTURE.md §9, flow F5). Nobody observed how the reference shares a dashboard publicly, so it
is not presented as observed (LEDGER `unk_edb4f1ce`).

**Model (CE, kept).** Each tenant has one hidden *public customer*. "Make public" assigns a dashboard to it. Every
device, asset or entity view that the dashboard shows must be made public the same way, or it shows no data. The
public link is `/dashboard/{dashboardId}?publicId={publicCustomerId}`. Opening it signs in anonymously with
`POST /api/auth/login/public {publicId}`, which returns a short-lived token for a principal of type `PUBLIC_ID`
(authority `CUSTOMER_USER` on the public customer). "Make private" removes the assignment, and the next request with
the token fails.

**What Tanuvintech adds:**

- **Read-only.** A public session may only `READ`, `READ_ATTRIBUTES` and `READ_TELEMETRY`. CE also let it write
  attributes and telemetry, send RPC to devices and acknowledge or clear alarms on public entities. This is enforced
  in two places:
  - the permission layer (`DefaultAccessControlService`, via `PublicAccessGuard.allows`);
  - an HTTP guard on `/api/**` (`PublicAccessInterceptor`). It allows GET, HEAD and OPTIONS plus a short list of
    POST queries (`entitiesQuery`, `alarmsQuery`, relation queries). Anything else gets 403
    `{"errorCode":20,"message":"Public dashboards are read-only"}`. User lists and audit logs answer 403 as well. CE
    would answer them with an empty page, but a dashboard never needs them.
- **Its own rate limits**, separate from signed-in users:

  | Limit | Default | Env variable | Over the limit |
  |---|---|---|---|
  | Requests per client IP (per tenant) | 300 per 60 s | `TVT_PUBLIC_RATE_PER_IP` | 429 with `Retry-After`, errorCode 33 |
  | Requests per tenant | 3000 per 60 s | `TVT_PUBLIC_RATE_PER_TENANT` | same |
  | Public logins per IP | 60 per 60 s | `TVT_PUBLIC_LOGIN_RATE_PER_IP` | same |
  | WebSocket sessions per public customer, shared by every anonymous viewer of a tenant | 100 | `TVT_WS_MAX_SESSIONS_PER_PUBLIC_CUSTOMER` | error 4, then close 1008 |

- **Isolation.** A public session sees only what is assigned to its tenant's public customer. Another tenant's public
  dashboards and devices, non-public dashboards and devices of its own tenant, tenant lists and users all answer
  403 or 404. A non-public customer id is not accepted as a `publicId` (401).

**Embedding.** `frame-ancestors 'self'` and `X-Frame-Options: SAMEORIGIN` stop other sites from embedding a public
dashboard in an iframe. Share the link instead. Allowing embedding means changing the security headers
(`tvt_m5_public_embed`).

**Tests.** `TvtPublicShareIT` covers anonymous read, 12 write paths refused with nothing changed, isolation, both
rate limits, and the WebSocket scope and session budget. The F5 E2E is
`tests/e2e/specs/f5-dashboard-share.spec.ts`: it builds a dashboard with a live chart from simulator telemetry,
shares it, and checks it anonymously in a fresh browser context.

## 4c. Rule-engine scripts (M6)

- Tenant administrators write scripts that run inside the server. Only TBEL is accepted: the CE sandboxed expression
  language, which exposes an allowlist of helper functions and data types rather than arbitrary Java classes (R,
  not audited by Tanuvintech). JavaScript (which would need a separate
  executor) is refused on save, in *Test script* and at node start (`TVT_SCRIPTS_JS_ENABLED=false`).
- Each invocation is limited in time (`TVT_SCRIPT_TIMEOUT_MS`, 500 ms) and memory (`TVT_SCRIPT_MAX_MEMORY_MB`, 8 MB);
  after `TVT_SCRIPT_MAX_ERRORS` failures in a row the script is blocked. `TvtRuleNodeSubsetIT#tbelTimeAndMemoryLimitsHold`
  runs an endless loop and a memory hog through the script test endpoint.
- Nodes that send data out of the platform are limited to the REST call, MQTT, send email and send notification nodes
  (docs/RULE_NODES.md); cloud connectors, Kafka, RabbitMQ, SMS and Slack are not available.

## 5. Headers and transport

nginx sets these headers (`deploy/nginx/snippets/tvt-security-headers.conf`, M1):

- `Strict-Transport-Security: max-age=31536000; includeSubDomains`
- CSP with `default-src 'self'` and `frame-ancestors 'self'`. Scripts still need `'unsafe-inline' 'unsafe-eval'` for
  the widget engine (`tvt_m1_csp_unsafe_eval`). M5 checked this in a browser: all 20 in-scope widget bundles render
  under this CSP with no violations, and without `'unsafe-eval'` every widget fails (docs/WIDGETS.md).
- `X-Frame-Options: SAMEORIGIN`
- `X-Content-Type-Options: nosniff`
- `Referrer-Policy: strict-origin-when-cross-origin`
- a restrictive `Permissions-Policy`

Transport:

- TLS 1.2 and 1.3 only, with the Mozilla intermediate ciphers. HTTP redirects to HTTPS.
- The `Server` header shows no version.
- MQTTS on 8883 uses the same certificate.
- The API answers 429 with `Retry-After` for login throttling. Error bodies carry no stack traces.

## 5a. Rate limits (M9)

This is every limit in one place. Values are `capacity:seconds` token buckets; a list such as `20:1,600:60` means
every bucket must have room. All values are designed for 1,000 devices on one server, not observed on the reference.
A limit set by an environment variable applies after a restart.

| # | Limit | Default | Env variable | Over the limit | Test |
|---|---|---|---|---|---|
| 1 | Password logins per client IP | 30 / 60 s | `TVT_SECURITY_LOGIN_RATE_PER_IP` | 429 + `Retry-After` | `TvtAuthHardeningIT` |
| 2 | Password logins per username | 10 / 60 s | `TVT_SECURITY_LOGIN_RATE_PER_USER` | 429 + `Retry-After` | `TvtAuthHardeningIT` |
| 3 | Failed logins per username, then lock | 5 in 900 s → 900 s | `TVT_SECURITY_LOCKOUT_MAX_FAILURES`, `..._WINDOW_SECONDS`, `..._DURATION_SECONDS` | 429 + `Retry-After` | `TvtAuthHardeningIT` |
| 4 | Failed logins per client IP, then block | 20 in 900 s → 900 s | `TVT_SECURITY_LOCKOUT_IP_MAX_FAILURES` | 429 + `Retry-After` | `TvtAuthHardeningIT` |
| 5 | 2FA code checks per user | 5 / 900 s | baseline (`SecurityPolicy`) | 400, lock after 10 | `TvtAuthHardeningIT` |
| 6 | REST calls per tenant (signed-in users) | 6000 / 60 s | `TVT_RATE_REST_PER_TENANT` | 429 | `TvtOpsSecurityIT` |
| 7 | REST calls per customer | 3000 / 60 s | `TVT_RATE_REST_PER_CUSTOMER` | 429 | `TvtOpsSecurityIT` |
| 8 | Device messages per tenant (MQTT, HTTP, CoAP) | 1000 / 1 s and 60000 / 60 s | `TVT_RATE_DEVICE_MSG_PER_TENANT` | HTTP 429 + `Retry-After`; MQTT CONNACK "rate exceeded" or disconnect | `TvtOpsSecurityIT` |
| 9 | Device data points per tenant | 5000 / 1 s and 300000 / 60 s | `TVT_RATE_DEVICE_DATAPOINTS_PER_TENANT` | same | (same code path as 8) |
| 10 | Device messages per device | 20 / 1 s and 600 / 60 s | `TVT_RATE_DEVICE_MSG_PER_DEVICE` | same | `TvtOpsSecurityIT` |
| 11 | Device data points per device | 100 / 1 s and 3000 / 60 s | `TVT_RATE_DEVICE_DATAPOINTS_PER_DEVICE` | same | (same code path as 10) |
| 12 | Ingest back-pressure (queue full) | 50000 messages | `TVT_INGEST_QUEUE_CAPACITY`, `TVT_INGEST_RESUME_RATIO`, `TVT_INGEST_RETRY_AFTER_SECONDS` | HTTP 429 + `Retry-After`; MQTT stops reading | `TvtDeviceApiIT` |
| 13 | Public dashboard requests per client IP (per tenant) | 300 / 60 s | `TVT_PUBLIC_RATE_PER_IP` | 429 + `Retry-After`, errorCode 33 | `TvtPublicShareIT` |
| 14 | Public dashboard requests per tenant | 3000 / 60 s | `TVT_PUBLIC_RATE_PER_TENANT` | same | `TvtPublicShareIT` |
| 15 | Public logins per client IP | 60 / 60 s | `TVT_PUBLIC_LOGIN_RATE_PER_IP` | same | `TvtPublicShareIT` |
| 16 | WebSocket sessions per user | 10 | `TVT_WS_MAX_SESSIONS_PER_USER` | error 4, close 1008 | `TvtWebSocketIT` |
| 17 | WebSocket sessions per public customer | 100 | `TVT_WS_MAX_SESSIONS_PER_PUBLIC_CUSTOMER` | error 4, close 1008 | `TvtPublicShareIT` |
| 18 | Subscriptions per WebSocket session | 200 | `TVT_WS_MAX_SUBSCRIPTIONS_PER_SESSION` | error on that command | `TvtWebSocketIT` |
| 19 | Entities per WebSocket data page | 1024 | `TVT_WS_MAX_ENTITIES_PER_PAGE` | page size capped | `TvtWebSocketIT` |
| 20 | WebSocket queue per session | 1000 messages | `TB_SERVER_WS_DEFAULT_QUEUE_MESSAGES_PER_SESSION` (CE) | session closed | CE |
| 21 | Metrics endpoint | bearer token only | `TVT_METRICS_TOKEN` | 401 / 404 (§5b) | `TvtOpsSecurityIT` |

Sizing of 8–11: the design load is 100 msg/s from 1,000 devices (0.1 msg/s each) with bursts of 500 msg/s
(ARCHITECTURE.md §5, OPERATIONS.md §9). The tenant limits are twice the burst; the device limits allow 100 times a
device's design rate, so only a faulty or hostile device is stopped.

How 6–11 are applied. They live in CE's tenant profile, as in CE; CE ships the default profile with them empty (no
limit). `TvtRateLimitBaseline` writes the env values into the **default** tenant profile at start
(`TVT_RATE_LIMITS_APPLY_ON_START`):

- `fill` (default) sets only limits that are empty, so a value an administrator saved on the Tenant profiles page wins;
- `force` overwrites the default profile's limits with the env values;
- `off` leaves the profile alone.

Other tenant profiles are not touched. A tenant that needs more (a busy tenant) gets its own profile in the UI, as in
CE. A message limit (rows 8 and 10) sets two CE fields with the same value, because CE counts telemetry messages and
other messages (attributes, RPC replies, claims) in separate buckets. Gateway connections and the devices behind
them have their own CE fields, which stay empty: they count toward the tenant limits only. The change reaches the transports through CE's tenant-profile notification within a few seconds. Rows 8–11 are the CE
`transport*RateLimit` fields. The HTTP device API answers **429** with `Retry-After: 1` on a hit; CE answered 500
(changed in `DeviceApiController`, marked). MQTT keeps CE behaviour.

Not enabled:

- CE's per-IP transport block (`TB_TRANSPORT_IP_RATE_LIMITS_ENABLED`) stays off. Device tokens are 24 random
  characters (§4a), so guessing one is not practical. Behind NAT many devices share one IP, so blocking by IP would
  hurt real devices (`tvt_m9_transport_ip_limits_off`).
- CE's WebSocket subscription rate limits (`TB_SERVER_WS_SUBSCRIPTIONS_PER_*_RATE_LIMIT`) stay empty. Rows 16–19 cap
  the same resources.

## 5b. Metrics endpoint (M9)

`/actuator/prometheus` is the only actuator endpoint exposed (`METRICS_ENDPOINTS_EXPOSE=prometheus`).

- It needs `Authorization: Bearer $TVT_METRICS_TOKEN` (`TvtMetricsAccessFilter`, constant-time compare). A user's JWT
  does not work.
- With no token set, every `/actuator` path answers 404. A token shorter than 32 characters stops the server at start.
- nginx answers 404 for `/actuator` from outside, whatever the token. Prometheus scrapes `tvt-server:8080` on the
  internal Docker network (OPERATIONS.md §13).
- Grafana (optional profile) listens on `127.0.0.1` only. Reach it through an SSH tunnel.

## 5c. Containers (M9)

`deploy/docker-compose.prod.yml` applies these to every service:

- `no-new-privileges`;
- `cap_drop: [ALL]`, with only the capabilities each image needs to start back (`cap_add` in the file: for example
  nginx needs `NET_BIND_SERVICE`, `SETUID` and `SETGID` to bind 80/443 and drop to its worker user);
- memory limits and log size caps (M1).

| Service | User at run time | Root filesystem |
|---|---|---|
| `tvt-server` | `tvt` (uid 799) | read-only, with a 512 MB `/tmp` tmpfs |
| `postgres` | `postgres` after the image entrypoint drops root | writable (the image writes its config at first start) |
| `nginx` | workers as `nginx`; master as root, to bind 80/443 and read the certificates | writable (`envsubst` writes the config at start) |
| `backup` | root: it prunes and checks the WAL archive that PostgreSQL (uid 70) writes | writable |
| `cert-init`, `certbot` | root, to write the certificate files with uid 799 ownership | writable |
| `prometheus`, `grafana` | `nobody`, `grafana` (image defaults) | read-only (Prometheus); writable (Grafana) |

Read-only for the other services is not done: each image writes its own config at start
(`tvt_m9_container_readonly_partial`). `tests/deploy/smoke-tls.sh` checks the hardening of the running stack.

## 6. Audit log

CE's audit log records:

- creates, updates and deletes of entities;
- assignments;
- credential changes;
- logins and logouts;
- RPC calls.

M2 adds or relies on these entries:

| Event | Entry |
|---|---|
| Failed login | `LOGIN` failure with the reason (CE) |
| Account locked by `LoginGuard` | `LOCKOUT` for the user (written once, when the lock starts) |
| Refresh-token reuse | `LOGIN` failure "Refresh token reuse detected; the session was revoked" |

M9 adds:

| Event | Entry |
|---|---|
| System settings saved (general, security, JWT, 2FA) | `UPDATED` on a settings entity named by the key, the saved JSON with every password, secret, token, signing key, private key, API key or credential field replaced by `***` |
| Refused settings save (security baseline, mail from the environment) | the same entry with status `FAILURE` and the reason |
| Notification rules, targets and templates | `ADDED`, `UPDATED`, `DELETED` (added to the audit mask) |

`TvtOpsSecurityIT` checks logins, failed logins, `ADDED`, `UPDATED`, `CREDENTIALS_UPDATED` (the new token is not in
the entry), `RPC_CALL`, `DELETED` and the settings entries, and reads them back over the entity's audit endpoint.

- **Scope.** Entries are scoped by tenant like every other entity; the isolation suite checks the audit endpoints.
  System settings entries belong to the system tenant. CE has no audit page for the system administrator, so read
  them with SQL (`tvt_m9_sysadmin_audit_no_ui`):
  `select to_timestamp(created_time/1000), entity_name, action_status, action_data from audit_log where tenant_id = '13814000-1dd2-11b2-8080-808080808080' order by created_time desc limit 20`.
- **Cannot be turned off.** There is no switch in the UI and no endpoint for it (`TvtOpsSecurityIT#noEndpointCanSwitchTheAuditLogOff`).
  The server refuses to start when `audit-log.enabled` is false or when any in-scope entity type is not audited
  (`DeploymentGuard`).
- **Retention.** Weekly partitions; whole partitions older than `TVT_AUDIT_RETENTION_SECONDS` (default 31,536,000 =
  365 days; CE kept them forever) are dropped by the daily clean-up. `0` keeps them forever.

## 7. Out of scope

| Item | Status |
|---|---|
| Hashing device access tokens and showing them once | **Done in M3** (§4a) |
| Hashing MQTT basic passwords | Not done (`tvt_m3_mqtt_basic_password`) |
| Impersonation ("Login as") | Off |
| OAuth 2.0 / SSO | OUT (N30) |
| Self registration and sign-up | OUT (D6) |
| Secrets storage screen | OUT (D7) |
| API keys and personal access tokens | Not provided. CE's endpoints are removed and the `ApiKey` sign-in is not registered, so a key left in the `api_key` table by an older build no longer works. Delete such rows: CE stored them in clear text (OPERATIONS.md §7.1) |
| Custom roles and entity groups | OUT (D11) |
| SMS, email and backup-code 2FA | OUT (D5: TOTP only) |
| Shared login state for several servers | Not needed for one server (`tvt_m2_login_state_in_memory`) |
| ZAP scan, dependency audit, secrets scan, container hardening | **Done in M9** (§5c, §8) |

## 8. Security review results (M9, 2026-12-12)

No high or critical finding is left without a fix or a recorded reason. Re-run these before each release: the
databases behind them change daily.

### 8.1 OWASP ZAP baseline

`zap-baseline.py` (passive scan, spider 3 minutes, not signed in) against the production stack of
`tests/deploy/smoke-tls.sh` with `KEEP=1`: 61 rules passed, 0 failed, 7 warned. **No high alert.** The medium alerts
are all about the Content-Security-Policy:

| Alert | Risk | Decision |
|---|---|---|
| CSP `script-src 'unsafe-eval'` and `'unsafe-inline'` | Medium | Accepted: the widget engine compiles widget code in the browser; without `'unsafe-eval'` every widget fails (§5, `tvt_m1_csp_unsafe_eval`) |
| CSP `style-src 'unsafe-inline'` | Medium | Accepted: Angular Material and the widgets set inline styles |
| CSP wildcard: `img-src https:`, `connect-src https: wss:` | Medium | Accepted: map widgets load tiles and styles from hosts the dashboard author chooses, and widgets may call external APIs (`tvt_m9_csp_https_sources`) |
| Cross-Origin-Opener, -Embedder and -Resource-Policy missing | Low | Not set: they would block map tiles and other cross-origin widget content |
| Dangerous JS functions, timestamps in the bundles | Low | Same cause as `'unsafe-eval'`; the timestamps are constants in libraries |

**Re-run in M10 (2026-12-12)** on the M10 images: the same result, 61 rules passed, 0 failed, the same 7 warnings.

A signed-in active scan was not run. The API behind the login is covered by the integration tests (§3, §5a, §6).

### 8.2 Dependencies and images

Trivy 0.67.2 on the shipped images (including the server jar) and on `ui/yarn.lock`, in M9. M10 changed no dependency
and did not repeat this scan. High and critical counts, before
and after the M9 updates:

| Target | Before (critical / high) | After | What changed, what is left |
|---|---|---|---|
| `ui/yarn.lock` | 1 / 3 | 0 / 0 | cross-spawn 7.1.2, dompurify 3.5.1 |
| `tvt-server` (image and jar) | 4 / 3 | 4 / 0 | Ubuntu updates at build; left: Spring (below) |
| `tvt-web` | 1 / 71 | 0 / 0 | nginx 1.30.9, Alpine updates at build |
| `tvt-backup` | 7 / 446 | 1 / 25 | TimescaleDB 2.32.3 (PostgreSQL 16.16); left: `gosu` |
| `postgres` (upstream image) | 7 / 446 | 1 / 28 | the same image; left: `gosu`, busybox |
| `tvt-certbot` | 0 / 4 | 0 / 1 | Alpine updates, setuptools removed; left: pip's own copy |
| Prometheus (optional) | 4 / 108 | 0 / 0 | v3.13.7 |
| Grafana (optional) | 15 / 190 | 0 / 10 | 12.4.17 |

Accepted, with the reason:

| Finding | Why it is not reachable here | Ledger |
|---|---|---|
| Spring Framework 6.2.19: CVE-2026-47884 (`XsltView`), CVE-2026-47890 (SSE view fragments), CVE-2026-47892 (WebFlux functional endpoints) | The fix is only in Spring 7.0.9, which needs Spring Boot 4 and does not fit CE 4.3.1.9. A search of the server source finds no `XsltView`, server-sent events or functional endpoints | `tvt_m9_spring_cves` |
| Go standard library in `gosu` (postgres and backup images) | `gosu` only switches the user when the container starts; it opens no network connection and parses no outside data | `tvt_m9_image_cves` |
| busybox CVE-2026-140044 (postgres, Grafana), OpenSSL, tempo and openfga (Grafana) | The pinned upstream images do not have the fixes. PostgreSQL has no published port; Grafana is optional and listens on loopback only | `tvt_m9_image_cves` |
| setuptools 70.3.0 vendored inside pip (certbot image) | Used only by `pip install`, which never runs in the container | `tvt_m9_image_cves` |
| DOMPurify 3.4.14 inside the HugeRTE editor: CVE-2026-144292 (found by hand; a lockfile scan does not see it) | It applies only with `SAFE_FOR_TEMPLATES`, which neither HugeRTE nor the shipped bundle sets | `tvt_m9_hugerte_dompurify` |

Medium and low findings were not assessed one by one.

### 8.3 Secrets

gitleaks over the full git history: no leaks (M9, and again in M10). Secrets come from the environment only (§4).
