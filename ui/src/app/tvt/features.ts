// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.

/**
 * Build-time feature flags for the navigation (M3, docs/ARCHITECTURE.md §8 and §12).
 *
 * - OUT items in docs/LEDGER.md are always hidden (no flag).
 * - DECIDE items are flags, set as the owner decided on 2026-12-09:
 *   D2 gateways IN, D3 OTA OUT, D4 SCADA OUT, D8 provisioning IN, D9 Repository/Auto-commit/AI models OUT,
 *   D11 Tenant -> Customer only (CE has no entity groups, so there is nothing to hide for it).
 *
 * A hidden item is removed from the side menu, the Home shortcuts and the "Go to" search, and its route
 * redirects to /home (see MenuService in core/services/menu.service.ts).
 */
export const tvtFeatureFlags = {
  /** D2 */ gateways: true,
  /** D8: the "Device provisioning" step/tab of device profiles. */ deviceProvisioning: true,
  /** D3 */ otaUpdates: false,
  /** D4 */ scadaSymbols: false,
  /** D9 */ repositorySettings: false,
  /** D9 */ autoCommitSettings: false,
  /** D9 */ aiModels: false,
  /** D9 (M10): the Version control tab of the entity drawers and the buttons of the dashboard and rule-chain editors. */
  versionControl: false,
  /** D13 (M6): rule-node scripts are TBEL only; the JavaScript choice is not offered. The server refuses JavaScript
   *  unless TVT_SCRIPTS_JS_ENABLED=true (docs/RULE_NODES.md "Scripts"). */ jsScripts: false
};

/** D5 (M10): the 2FA settings page offers authenticator apps (TOTP) only; the server refuses the other providers. */
export const tvtTwoFactorProviders: ReadonlyArray<string> = ['TOTP'];

/**
 * M6 notification scope (docs/ARCHITECTURE.md §4): in-app (WEB) and email only. SMS, Slack, Microsoft Teams and
 * mobile-app delivery are OUT; recipients are platform users only. The server enforces the same (TvtNotificationScope).
 */
export const tvtNotificationDeliveryMethods: ReadonlyArray<string> = ['WEB', 'EMAIL'];
export const tvtNotificationTargetTypes: ReadonlyArray<string> = ['PLATFORM_USERS'];

/**
 * M7 calculated-field scope (docs/ARCHITECTURE.md §4 "calc-fields", LEDGER tvt_m7_cf_types): the calculated-field
 * dialog offers Simple and Script (TBEL) only; alarm rules (type ALARM) have their own screens. Geofencing,
 * propagation and the aggregation types are refused by the server (TvtCalculatedFieldScope).
 */
export const tvtCalculatedFieldTypes: ReadonlyArray<string> = ['SIMPLE', 'SCRIPT'];

interface HiddenItem {
  menuId: string;
  path: string;
  reason: string;
}

const flagged: Array<HiddenItem & { enabled: boolean }> = [
  {menuId: 'gateways', path: '/entities/gateways', reason: 'D2', enabled: tvtFeatureFlags.gateways},
  {menuId: 'otaUpdates', path: '/features/otaUpdates', reason: 'D3', enabled: tvtFeatureFlags.otaUpdates},
  {menuId: 'scada_symbols', path: '/resources/scada-symbols', reason: 'D4', enabled: tvtFeatureFlags.scadaSymbols},
  {menuId: 'repository_settings', path: '/settings/repository', reason: 'D9', enabled: tvtFeatureFlags.repositorySettings},
  {menuId: 'auto_commit_settings', path: '/settings/auto-commit', reason: 'D9', enabled: tvtFeatureFlags.autoCommitSettings},
  {menuId: 'ai_models', path: '/settings/ai-models', reason: 'D9', enabled: tvtFeatureFlags.aiModels}
];

/** LEDGER OUT items present in the CE menu. */
const out: HiddenItem[] = [
  {menuId: 'iot_hub', path: '/iot-hub', reason: 'L003 IoT Hub OUT'},
  {menuId: 'version_control', path: '/features/vc', reason: 'L034 Version control OUT'},
  {menuId: 'mobile_center', path: '/mobile-center', reason: 'L044 Mobile apps OUT'},
  {menuId: 'trendz_settings', path: '/settings/trendz', reason: 'L043 Trendz OUT'},
  {menuId: 'oauth2', path: '/security-settings/oauth2', reason: 'L030 OAuth 2.0 OUT'},
  {menuId: 'edge_management', path: '/edgeManagement', reason: 'L039-L042 Edge OUT'},
  {menuId: 'edges', path: '/edgeManagement/instances', reason: 'L040 Edge OUT'},
  {menuId: 'edge_instances', path: '/edgeManagement/instances', reason: 'L040 Edge OUT'},
  {menuId: 'rulechain_templates', path: '/edgeManagement/ruleChains', reason: 'L042 Edge OUT'},
  // M6: the mail server comes from TVT_MAIL_* only (docs/OPERATIONS.md "Outgoing mail"); the page would edit nothing.
  {menuId: 'mail_server', path: '/settings/outgoing-mail', reason: 'L052 Mail server: environment only (M6)'},
  // M6: the system Notifications settings only configure Slack and the mobile app, both OUT.
  {menuId: 'notification_settings', path: '/settings/notifications', reason: 'L052 Notifications settings: Slack/mobile OUT (M6)'}
];

const hidden: HiddenItem[] = [...out, ...flagged.filter(f => !f.enabled)];

const hiddenMenuIds = new Set(hidden.map(h => h.menuId));

export const isTvtMenuItemEnabled = (menuId: string): boolean => !hiddenMenuIds.has(menuId);

/** True when {@code url} is (under) the route of a hidden menu item. */
export const isTvtRouteHidden = (url: string): boolean => {
  const path = (url || '').split(/[?#]/)[0];
  return hidden.some(h => path === h.path || path.startsWith(h.path + '/'));
};
