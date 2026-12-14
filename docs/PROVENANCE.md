# Provenance: server (`backend/`)

| | |
|---|---|
| Upstream | ThingsBoard Community Edition, <https://github.com/thingsboard/thingsboard> |
| Tag | `v4.3.1.9` |
| Commit | `d13c25a6f73880a6a4cd65fe5bcac981cda822b7` |
| License | Apache-2.0 (`backend/LICENSE`); all 8,357 SPDX headers at this tag are Apache-2.0 |
| Imported | 2026-12-09, milestone M0 |
| UI | same tag, see [ui/PROVENANCE.md](../ui/PROVENANCE.md) |

## Why 4.3.1.9 and not 4.4.x

The reference tenant runs 4.4.2, but every ThingsBoard tag from 4.4.0 on ships a **BUSL-1.1** `LICENSE`
(3,690 files at v4.4.2 carry `SPDX-License-Identifier: BUSL-1.1`), and its use grant requires keeping the
ThingsBoard name, logo and "Powered by" credit. 4.3.1.9 is the newest Apache-2.0 tag. Nothing from 4.4.x is used.
Consequences are flagged in LEDGER.md: `tvt_m0_fork_base` (4.4.2 observations vs 4.3.1.9 base) and
`tvt_m0_upstream_license` (no upstream merges after 4.3.x).

No proprietary PE/Cloud source is used. Upstream has no NOTICE file; the root `NOTICE` is ours.

## Rules

- Upstream files keep their SPDX header. A changed upstream file gets a `Modified by Tanuvintech[ 2026]: <reason>`
  comment and a row below. New files carry the Tanuvintech header and live under `org.tanuvintech.*`;
  the license-header check (`mvn com.mycila:license-maven-plugin:check`) enforces both headers.
- Regenerate the tables with `py -3 tools/provenance/diff-upstream.py <upstream-checkout> backend`
  (exit code 1 if a changed file has no documented reason).

## Removed from the upstream tree

| Path | Why |
|---|---|
| `ui-ngx/` | Moved to `ui/` (separate build, served by nginx) |
| `msa/` | Cluster Docker images and black-box tests (clustering is a non-goal) |
| `monitoring/` | Separate monitoring service |
| `transport/` | Standalone transport microservices; the monolith keeps `common/transport/*` |
| `edqs/` | Standalone EDQS service; the monolith keeps `common/edqs` |
| `docker/` | Upstream cluster compose files; ours is `deploy/` |
| `img/` | Upstream logos used by the upstream README |
| `.github/`, `README.md`, `TEST_FAST.md`, `security.md`, `pull_request_template.md` | Upstream project docs and CI that name upstream contacts |
| `application/src/main/java/org/thingsboard/server/controller/ApiKeyController.java`, `ApiKeyControllerTest.java`, `ApiKeyAuthenticationProviderTest.java` | API keys are not provided (docs/SECURITY.md section 7) |

**Not committed** (the repository never commits certificates; `.gitignore` `*.pem`/`*.key`/...): upstream sample
and test certificates under `application/src/main/data/certs/`, `application/src/test/resources/{coap,lwm2m/credentials,provision}/`,
`rule-engine/rule-engine-components/src/test/resources/pem/`. CE tests that use them cannot run from a clean checkout.
The Tanuvintech suites do not need them: `TvtIntegrationTestBase` switches the LwM2M test credentials off.

**Kept but disabled** (removal is not low-risk because the monolith links them): CoAP, LwM2M and SNMP transports,
Edge RPC, Cassandra/Kafka code paths (unused with TimescaleDB + in-memory queue), the upstream update check,
the community-grant licence client, the IoT Hub client (contacted only from its OUT screen), `packaging/`
(Maven resource filtering still reads it), `rest-client` (compile dependency of `application`).

## Modified upstream files

