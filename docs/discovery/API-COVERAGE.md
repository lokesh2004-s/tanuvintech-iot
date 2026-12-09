# API coverage: static bundle vs observed traffic

Generated 2026-12-09 from:

- **Static:** the UI's 58 loaded scripts (REA `analyze_web_bundle`, evidence `ev_85bb5dcdf681…`). No source maps were fetched and no code was executed.
- **Observed:** 77 endpoints in [api-observed.json](api-observed.json), from controlled replays of the owner's tenant.

Full lists: [api-static-vs-observed.json](api-static-vs-observed.json).

| | Count |
|---|---|
| Distinct `/api/...` strings in the bundle (normalised) | 155 |
| Observed endpoints | 77 |
| Observed endpoints matched to a static string (exact or base path) | 41 |
| Observed endpoints with no static string (built at runtime from pieces) | 36 |
| Static strings never observed | 107 |

## Why the static tool's own comparison wasn't used

`compare_static_and_observed_endpoints` requires HAR evidence. The captures here are browser-scenario records, so the comparison was done locally with prefix matching. Static paths are often base paths that the code extends at runtime.

## Static-only groups and what they mean for scope

These areas were not exercised in Phase 1, so they appear only as static strings.

| Area | Example static paths | Phase 2 scope note |
|---|---|---|
| Auth / sign-up / password | `/api/auth/login`, `/api/noauth/resetPasswordByEmail`, `/api/noauth/signup` | Login and reset: **in scope**. Sign-up: decide. |
| 2FA | `/api/2fa/settings`, `/api/2fa/providers` | Optional (decide) |
| OAuth2 | `/api/oauth2/client`, `/api/oauth2/config/template` | Out of scope by default |
| Notifications center | `/api/notification/{rule,target,template,request,settings}` | In scope (minimal) |
| Entity views / relations | `/api/entityView(s)`, `/api/relation` | In scope |
| Alarms | `/api/alarm`, `/api/alarmsQuery/find` | In scope |
| Widgets | `/api/widgetType`, `/api/widgetsBundle` | In scope |
| OTA | `/api/otaPackage` | Decide |
| Integrations / converters | `/api/integration`, `/api/converter` | Out of scope by default (PE) |
| Roles / groups | `/api/role`, `/api/groupPermission`, `/api/entityGroup` | Out of scope by default (PE RBAC) |
| Scheduler / reports | `/api/schedulerEvent`, `/api/reportTemplate`, `/api/v2/report/*` | Out of scope by default (PE) |
| White labeling | `/api/whiteLabel/*` | Replaced by build-time branding |
| Version control | `/api/entities/vc/*` | Out of scope by default |
| Edge / agents | `/api/edge*`, `/api/agent/app*` | Out of scope |
| Trendz / AI / IoT Hub | `/api/trendz/*`, `/api/ai/*`, `/api/iot-hub/*` | Out of scope |
| Billing / tenant subscription / cloud | `/api/billing/*`, `/api/tenant/subscription/*`, `/api/cloud/*` | Out of scope (hosted-service only) |
| Images / resources / secrets | `/api/image`, `/api/resource/upload`, `/api/secret` | Images and resources: in scope. Secrets: decide. |

## Gaps that stay open

These are listed in LEDGER.md.

- **Telemetry and attribute read/write paths:** none in either set. The device panels showed only empty states, and the strings are probably built at runtime. The Tanuvintech design follows the CE reference (R) and is flagged as designed.
- **Alarm-rule save:** only `/api/alarm` and the `triggerConfig.*` field names appear statically. The save request is still an open unknown.
- **Token refresh and logout:** no static string found in the loaded scripts.
