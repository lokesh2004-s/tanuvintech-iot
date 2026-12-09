# Observed navigation tree (Tenant administrator)

Source: REA `inspect_web_page` passive capture of `https://thingsboard.cloud/home`,
Evidence `ev_d5cbe1dc85fa1f61902847c653de5f6f54a4d6eacfc65fbf37a1f824c6249699`
(accessibility tree + DOM href metadata), captured 2026-12-09T07:21Z.
Raw bundle: `docs/discovery/evidence/bundle-01-home.json` (gitignored).

Status legend: **O** = observed in sidebar. Routes are the observed `href` values.

| # | Group | Item | Route | Notes |
|---|-------|------|-------|-------|
| N1 | — | Home | `/home` | Greeting, AI prompt, IoT Hub, Alarms, Dashboards, Devices, Activity, Get started, Notifications, Quick links, Usage, Mobile app cards; "Customize Home" |
| N2 | — | AI Assistant (NEW) | `/ai-assistant` | Query params seen: `getStarted`, `solutionId=new`, `cli=true`, `focus=composer`, `chats=closed` |
| N3 | — | IoT Hub (NEW) | `/iot-hub` | Sub-routes: `/iot-hub/solution-templates`, `/devices`, `/widgets`, `/calculated-fields`, `/alarm-rules`, `/rule-chains` |
| N4 | Monitor | Dashboards | `/dashboards` | Add: `/dashboards/all?action=add` (`all` = entity group segment) |
| N5 | Monitor | Alarms | `/alarms` | Home card mentions "Alarm rules" |
| N6 | Monitor | Notifications | `/notification` | Inbox: `/notification/inbox` (Notification Center) |
| N7 | Monitor | Reports | `/reporting` | |
| N8 | Devices & assets | Devices | `/entities/devices` | `/entities/devices/all`, `?action=add` |
| N9 | Devices & assets | Gateways | `/entities/gateways` | |
| N10 | Devices & assets | Assets | `/entities/assets` | |
| N11 | Devices & assets | Device profiles | `/profiles/deviceProfiles` | |
| N12 | Devices & assets | Asset profiles | `/profiles/assetProfiles` | |
| N13 | Devices & assets | Entity views | `/entities/entityViews` | |
| N14 | Devices & assets | OTA updates | `/features/otaUpdates` | |
| N15 | Devices & assets | Emulators | `/entities/emulators` | Not in original brief |
| N16 | Customers & users | Customers | `/customers` | |
| N17 | Customers & users | Users | `/users` | |
| N18 | Customers & users | Roles | `/roles` | |
| N19 | Integrations | Integrations | `/integrationsCenter/integrations` | |
| N20 | Integrations | Data converters | `/integrationsCenter/converters` | |
| N21 | Data processing | Calculated fields | `/calculatedFields` | |
| N22 | Data processing | Rule chains | `/ruleChains` | |
| N23 | — | White labeling | `/white-labeling` | |
| N24 | Resources | Widgets | `/resources/widgets-library` | |
| N25 | Resources | Images | `/resources/images` | |
| N26 | Resources | SCADA symbols | `/resources/scada-symbols` | |
| N27 | Resources | Scripts | `/resources/javascript-library` | |
| N28 | Resources | Files | `/resources/resources-library` | |
| N29 | Security | Two-factor authentication | `/security-settings/2fa` | |
| N30 | Security | OAuth 2.0 | `/security-settings/oauth2` | |
| N31 | Security | Self registration | `/security-settings/selfRegistration` | |
| N32 | Security | Secrets storage | `/security-settings/secrets` | Not in original brief |
| N33 | Security | Audit logs | `/security-settings/auditLogs` | |
| N34 | Platform | Version control | `/features/vc` | |
| N35 | Platform | Task manager | `/features/taskManager` | Not in original brief |
| N36 | Platform | Scheduler | `/features/scheduler` | |
| N37 | Platform | Settings | `/settings` | |
| N38 | Platform | API usage | `/usage` | |
| N39 | Edge management | Agents (NEW) | `/edgeManagement/agents` | |
| N40 | Edge management | Edges | `/edgeManagement/edges` | |
| N41 | Edge management | Profiles | `/edgeManagement/profiles` | |
| N42 | Edge management | Templates | `/edgeManagement/templates` | |
| N43 | — | Trendz analytics | `/analytics` | Separate analytics product; likely out of scope |
| N44 | — | Mobile apps | `/mobile-center` | Mobile center |
| N45 | Top bar | Search / "Go to..." combobox | — | Global command palette |
| N46 | Top bar | User menu ("Tenant administrator") | — | Account/profile/billing entry expected here — not yet expanded |