| File | Reason |
|---|---|
| `pom.xml` | Monolith-only module list; deb/rpm/zip packaging skipped; second license-header set for `org.tanuvintech`; M10: builds without a `.git` folder |
| `application/pom.xml` | UI no longer bundled into the jar; gradle (deb/rpm) and assembly (zip) plugins removed |
| `application/src/main/java/org/thingsboard/server/ThingsboardServerApplication.java` | Component scan includes `org.tanuvintech.server` |
| `application/src/main/java/org/thingsboard/server/service/install/DefaultSystemDataLoaderService.java` | First sysadmin from the seed config, not hard-coded upstream credentials; BCrypt cost 12 (M2); encoder bean made static so a fresh install gets the configured strength (M4) |
| `application/src/main/resources/thingsboard.yml` | TimescaleDB defaults; CoAP/LwM2M/SNMP/Edge, update check and community grant off; new `tvt:` section; M2: 15-min access tokens, issuer `tanuvintech`, impersonation off, `tvt.security` section; M4: `tvt.ingest` section, device-credential cache TTL 5 minutes; M5: WebSocket ping timeout 90 s, `tvt.ws`, `tvt.public`, `tvt.widgets`, `tvt.map` sections |
| `application/src/main/java/org/thingsboard/server/config/CryptoConfig.java` | M2: BCrypt cost 12 (`tvt.security.bcrypt-strength`) |
| `application/src/main/java/org/thingsboard/server/controller/AdminController.java` | M2: security and JWT settings checked against the security baseline before saving |
| `application/src/main/java/org/thingsboard/server/exception/ThingsboardErrorResponseHandler.java` | M2: login throttling answers 429 with `Retry-After` |
| `application/src/main/java/org/thingsboard/server/service/entitiy/user/DefaultUserService.java` | M2: "Display activation link" issues a fresh token (stored tokens are hashed) |
| `application/src/main/java/org/thingsboard/server/service/security/auth/jwt/RefreshTokenAuthenticationProvider.java` | M2: refresh tokens checked against the rotation store; reuse audited |
| `application/src/main/java/org/thingsboard/server/service/security/auth/mfa/config/DefaultTwoFaConfigManager.java` | M2: 2FA settings checked against the baseline (TOTP only) |
| `application/src/main/java/org/thingsboard/server/service/security/auth/rest/RestAuthenticationProvider.java` | M2: lockout and rate limits before the password check; BCrypt rehash on login; M5: public-login rate limit |
| `application/src/main/java/org/thingsboard/server/service/security/auth/rest/RestAwareAuthenticationSuccessHandler.java` | M2: refresh issues a rotated pair in the same session |
| `application/src/main/java/org/thingsboard/server/service/security/model/token/JwtTokenFactory.java` | M2: refresh tokens registered (hashed) in the rotation store; `rotateTokenPair` |
| `dao/src/main/java/org/thingsboard/server/dao/sql/user/JpaUserCredentialsDao.java` | M2: activation and reset tokens stored as SHA-256 hashes |
| `application/src/test/java/org/thingsboard/server/controller/AbstractControllerTest.java` | M2: test context scans `org.tanuvintech.server` |
| `application/src/test/resources/application-test.properties` | M2: deployment guard and security baseline off for upstream tests; loopback exempt from login rate limits |
| `application/src/main/java/org/thingsboard/server/controller/DeviceController.java` | M3: device credentials returned through the token presenter (plaintext only to the user who set it, else a mask) |
| `application/src/main/java/org/thingsboard/server/controller/DeviceConnectivityController.java` | M3: connection commands and gateway compose carry the token once, else a placeholder |
| `application/src/main/java/org/thingsboard/server/service/device/DeviceProvisionServiceImpl.java` | M3: provisioning returns the plaintext token to the device; pre-provisioned devices get a fresh one |
| `dao/src/main/java/org/thingsboard/server/dao/device/DeviceCredentialsServiceImpl.java` | M3: access tokens validated and stored as SHA-256 hashes; hashed lookup first |
| `dao/src/main/java/org/thingsboard/server/dao/device/DeviceServiceImpl.java` | M3: generated tokens use the 24-character secure generator |
| `dao/src/main/java/org/thingsboard/server/dao/device/DeviceConnectivityServiceImpl.java` | M3: commands built with a token sentinel, filled in by the controller |
| `common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/MqttTransportHandler.java` | M4: back-pressure: socket reads paused (auto-read off) while the ingest queue is full, resumed when it has room |
| `common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/MqttTransportContext.java` | M4: exposes the ingest gate to the handler |
| `application/src/main/java/org/thingsboard/server/ThingsboardInstallApplication.java` | M4: installer scans `org.tanuvintech.server.dao` (fresh installs failed since M3) |
| `common/transport/http/src/main/java/org/thingsboard/server/transport/http/DeviceApiController.java` | M4: malformed or wrongly shaped device payloads answer 400 instead of 500 |
| `application/src/main/java/org/thingsboard/server/controller/plugin/TbWebSocketHandler.java` | M5: no token in the URL; auth failure closes 1008; expired token gives error 2 and close 4401; per-user and per-public-customer session limits |
| `application/src/main/java/org/thingsboard/server/service/ws/DefaultWebSocketService.java` | M5: subscription and page limits (error 4), tenant/customer scope check on explicit entity filters, access failures reported as error 3 |
| `application/src/main/java/org/thingsboard/server/service/subscription/SubscriptionErrorCode.java` | M5: error codes as designed in docs/WEBSOCKET.md (CE numbered them differently) |
| `application/src/main/java/org/thingsboard/server/service/security/permission/DefaultAccessControlService.java` | M5: public (anonymous) sessions may only read |
| `application/src/main/java/org/thingsboard/server/service/security/auth/rest/RestPublicLoginProcessingFilter.java` | M5: client address passed to the authentication provider (public login rate limit) |
| `application/src/main/java/org/thingsboard/server/service/install/InstallScripts.java` | M5: system widget bundles in `tvt.widgets.excluded-bundles` (SCADA, Edge, GPIO) are not installed |
| `application/src/main/data/json/system/widget_types/{google_map,here_map,markers_placement___google_maps,route_map___google}.json` | M5: upstream shared Google/HERE map keys removed (JSON has no comment syntax, so the reason is recorded here) |
| `application/src/main/java/org/thingsboard/server/service/component/AnnotationComponentDiscoveryService.java` | M6: only the §7 rule-node subset is registered and offered in the palette |
| `dao/src/main/java/org/thingsboard/server/dao/service/validator/RuleChainDataValidator.java` | M6: nodes outside the subset, JavaScript scripts and per-node SMTP servers refused on save |
| `dao/src/main/java/org/thingsboard/server/dao/rule/BaseRuleChainService.java` | M6: the whole metadata is checked before anything is changed |
| `application/src/main/java/org/thingsboard/server/actors/ruleChain/RuleNodeActorMessageProcessor.java` | M6: stored nodes outside the subset (or with JavaScript) are not started |
| `application/src/main/java/org/thingsboard/server/actors/ruleChain/DefaultTbContext.java` | M6: JavaScript script engines refused unless `tvt.scripts.js-enabled` |
| `application/src/main/java/org/thingsboard/server/controller/RuleChainController.java` | M6: *Test script* refuses JavaScript |
| `application/src/main/java/org/thingsboard/server/service/mail/DefaultMailService.java` | M6: mail server from `TVT_MAIL_*` only; stored settings ignored |
| `application/src/main/java/org/thingsboard/server/controller/AdminController.java` | M6 (with M2): `mail` settings read from the environment, saving them refused, test mail through the environment server |
| `application/src/main/java/org/thingsboard/server/service/notification/DefaultNotificationCenter.java` | M6: only the WEB and EMAIL channels registered |
| `application/src/main/java/org/thingsboard/server/controller/NotificationTemplateController.java`, `NotificationTargetController.java` | M6: templates limited to WEB/EMAIL, recipients to platform users |
| `application/src/main/java/org/thingsboard/server/service/install/InstallScripts.java` | M6 (with M5): no edge rule chains for new tenants (Edge OUT; push-to-cloud outside the subset) |
| `application/src/main/resources/thingsboard.yml` | M6: TBEL limits from `TVT_SCRIPT_*`; `tvt.scripts`, `tvt.mail`, `tvt.notifications` sections |
| `dao/src/main/java/org/thingsboard/server/dao/service/validator/CalculatedFieldDataValidator.java` | M7: only the calculated-field types in `TvtCalculatedFieldScope` (Simple, Script, Alarm) can be saved |
| `application/src/main/java/org/thingsboard/server/controller/CalculatedFieldController.java` | M7: out-of-scope calculated-field types refused (400) before any lookup |

