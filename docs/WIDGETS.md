# Widgets and dashboards

Status: implemented in M5. The dashboard engine, the widget editor and the system widget library are the CE
v4.3.1.9 ones (`ui/`, `backend/application/src/main/data/json/system/`). This page records the library's
**scope**, the **map keys** and the **CSP** facts. The public share is in [SECURITY.md](SECURITY.md#4b-public-dashboards-m5).

## Library scope

Picker bundles observed on the reference (LEDGER L201-L226) and what the fork installs. "System bundle" is the alias
the server creates on install (`InstallScripts.loadSystemWidgets`).

| LEDGER | Bundle | System bundle alias | Scope | Installed |
|---|---|---|---|---|
| L201 | Charts | `charts` | IN | yes |
| L202 | Cards | `cards` | IN | yes |
| L203 | Alarm widgets | `alarm_widgets` | IN | yes |
| L204 | Tables | `tables` | IN | yes |
| L205 | Count widgets | `count_widgets` | IN | yes |
| L206 | Maps | `maps_v2` | IN | yes |
| L207 | Analogue gauges | `analogue_gauges` | IN | yes |
| L208 | Buttons | `buttons` | IN | yes |
| L209 | Control widgets | `control_widgets` | IN | yes |
| L210 | Status indicators | `status_indicators` | IN | yes |
| L211 | Liquid level | `liquid_level_tanks` | IN | yes |
| L212 | Digital gauges | `digital_gauges` | IN | yes |
| L213 | Entity admin widgets | `entity_admin_widgets` | IN | yes |
| L214 | Input widgets | `input_widgets` | IN | yes |
| L215 | Entity widgets | `entity_widgets` | IN | yes |
| L216 | Home page widgets | `home_page_widgets` | IN | yes |
| L217 | Navigation widgets | `navigation_widgets` | IN | yes |
| L218 | Date | `date` | IN | yes |
| L219 | HTML widgets | `html_widgets` | IN | yes |
| L221 | Gateway widgets | `gateway_widgets` | IN (D2) | yes |
| L220 | SCADA symbols (+5 packs) | `scada_symbols`, `general_high_performance_scada_symbol`, `high_performance_scada_energy_system`, `high_performance_scada_fluid_system`, `high_performance_scada_oil_gas`, `scada_fluid_system` | OUT (D4) | no |
| L222 | Edge widgets | `edge_widgets` | OUT | no |
| L223 | GPIO widgets | `gpio_widgets` | DECIDE | no (hidden until decided; remove it from the exclusion list to install it) |
| L224 | Advanced analytics | none in CE | OUT | no (not in CE) |
| L225 | Device Emulator | none in CE | OUT | no (not in CE) |
| L226 | Files | none in CE | DECIDE | no (not in CE) |

How it is enforced:

- `tvt.widgets.excluded-bundles` (env `TVT_WIDGETS_EXCLUDED_BUNDLES`) lists the excluded aliases.
- A fresh install skips those bundles and every widget type that only they use. When `scada_symbols` is excluded it
  also skips the SCADA symbol images. A type that an in-scope bundle also lists is kept.
- On every start, `TvtWidgetScope` removes excluded **system** bundles from an existing database, and the widget
  types that only they use. Tenant bundles are never touched. It is idempotent.
- Known gap: SCADA symbol images uploaded to an existing database by an earlier version stay in the image library.
  They are harmless and can be deleted from the UI (`tvt_m5_scada_images`).

Tests: `TvtWidgetsIT` (installed set, cleanup of an injected excluded bundle, map keys, no upstream keys in the
shipped widget files) and the M5 E2E spec `widget-bundles.spec.ts` (one widget from each in-scope bundle renders in a
real browser under the production CSP).

## Map keys

The upstream library shipped shared public Google Maps and HERE keys in four widget definitions and in the UI map
models. They are removed. Map layers resolve keys in this order:

1. the key typed into the widget's own settings;
2. the operator's key: `TVT_MAP_GOOGLE_API_KEY` / `TVT_MAP_HERE_API_KEY` (served to the UI by
   `GET /api/noauth/tvt/map-keys`, cached 5 minutes);
3. none: the layer falls back to **OpenStreetMap**, which needs no key. The default layer of new map widgets is
   OpenStreetMap already.

Keys for Google/HERE are browser keys by design. They are visible to anyone who can open a dashboard that uses them,
so restrict them to your domain (HTTP referrer) in the provider's console.