## Brief items vs. observed navigation

| Brief item | Where it appears | Status |
|---|---|---|
| Calculated Fields | Data processing → Calculated fields | O |
| Integrations Center | Integrations group (`/integrationsCenter/...`) | O |
| Advanced Features | Not a sidebar label; features live under Platform / Devices & assets (`/features/...`) | O (renamed) |
| Resources | Resources group (5 items) | O |
| Notification Center | Monitor → Notifications | O |
| White Labeling | Top-level item | O |
| Roles | Customers & users → Roles | O |
| Groups (Entity Groups) | No sidebar entry; every entity list has "All" and "Groups" tabs (devices, assets, customers, users, dashboards) | O |
| Solution Templates | IoT Hub → Solution templates | O |
| Mobile Center | Mobile apps (`/mobile-center`) | O |
| Security | Security group (5 items) | O |
| Account / Billing | Not in sidebar; expected in user menu or Settings | To verify |

Items observed but not in the brief: AI Assistant, IoT Hub, Reports, Emulators, Secrets storage,
Task manager, Edge Agents, Trendz analytics, Alarm rules. Scope decision needed in Phase 2.

## Default sub-routes (observed redirects, 2026-12-09)

Opening a section lands on a default child route:

| Section | Lands on |
|---|---|
| `/ai-assistant` | `/ai-assistant?getStarted=true` |
| `/dashboards` | `/dashboards/all` |
| `/alarms` | `/alarms/alarms` (tabs: Alarm list, Alarm rules → `/alarms/alarm-rules`) |
| `/notification` | `/notification/inbox` |
| `/reporting` | `/reporting/templates` |
| `/entities/devices`, `/entities/assets`, `/entities/entityViews`, `/customers`, `/users` | `…/all` |
| `/white-labeling` | `/white-labeling/whiteLabel` |
| `/resources/widgets-library` | `/resources/widgets-library/widget-types` |
| `/security-settings/oauth2` | `/security-settings/oauth2/domains` |
| `/settings` | `/settings/home` |
| `/edgeManagement/agents`, `/edgeManagement/edges` | `…/all` |
| `/edgeManagement/profiles` | `/edgeManagement/profiles/agent` |
| `/edgeManagement/templates` | `/edgeManagement/templates/ruleChains` |
| `/mobile-center` | `/mobile-center/bundles` |

Detail routes: `/dashboards/all/{id}`, `/ruleChains/{id}`, `/profiles/deviceProfiles/{id}`.

## Detail panels (row click opens a right-side details drawer)

| Entity | Header actions | Tabs |
|---|---|---|
| Device | Open details page, Manage credentials, Manage owner and groups, Check connectivity, Delete, Generate dashboard with AI, Copy device Id, Copy access token | Details, Attributes, Latest telemetry, Calculated fields, Alarm rules, Alarms, Events, Relations, Audit logs, Version control |
| Asset | Manage owner and groups, Delete, Copy asset Id | Details, Attributes, Latest telemetry, Calculated fields, Alarm rules, Alarms, Relations, Audit logs, Version control |
| Customer | Manage users / customers / assets / devices / entity views / edges / agents / dashboards, Manage owner and groups, Delete, Copy customer Id | Hierarchy, Details, Attributes, Latest telemetry, Alarm rules, Alarms, Relations, Audit logs, Version control |
| User | Display activation link, Resend activation, Login as Customer User, Manage owner and groups, Delete, Copy user Id | Details, Attributes, Latest telemetry, Alarms, Relations, Audit logs, API keys |
| Device profile | Export, Make default, Delete, Copy Id | Details, Transport configuration, Calculated fields, Alarm rules, Device provisioning, Audit logs, Version control |

