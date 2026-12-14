# Provenance: UI (`ui/`)

| | |
|---|---|
| Upstream | ThingsBoard Community Edition `ui-ngx`, <https://github.com/thingsboard/thingsboard/tree/v4.3.1.9/ui-ngx> |
| Tag | `v4.3.1.9` |
| Commit | `d13c25a6f73880a6a4cd65fe5bcac981cda822b7` |
| License | Apache-2.0 (`ui/LICENSE`) |
| Imported | 2026-12-09, milestone M0 (rebrand pass 1) |

Why this tag and not 4.4.x: see [docs/PROVENANCE.md](../docs/PROVENANCE.md). No proprietary PE/Cloud source is used.

Rules: upstream files keep their SPDX header; changed `.ts`/`.html` files carry a `Modified by Tanuvintech: <reason>`
comment (JSON and Markdown cannot, so their reason is recorded here only). New code lives in `src/app/tvt/`,
brand assets in `src/assets/tvt/`. The lists below come from
`py -3 tools/provenance/diff-upstream.py <upstream>/ui-ngx ui` (line-ending-only differences ignored).

### Removed

| Path |
|---|
| `src/assets/logo_title_white.svg` |
| `src/assets/logo_white.svg` |
| `src/thingsboard.ico` |

### Modified (109)

