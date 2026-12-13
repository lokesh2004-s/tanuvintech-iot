# Tanuvintech IoT Platform

Self-hostable IoT platform: 1,000 devices on one 4 vCPU / 8 GB / 200 GB server, run with `docker compose`.

**Status:** Phase 3 build complete (milestones M0 to M10); the owner's final verification is next. See
[CHANGELOG.md](CHANGELOG.md). What is built, deferred and out of scope is listed item by item in
[docs/LEDGER.md](docs/LEDGER.md).

## Documentation

| Read this | For |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Scope decisions, components, data model, sizing, milestones |
| [docs/OPERATIONS.md](docs/OPERATIONS.md) | Production install, TLS, backups and restore, upgrades, retention, monitoring, load-test results |
| [docs/SECURITY.md](docs/SECURITY.md) | Authentication, tenant isolation, device tokens, rate limits, audit log, security review and accepted risks |
| [docs/DEVICE_API.md](docs/DEVICE_API.md) | MQTT and HTTP API for devices, provisioning |
| [docs/openapi.yaml](docs/openapi.yaml) | REST endpoints seen on the reference, each marked as served or not (the running server also has `/swagger-ui/index.html`) |
| [docs/WEBSOCKET.md](docs/WEBSOCKET.md) | Live data protocol, limits and error codes |
| [docs/RULE_NODES.md](docs/RULE_NODES.md) | Rule nodes and TBEL scripts |
| [docs/WIDGETS.md](docs/WIDGETS.md) | Widget bundles, maps, Content-Security-Policy |
| [docs/i18n/ta_IN-review.md](docs/i18n/ta_IN-review.md) | Tamil translation: what still needs a reviewer |
| [docs/PROVENANCE.md](docs/PROVENANCE.md), [ui/PROVENANCE.md](ui/PROVENANCE.md) | Where the code comes from, every changed upstream file |
| [docs/LEDGER.md](docs/LEDGER.md) | Every obligation with its test or its reason, open questions |
| [docs/discovery/](docs/discovery/) | What was observed on the reference in Phase 1 |

## Layout

| Path | What it is |
|---|---|
| `backend/` | Server: a fork of the Apache-2.0 ThingsBoard CE server at tag `v4.3.1.9`, built as one monolith JVM (PostgreSQL 16 + TimescaleDB, in-process queue). New code lives under `org.tanuvintech.*`. |
| `ui/` | Web UI: a fork of the CE Angular UI (`ui-ngx`) at the same tag, branded "Tanuvintech", in English and Tamil (`ta_IN`, machine draft under review: [docs/i18n/ta_IN-review.md](docs/i18n/ta_IN-review.md)). New code lives under `ui/src/app/tvt/`. |
| `deploy/` | `docker-compose.yml` for local development, `.env.example`, the demo seed config, image Dockerfiles, nginx config. |
| `simulator/` | Virtual devices over MQTT and HTTP, and the load test. |
| `tests/e2e/` | Playwright flows F1 to F6 and the screen walks, run against the compose stack. |
| `tests/deploy/` | Restore, TLS smoke and TimescaleDB upgrade tests of the production stack. |
| `tools/brand-check/` | `tb-brand-check`: fails if the upstream name, logo or marketing text is in the built UI or (`--sources`) in mail templates, server messages, system data and error pages. |
| `tools/docs-check/` | `docs-check`: fails if a document names a file, heading, variable or test that does not exist. |
| `tools/i18n/` | `ta-in-check`: the Tamil missing-key check (fails on any missing in-scope key or placeholder mismatch). |
| `docs/` | Discovery results, architecture, obligation ledger, provenance. |

## License and provenance

Apache-2.0 ([LICENSE](LICENSE), [NOTICE](NOTICE)). The server and the UI are forks of ThingsBoard CE 4.3.1.9 (Apache-2.0);
no PE or Cloud source is used. Tanuvintech is not affiliated with the upstream project.

Where code comes from, and every changed upstream file, is recorded in [docs/PROVENANCE.md](docs/PROVENANCE.md) and
[ui/PROVENANCE.md](ui/PROVENANCE.md). Upstream files keep their Apache-2.0 headers; new files
say `Tanuvintech code, not derived from ThingsBoard CE`.

## Local development

Requirements: Git (`yarn install` needs it too), Docker with Compose v2, JDK 17, Maven 3.9, Node.js 20.19+/22/24 and
Yarn 1.x. On Windows, any `core.autocrlf` setting works (`.gitattributes`).
The server and the UI are built on the host; the images only copy the results.