## Map tiles

OpenStreetMap layers (the default layer of every map widget, and the fallback for Google and HERE layers without a
key) load their tiles from the volunteer-run `tile.openstreetmap.org` unless you set your own tile server. The
[OSM tile usage policy](https://operations.osmfoundation.org/policies/tiles/) does not allow heavy use, and the
[OSMF licence FAQ](https://osmfoundation.org/wiki/Licence_and_Legal_FAQ) says those tiles are not meant for commercial
use; a busy site can be blocked without notice. The public server is fine for development and trials.

For production set, in `deploy/.env`:

- `TVT_MAP_TILE_URL`: a Leaflet tile URL from your own tile server or a paid provider, for example
  `https://tiles.example.com/{z}/{x}/{y}.png`. It must start with `https://` and contain `{z}`, `{x}` and `{y}`; a
  provider key goes in the URL (it is a browser key, so restrict it to your domain). A URL that breaks these rules is
  ignored with an error in the server log, and maps keep the public server.
- `TVT_MAP_TILE_ATTRIBUTION`: the credit shown in the corner of every map, as plain text. Use the wording your
  provider requires; maps built from OpenStreetMap data must credit OpenStreetMap (ODbL). Empty means
  `© OpenStreetMap contributors`.

The setting replaces the tiles of every `OpenStreetMap.*` layer (Mapnik and HOT) in the current and the legacy map
widgets, including the Google/HERE fallback. Google, HERE and "custom" layers keep the server they name; a custom layer
starts with the public OpenStreetMap address, so type your provider's. The values reach the browser through `GET /api/noauth/tvt/map-keys` (cached 5 minutes), so reload open
dashboards after a change. While `TVT_MAP_TILE_URL` is empty the server logs a warning at start.

The credit is always shown: the default OpenStreetMap layer carries `© OpenStreetMap contributors`, an operator tile
server carries `TVT_MAP_TILE_ATTRIBUTION`. Only the small layer-picker previews hide it, as upstream does.

### Layers that need an agreement with the provider

Esri (satellite, street, topographic and the hybrid labels), CARTO and Tencent layers work without a key, but their
commercial use needs an agreement or a paid plan with the provider. They are **off** by default:

- new map widgets offer the street map only (upstream also added Esri Satellite and Hybrid layers);
- a widget that already lists such a layer leaves it out; a map with no other layer shows the default OpenStreetMap layer;
- the widget settings show these layers greyed out. A CARTO layer with its own API key works.

After you have an agreement, list the provider in `deploy/.env`, for example `TVT_MAP_EXTRA_PROVIDERS=esri` (comma-separated:
`esri`, `carto`, `tencent`). Satellite maps are also available from Google or HERE with your own key (above).

Tests: `TvtMapKeysControllerTest` (URL rules, default credit), `TvtWidgetsIT#mapKeysComeFromTheEnvironment` and the
E2E spec `map-tiles.spec.ts` (tiles come from the operator's server and the credit is visible; without one the
OpenStreetMap credit is visible; no request goes to Esri, CARTO or Tencent unless the provider is enabled).

## Content-Security-Policy

The production CSP is in `deploy/nginx/snippets/tvt-security-headers.conf`. The M5 browser check is
`tests/e2e/specs/widget-bundles.spec.ts`. It renders a dashboard with a widget from every in-scope bundle under the
production CSP, with and without `'unsafe-eval'`. The result is recorded in OPERATIONS.md "CSP" and in LEDGER
`tvt_m1_csp_unsafe_eval`.

- Measured in M5 (Chromium, 2026-12-10): a dashboard with one widget from each of the 20 in-scope bundles renders
  under the production CSP with **0 CSP violations and 0 widget errors**.
- `'unsafe-eval'` stays. Without it the same dashboard logs 175 blocked `eval` calls and **all 20 widgets fail**
  ("Widget Error"). The widget engine compiles each widget's component and JavaScript at runtime. Removing it would
  mean precompiling widgets, which is not planned.
- Google map layers load `https://maps.googleapis.com`, which `script-src 'self'` blocks. If you use them, set
  `TVT_CSP_SCRIPT_SRC_EXTRA=https://maps.googleapis.com`. Only `https://host` sources are accepted. Tiles from
  OpenStreetMap, HERE and others are images, which `img-src https:` already allows.