Tab contents seen (all empty states on the demo data):
- Attributes: scope selector (Client attributes default), table Last update time / Key / Value, "No attributes found".
- Latest telemetry: same table, "No telemetry found".
- Alarms: "Filter: Active", time window "For all time", columns Created time, Originator, Type, Severity, Assignee, Status, Details.
- Events: Event type selector (default Error), window "last 15 minutes", columns Event time, Server, Method, Error.
- Relations: Direction (From), columns Type, To entity type, To entity name.
- Audit logs: filter, window "last 1 day", columns Timestamp, User, Type, Status, Details.
- Version control: repository URL, default branch, read-only, merge commits, auth method (password/token), Check access, Save.
- Device Details form: Name, Device profile (link), Label, Assigned firmware/software, Is gateway, Description.
- Customer Details form: Title, Country, City, State, Zip, Address 1/2, Phone (country code), Email, Allow white labeling, Home dashboard, Hide toolbar, Description, Custom menu.
- User Details form: Email, First/Last name, Phone, Language, Unit system, Default dashboard, Always fullscreen, Home dashboard, Hide toolbar, Description, Custom menu, Customer name.
- Device profile Details: Name, Default rule chain, Mobile dashboard, Queue, Default edge rule chain, Assigned firmware/software, Description.

Settings tabs: Home, Mail server, Notifications, Repository, Auto-commit, AI models.

## Editors

- **Dashboard** (`/dashboards/all/{id}`): a new empty dashboard opens in edit mode. Toolbar: Layouts, States, Save, Cancel, Add widget, Add new widget, Configure with AI. Footer shows the platform version (observed: 4.4.2 PAAS).
  "Add new widget" opens a bundle picker (Installed / IoT Hub, search) with 31 system bundles: Charts, Cards, Alarm widgets, Tables, Count widgets, Maps, Analogue gauges, Buttons, Control widgets, Status indicators, SCADA symbols, 5 SCADA symbol packs, Liquid level, Digital gauges, Entity admin, Input, Gateway, Edge, Entity, Home page, Navigation, Date, HTML, GPIO, Advanced analytics, Device Emulator, Files.
- **Rule chain** (`/ruleChains/{id}`): name field, node search, node palette by category, canvas with an Input node.
  - Filter: alarm status filter, asset profile switch, check fields presence, check relation presence, device profile switch, entity type filter/switch, gps geofencing filter, message type filter/switch, script, switch.
  - Enrichment: calculate delta, customer attributes/details, fetch device credentials, originator attributes/fields/telemetry, related device attributes, related entity data, tenant attributes/details.
  - Transformation: change originator, copy/delete/rename keys, deduplication, duplicate to group / by name / to related, json path, script, split array msg, to email.
  - Action: add/remove group, calculated fields and alarm rules, change owner, create/clear alarm, copy to view, create/delete relation, delete attributes, device state, generate (dashboard) report, generator, gps geofencing events, integration downlink, log, math function, message count, push to edge, rest/rpc call reply, rpc call request, save attributes, save time series, save to custom table, synchronization start/end (plus deprecated nodes).
  - Analytics: aggregate latest, aggregate stream, alarms count.
  - External: AI request, aws lambda/sns/sqs, azure iot hub, gcp pubsub, kafka, mqtt, rabbitmq, rest api call, send email/notification/sms, send to slack, twilio sms/voice.
  - Flow: acknowledge, checkpoint, output, rule chain.
- **Alarm rule** dialog: alarm type, entity type, device profile, arguments, trigger conditions with severity and schedule ("Active all the time"), clear conditions, advanced settings. Condition editor: Simple/Script, And/Or, argument filters with preview, Simple/Duration/Repeating. Save request not observed (open unknown).
- **Calculated field** dialog: see LEDGER (observed `POST /api/calculatedField`).