| File | Reason |
|---|---|
| `angular.json` | Upstream favicon removed from the build assets. |
| `src/app/app.component.ts` | product name in the startup console line. |
| `src/app/core/http/device.service.ts` | acknowledgeDeviceToken() ends the 'shown once' window of a device access token (M3). |
| `src/app/core/services/menu.models.ts` | navigation trimmed to IN-scope items (tvt/features.ts, M3). |
| `src/app/core/services/menu.service.ts` | routes of hidden (OUT / flagged-off) menu items redirect to /home (tvt/features.ts, M3). |
| `src/app/core/ws/websocket.service.ts` | reconnect backoff 1 s to 30 s; an expired token (error 2, close 4401) reconnects quietly; "too many sessions" only for the session limits (M5). |
| `src/app/modules/home/components/alarm-rules/alarm-rules-table-config.ts` | "Add from IoT Hub" follows the IoT Hub menu item, which is OUT (L003, M7). |
| `src/app/modules/home/components/calculated-fields/calculated-fields-table-config.ts` | "Add from IoT Hub" follows the IoT Hub menu item, which is OUT (L003, M7). |
| `src/app/modules/home/components/dashboard-page/dashboard-page.component.html` | "Powered by" footer removed (rebrand pass 1). M10: no Version control button (D9). |
| `src/app/modules/home/components/dashboard-page/dashboard-page.component.ts` | Tanuvintech default dashboard logo. M10: no Version control button (D9). |
| `src/app/modules/home/components/entity/entity-tabs.component.ts` | M10: the Version control tab is left out of every entity drawer (D9). |
| `src/app/modules/home/pages/rulechain/rulechain-page.component.html` | M10: no Version control button (D9). |
| `src/app/modules/home/pages/rulechain/rulechain-page.component.ts` | M10: no Version control button (D9). |
| `src/app/modules/home/components/device/copy-device-credentials.component.ts` | no 'Copy access token' once the token is hidden (hashed at rest, M3). |
| `src/app/modules/home/components/device/device-credentials.component.html` | the stored token is hashed and can't be shown again (M3) |
| `src/app/modules/home/components/device/device-credentials.component.ts` | hashed access tokens; secure generation, 16-256 safe characters, mask keeps the token (M3). |
| `src/app/modules/home/components/iot-hub/iot-hub-device-update-dialog.component.ts` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/iot-hub/iot-hub-pe-required-dialog.component.ts` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/iot-hub/iot-hub-upgrade-required-dialog.component.ts` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/iot-hub/pe-connectivity-method-prompt.component.html` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/rule-node/action/generator-config.component.html` | the JavaScript option is offered only with tvtFeatureFlags.jsScripts (D13, M6). |
| `src/app/modules/home/components/rule-node/action/generator-config.component.ts` | JavaScript is offered only with tvtFeatureFlags.jsScripts (D13, M6). |
| `src/app/modules/home/components/rule-node/external/send-email-config.component.html` | no SMTP server in the node; the platform mail server comes from TVT_MAIL_* (M6). |
| `src/app/modules/home/components/widget/lib/home-page/community-grant-dialog.component.html` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/widget/lib/home-page/doc-links-widget.component.html` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/widget/lib/home-page/doc-links-widget.component.ts` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/widget/lib/home-page/getting-started-widget.component.html` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/widget/lib/home-page/version-info.component.html` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/components/widget/lib/maps-legacy/map-models.ts` | upstream shared Google/HERE keys removed (M5, docs/WIDGETS.md). |
| `src/app/modules/home/components/widget/lib/maps-legacy/providers/google-map.ts` | no upstream Google key: widget key, then the operator key (tvt/map-keys.ts), else OpenStreetMap (M5). |
| `src/app/modules/home/components/widget/lib/maps-legacy/providers/here-map.ts` | no upstream HERE key: widget key, then the operator key (tvt/map-keys.ts), else OpenStreetMap (M5). |
| `src/app/modules/home/components/widget/lib/maps/map-layer.ts` | no upstream Google/HERE keys: widget key, then the operator key (tvt/map-keys.ts), else OpenStreetMap (M5). |
| `src/app/modules/home/home.component.html` | upstream GitHub star badge removed from the toolbar (branding; it also called api.github.com). |
| `src/app/modules/home/home.component.ts` | Tanuvintech logo. |
| `src/app/modules/home/pages/admin/two-factor-auth-settings.component.ts` | TOTP issuer name is the Tanuvintech product name. M10: only TOTP is offered (D5). |
| `src/app/modules/home/pages/dashboard/make-dashboard-public-dialog.component.html` | no upstream product hashtag in social shares (M5). |
| `src/app/modules/home/pages/device/device-check-connectivity-dialog.component.html` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/modules/home/pages/device/device-check-connectivity-dialog.component.ts` | shows the access token once (hashed at rest) and acknowledges it on close (M3). |
| `src/app/modules/home/pages/device/devices-table-config.resolver.ts` | IoT Hub is OUT (LEDGER L003) |
| `src/app/modules/home/pages/notification/recipient/recipient-notification-dialog.component.ts` | recipients are platform users only; Slack and Microsoft Teams are OUT (M6). |
| `src/app/modules/home/pages/notification/template/template-configuration.ts` | only in-app (WEB) and email delivery are offered (M6, tvtNotificationDeliveryMethods). |
| `src/app/modules/home/pages/rulechain/rulechains-table-config.resolver.ts` | IoT Hub is OUT (LEDGER L003) |
| `src/app/modules/home/pages/widget/widget-types-table-config.resolver.ts` | IoT Hub is OUT (LEDGER L003) |
| `src/app/modules/login/pages/login/login.component.html` | the login logo no longer links to the upstream website (rebrand pass 1). |
| `src/app/shared/components/footer.component.html` | Tanuvintech footer (rebrand pass 1). |
| `src/app/shared/components/logo.component.ts` | Tanuvintech logo. Phase 4: no console error when signed out. |
| `src/app/shared/components/script-lang.component.html` | TBEL only unless tvtFeatureFlags.jsScripts (D13) |
| `src/app/shared/components/script-lang.component.ts` | JavaScript is not offered unless tvtFeatureFlags.jsScripts (D13, M6). |
| `src/app/shared/models/ce-grant/community-grant.models.ts` | upstream documentation and marketing links point at the local /docs placeholder (rebrand pass 1). |
| `src/app/shared/models/calculated-field.models.ts` | the offered calculated-field types are Simple and Script only (tvtCalculatedFieldTypes, M7). |
| `src/app/shared/models/constants.ts` | help links point at Tanuvintech documentation, never upstream docs. |
| `src/app/shared/models/widget/maps/map.models.ts` | upstream shared Google/HERE keys removed from the layer defaults (M5). |
| `src/assets/ce-grant/key-visual-apps.svg` | Upstream logo replaced by Tanuvintech artwork (the dialog is switched off). |
| `src/assets/dashboard/customer_user_home_page.json` | Upstream documentation and marketing links point at the local /docs placeholder. |
| `src/assets/dashboard/sys_admin_home_page.json` | Upstream documentation and marketing links point at the local /docs placeholder. |
| `src/assets/dashboard/tenant_admin_home_page.json` | Upstream documentation and marketing links point at the local /docs placeholder. |
| `src/assets/help/en_US/notification/edge_connection.md` | Product name in help text. |
| `src/assets/help/en_US/rulenode/ai_node_prompt_settings.md` | Product name in help text. |
| `src/assets/help/en_US/rulenode/common_node_fields_templatization.md` | Product name in help text. |
| `src/assets/help/en_US/scada/tag_click_action_fn.md` | Product name in help text. |
| `src/assets/help/en_US/widget/editor/widget_js_existing_code.md` | Product name in help text. |
| `src/assets/help/en_US/widget/editor/widget_js_fn.md` | Product name in help text. |
| `src/assets/locale/locale.constant-ar_AE.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-ca_ES.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-cs_CZ.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-da_DK.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-de_DE.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-el_GR.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-en_US.json` | Product name and upstream links in translated strings (values only). M8: `language.locales.ta_IN` and the `tvt-home.*` strings of the Tanuvintech Home page added. |
| `src/assets/locale/locale.constant-es_ES.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-fa_IR.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-fr_FR.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-hi_IN.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-it_IT.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-ja_JP.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-ka_GE.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-ko_KR.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-lt_LT.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-lv_LV.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-nl_BE.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-nl_NL.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-no_NO.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-pl_PL.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-pt_BR.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-ro_RO.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-sl_SI.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-tr_TR.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-uk_UA.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-zh_CN.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/assets/locale/locale.constant-zh_TW.json` | Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL. |
| `src/environments/environment.prod.ts` | product name from the Tanuvintech brand file. |
| `src/environments/environment.ts` | product name from the Tanuvintech brand file. |
| `src/index.html` | product title and favicon (rebrand pass 1); M8: favicon set (ico, svg, png, apple-touch, web manifest), theme colour and the load spinner in brand teal. |
| `src/app/app.module.ts` | M8: dynamic `LOCALE_ID` (Tamil dates and numbers) from `src/app/tvt/i18n/tvt-locale.ts`. |
| `src/app/core/settings/settings.utils.ts` | M8: the UI language also switches the Angular and moment locale (`applyTvtLocale`). |
| `src/scss/constants.scss` | M8: Tanuvintech brand colours (teal primary, saffron accent `$tvt-accent-color`). |
| `src/app/modules/home/pages/security/authentication-dialog/backup-code-print-template.raw` | M8: print title says Tanuvintech. |
| `src/app/modules/home/pages/home-links/home-links.module.ts` | M8: declares the Tanuvintech Home page. |
| `src/app/modules/home/pages/home-links/home-links-routing.module.ts` | M8: tenant administrators and customer users get the Tanuvintech Home page instead of the CE JSON home dashboards. |
| `src/app/modules/home/pages/home-links/home-links.component.ts` | M8: `showTvtHome` for tenant administrators and customer users. |
| `src/app/modules/home/pages/home-links/home-links.component.html` | M8: shows `<tvt-home>` when no home dashboard is configured. |
| `src/app/modules/home/pages/security/security.component.html` | Phase 4: no API keys card, the server does not provide them. |
| `src/app/modules/home/pages/security/security.component.ts` | Phase 4: no API keys dialog. |
| `src/app/modules/home/pages/user/user-tabs.component.html` | Phase 4: no API keys tab. |
| `src/app/core/auth/auth.service.ts` | Phase 4: the tabs of a browser refresh the shared tokens one at a time. |
| `src/app/core/interceptors/global-http-interceptor.ts` | Phase 4: the login page shows why a login was refused with 429. |
| `src/app/modules/home/components/dashboard-page/dashboard-widget-select.component.html` | Phase 4: no IoT Hub tab or link in the widget picker. |
| `src/app/modules/home/components/dashboard-page/dashboard-widget-select.component.ts` | Phase 4: no IoT Hub widgets in the widget picker. |
| `src/app/shared/services/custom-paginator-intl.ts` | Phase 4: an empty table shows "0 of 0". |
| `yarn.lock` | M9: cross-spawn 7.1.2 and dompurify 3.5.1 (security fixes). |