| `application/src/main/resources/templates/*.ftl` (10 mail templates) | M8: Tanuvintech name, header and teal colour; upstream image links removed |
| `application/src/main/resources/i18n/messages.properties` | M8: mail subjects say Tanuvintech |
| `application/src/main/resources/thingsboard.yml` | M8: Swagger title, description, contact and licence say Tanuvintech |
| `application/src/main/java/org/thingsboard/server/service/install/DefaultSystemDataLoaderService.java` | M8: default mail sender name Tanuvintech |
| `UpdateMessage.java`, `EntityExportData.java`, `DeviceConnectivityUtil.java`, `TbLogNode.java` | M8: product name in user-visible strings |
| `application/src/main/java/org/thingsboard/server/service/component/AnnotationComponentDiscoveryService.java` | M8: rule-node help links (`docUrl`) point at the local `/docs` |
| `application/src/main/resources/thingsboard.yml` | M8: gateway dashboard sync from the upstream repository off by default (`TB_GATEWAY_DASHBOARD_SYNC_ENABLED`) |
| `application/src/main/data/resources/js_extensions/gateway-management-extension.js` | M8: product name in the gateway widgets' display strings (all languages); gateway configuration keys unchanged. Minified third-party bundle, no comment possible; recorded here |
| `application/src/main/data/json/system/widget_bundles/{edge_widgets,gateway_widgets}.json`, `widget_types/{edge_quick_overview,mobile_app_qr_code,rpc_remote_shell,rpc_debug_terminal}.json`, `github_config.json`, `gateways_dashboard.json` | M8: product name in descriptions and help text (JSON has no comment; recorded here) |
| `application/src/main/resources/thingsboard.yml` | M9: audit-log retention 365 days, audit masks for notification rules, targets and templates; only the `prometheus` actuator endpoint; `tvt.metrics` and `tvt.rate-limits` sections |
| `application/src/main/resources/thingsboard.yml` | M10: `tvt.timeseries` section; help pages from `/assets` and no upstream IoT Hub address |
| `dao/src/main/java/org/thingsboard/server/dao/sqlts/timescale/TimescaleTimeseriesDao.java` | M10: aggregated queries read the hourly and daily aggregates (`TvtTelemetryAggregates`) when the raw data is gone; deletes reach the aggregates |
| `application/src/main/java/org/thingsboard/server/controller/AdminController.java`, `TwoFactorAuthConfigController.java` | M9: system settings saves (general, security, JWT, mail refusals, 2FA) are written to the audit log, secrets masked |
| `common/queue/src/main/java/org/thingsboard/server/queue/usagestats/DefaultTbApiUsageReportClient.java` | M9: usage records also increment the `tvt_usage_total` Prometheus counters |
| `common/transport/http/src/main/java/org/thingsboard/server/transport/http/DeviceApiController.java` | M9: a tenant-profile rate-limit hit answers 429 with `Retry-After` instead of 500 |
| `application/src/main/java/org/thingsboard/server/service/security/system/DefaultSystemSecurityService.java` | Phase 4: links use the configured address (`TvtLinkBaseUrl`), never the `Host` header |
| `application/src/main/java/org/thingsboard/server/config/ThingsboardSecurityConfiguration.java`, `SwaggerConfiguration.java` | Phase 4: API-key sign-in not registered and not offered in the API documentation |
| `application/src/main/resources/thingsboard.yml` | Phase 4: `tvt.base-url`; the API documentation group is named `tanuvintech` |
| `application/src/main/java/org/thingsboard/server/controller/plugin/TbWebSocketHandler.java` | Phase 4: a socket that does not authenticate in time is closed |
| `application/src/main/java/org/thingsboard/server/controller/SystemInfoController.java` | Phase 4: `/api/system/info` names this product |
| `application/src/main/java/org/thingsboard/server/service/update/DefaultUpdateService.java` | Phase 4: release-notes links stay on this site |
| `dao/src/main/java/org/thingsboard/server/dao/notification/DefaultNotificationSettingsService.java` | Phase 4: tenants get no Edge notification templates and rules |
| `application/src/main/data/json/system/widget_bundles/{gateway_widgets,html_widgets}.json`, `widget_types/{markdown_html_card,rpc_debug_terminal,rpc_remote_shell,mobile_app_qr_code,html_value_card}.json` | Phase 4: embedded pictures with the upstream name, logo or link replaced (JSON has no comment; recorded here) |