1. Build the server jar (15 to 25 minutes the first time):

   ```sh
   mvn -B -f backend/pom.xml -pl application -am package -Dtest='org/tanuvintech/**/*Test' -Dsurefire.failIfNoSpecifiedTests=false
   ```

2. Build the UI and check the branding:

   ```sh
   cd ui && yarn install --frozen-lockfile && yarn build:prod && cd ..
   node tools/brand-check/tb-brand-check.mjs ui/target/generated-resources/public
   ```

3. Configure and start the stack:

   Create the file `deploy/.env` with one line, any database password for this PC:

   ```
   TVT_DB_PASSWORD=choose-a-local-password
   ```

   Do not copy `deploy/.env.example` for this: it is the production file (port 80, a real mail server). Then:

   ```sh
   cd deploy
   docker compose up --build
   ```

   The first start installs the database schema and system data (a minute or two). Then open
   <http://localhost:8080>. MQTT listens on port 1883. Mail sent by the server lands in the Mailpit catcher at
   <http://127.0.0.1:8025> (nothing leaves the PC; production mail: docs/OPERATIONS.md "Outgoing mail").

The first system administrator comes from the seed config, [deploy/seed/demo.env](deploy/seed/demo.env). Those are demo
credentials for local development only; change the password after the first login.

To get a first tenant: sign in as the system administrator, add a tenant under **Tenants**, open its administrators
(**Manage tenant admins**) and add a user. The activation mail is in Mailpit; its link sets the password.

To start again from an empty database: `docker compose down -v`.

## Checks

| Check | Command |
|---|---|
| Server build and unit tests | step 1 above |
| License headers | `mvn -f backend/pom.xml com.mycila:license-maven-plugin:check` |
| Brand check and its tests | `node tools/brand-check/tb-brand-check.mjs ui/target/generated-resources/public`, `node tools/brand-check/tb-brand-check.mjs --sources` and `node --test tools/brand-check/tb-brand-check.test.mjs` |
| Documentation check (links, paths, variables, tests) and ledger | `node tools/docs-check/docs-check.mjs` and `node tools/discovery/gen-ledger.js` |
| Tamil missing-key check and UI logic tests | `node tools/i18n/ta-in-check.mjs` and `node --test tools/i18n/ta-in-check.test.mjs ui/src/app/tvt/i18n/tvt-locale-core.test.mjs ui/src/app/tvt/home/tvt-home-core.test.mjs ui/src/app/tvt/auth/refresh-turn.test.mjs` (Node.js 24) |
| LF line ends in a Windows clone of the last commit | `sh tests/deploy/windows-clone.sh` |
| Secret scan | `docker run --rm -v "$PWD:/repo" zricethezav/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact` |
| Integration tests (TimescaleDB in Testcontainers): all `Tvt*IT` suites | `mvn -B -f backend/pom.xml -pl application -am test -Dtest='org/tanuvintech/**/*IT' -Dsurefire.failIfNoSpecifiedTests=false -Dlicense.skip=true` (one suite: `-Dtest=TvtDeviceApiIT`) |
| Restore, TLS smoke and TimescaleDB upgrade tests (Docker, Linux shell) | `tests/deploy/restore-test.sh`, `tests/deploy/smoke-tls.sh`, `tests/deploy/timescale-upgrade-test.sh` (docs/OPERATIONS.md §8) |
| Simulator tests | `cd simulator && node --test` |
| E2E flows F1 to F6 and screen walks (stack from step 3 running) | `cd tests/e2e && npm ci && npx playwright install chromium && npx playwright test` |

CI runs all of them except the three deploy tests on every push and pull request (`.github/workflows/ci.yml`).

## Device API and simulator

Devices send telemetry and attributes over MQTT (port 1883, access token as the user name) or HTTP
(`POST /api/v1/{token}/telemetry`); see [docs/DEVICE_API.md](docs/DEVICE_API.md). [simulator/](simulator/README.md) runs up
to 1,000 virtual devices against a running stack. Its tokens come from `tvt-sim seed` and stay in `simulator/.tokens/`,
which is never committed. Load-test results are in [docs/OPERATIONS.md](docs/OPERATIONS.md) ("Load test").

## Rules for contributors

- Secrets only through environment variables; `.env`, certificates and `docs/discovery/evidence/` are never committed.
- Changed upstream files get a `Modified by Tanuvintech: <reason>` comment and a row in the matching PROVENANCE.md.
- No proprietary ThingsBoard PE/Cloud source. Cloud-only screens are rebuilt from observed behaviour (docs/LEDGER.md).
- No ThingsBoard name, logo, favicon or marketing text in the product; `tb-brand-check` enforces this for the UI and the server-side texts; `tests/e2e/specs/m8-brand-runtime.spec.ts` for API responses, emails and error pages.