### Added (28)

| File |
|---|
| `src/app/tvt/brand.ts` |
| `src/app/tvt/device-token.ts` |
| `src/app/tvt/features.ts` |
| `src/app/tvt/map-keys.ts` |
| `src/assets/tvt/README.txt` |
| `src/assets/tvt/favicon.svg` |
| `src/assets/tvt/logo_title_white.svg` |
| `src/assets/tvt/logo_white.svg` |
| `src/app/tvt/i18n/tvt-locale.ts` (M8) |
| `src/app/tvt/i18n/tvt-locale-core.ts` (M8) |
| `src/app/tvt/i18n/tvt-locale-core.test.mjs` (M8) |
| `src/app/tvt/home/tvt-home.component.ts` (M8) |
| `src/app/tvt/home/tvt-home.component.html` (M8) |
| `src/app/tvt/home/tvt-home.component.scss` (M8) |
| `src/app/tvt/auth/refresh-turn.ts` (Phase 4) |
| `src/app/tvt/auth/refresh-turn.test.mjs` (Phase 4) |
| `src/app/tvt/home/tvt-home-core.ts` (M8) |
| `src/app/tvt/home/tvt-home-core.test.mjs` (M8) |
| `src/assets/locale/locale.constant-ta_IN.json` (M8; machine draft, not reviewed: `docs/i18n/ta_IN-review.md`) |
| `src/assets/tvt/logo_title.svg` (M8) |
| `src/assets/tvt/site.webmanifest` (M8) |
| `src/assets/tvt/favicon.ico` (M8) |
| `src/assets/tvt/favicon-16.png` (M8) |
| `src/assets/tvt/favicon-32.png` (M8) |
| `src/assets/tvt/favicon-48.png` (M8) |
| `src/assets/tvt/apple-touch-icon.png` (M8) |
| `src/assets/tvt/icon-192.png` (M8) |
| `src/assets/tvt/icon-512.png` (M8) |
