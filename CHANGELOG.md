# Changelog

All notable changes to the Tanuvintech IoT Platform. One entry per milestone (docs/ARCHITECTURE.md §11).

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