## Added files

| File |
|---|
| `application/src/main/java/org/tanuvintech/server/config/DeploymentGuard.java` (+ test) |
| `application/src/main/java/org/tanuvintech/server/config/TvtLinkBaseUrl.java` (+ test) (Phase 4) |
| `application/src/main/java/org/tanuvintech/server/apidocs/ApiDocsBranding.java` (+ test) (Phase 4) |
| `application/src/test/java/org/tanuvintech/server/it/TvtVerificationFixesIT.java`, `../tests/e2e/specs/verification-fixes.spec.ts`, `../tests/deploy/windows-clone.sh`, `../.gitattributes` (Phase 4) |
| `application/src/main/java/org/tanuvintech/server/seed/SysAdminSeed.java` (+ test) |
| `tools/src/main/python/license-headers/templates/tanuvintech-header.txt` |
| `common/data/src/main/java/org/tanuvintech/common/security/TokenHashes.java` (M2) |
| `application/src/main/java/org/tanuvintech/server/security/` (M2: `SecurityPolicy`, `SecurityBaseline`, `PasswordRehasher`, `login/LoginGuard`, `login/LoginThrottledException`, `token/RefreshToken*`, `token/JdbcRefreshTokenStore`; + unit tests) |
| `application/src/test/java/org/tanuvintech/server/it/` (M2: `TvtIntegrationTestBase`, `TvtAuthHardeningIT`, `TvtCrossTenantIsolationIT`) |
| `common/data/src/main/java/org/tanuvintech/common/security/DeviceAccessTokens.java` (M3, + test) |
| `dao/src/main/java/org/tanuvintech/server/dao/device/` (M3: `DeviceTokenRevealStore`, `CurrentUserIdSupplier`; test in `application/src/test`) |
| `dao/src/main/java/org/tanuvintech/server/dao/timeseries/` (M10: `TvtTelemetryAggregates`; test in `application/src/test`) |
| `application/src/main/java/org/tanuvintech/server/device/` (M3: `DeviceTokenPresenter`, `DeviceTokenHashMigration`, `TvtDeviceTokenController`, `SecurityContextCurrentUserIdSupplier`) and `application/src/main/java/org/tanuvintech/server/entity/TvtEntityInfoController.java` (M3) |
| `application/src/test/java/org/tanuvintech/server/it/TvtEntitiesParityIT.java` (M3) |
| `common/transport/transport-api/src/main/java/org/tanuvintech/server/transport/IngestGate.java` (M4; test `application/src/test/.../transport/IngestGateTest.java`) |
| `application/src/main/java/org/tanuvintech/server/ingest/DeviceApiBackPressure.java` (M4) |
| `application/src/test/java/org/tanuvintech/server/it/TvtDeviceApiIT.java` (M4) |
| `../simulator/` (M4: device simulator and load-test driver, Node.js, no third-party dependencies; M5: `loadtest/ws-latency.mjs`, `loadtest/ws-probe.mjs`) |
| `application/src/main/java/org/tanuvintech/server/ws/` (M5: `TvtWsLimits`, `TvtWsScopeGuard`, `JwtExpiry`) |
| `application/src/main/java/org/tanuvintech/server/publicshare/` (M5: `PublicAccessGuard`, `PublicAccessInterceptor`, `RateBuckets`) |
| `application/src/main/java/org/tanuvintech/server/widget/` (M5: `TvtWidgetScope`, `TvtMapKeysController`) |
| `application/src/test/java/org/tanuvintech/server/it/` (M5: `TvtWebSocketIT`, `TvtPublicShareIT`, `TvtWidgetsIT`, `TvtWsClient`) |
| `../tests/e2e/specs/` (M5: `f5-dashboard-share.spec.ts`, `widget-bundles.spec.ts`; M6: `f3-alarm-notification.spec.ts`) |
| `common/data/src/main/java/org/tanuvintech/common/rule/TvtRuleNodeScope.java` (M6; test `application/src/test/.../rule/TvtRuleNodeScopeTest.java`) |
| `application/src/main/java/org/tanuvintech/server/rule/TvtScriptPolicy.java`, `mail/TvtMailSettings.java`, `notification/TvtNotificationScope.java` (M6; test `notification/TvtNotificationScopeTest.java`) |
| `application/src/test/java/org/tanuvintech/server/it/` (M6: `TvtRuleNodeSubsetIT`, `TvtAlarmLifecycleIT`, `TvtNotificationsIT`, `TvtAlarmNotificationIsolationIT`) |
| `common/data/src/main/java/org/tanuvintech/common/cf/TvtCalculatedFieldScope.java` (M7; test `application/src/test/.../cf/TvtCalculatedFieldScopeTest.java`) |
| `application/src/test/java/org/tanuvintech/server/it/` (M7: `TvtCalculatedFieldsIT`, `TvtAlarmRulesIT`) and `../tests/e2e/specs/` (M7: `f4-calculated-field.spec.ts`, `alarm-rule.spec.ts`) |
| `application/src/main/java/org/tanuvintech/server/metrics/` (M9: `TvtMetrics`, `TvtMetricsAccessFilter`; test `TvtMetricsAccessFilterTest`) and `common/queue/src/main/java/org/tanuvintech/server/metrics/TvtUsageCounters.java` |
| `application/src/main/java/org/tanuvintech/server/ratelimit/TvtRateLimitBaseline.java`, `audit/TvtSettingsAudit.java` (M9; test `audit/TvtSettingsAuditTest.java`) |
| `application/src/test/java/org/tanuvintech/server/it/` (M9: `TvtTimescalePoliciesIT`, `TvtOpsSecurityIT`) and `../tests/e2e/specs/m9-usage-audit.spec.ts` (M9) |
| `../deploy/monitoring/` (M9: Prometheus config, Grafana provisioning and the overview dashboard) and `../deploy/scripts/offsite-sync.sh` (M9) |
