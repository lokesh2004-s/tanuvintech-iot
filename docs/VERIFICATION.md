# Phase 4 verification

Independent verification of commit `0b15799` (`main`), 2026-12-12, by a session that built none of it. The CHANGELOG,
the ledger and the hand-over notes were not taken as proof. Nothing in the product was changed.

## Verdict: ready with conditions

The platform works. A clean install runs, all six flows work in a real browser, tenant and customer isolation held
in every probe, and backup, restore, TLS and upgrade tests pass. It should **not** face the internet yet.

| # | Condition | When |
|---|---|---|
| 1 | Fix V1 (password-reset links can point to an attacker's site), or apply the stopgap below | before any public exposure |
| 2 | Decide V2 (undocumented API keys): remove or restrict them, or document and audit them | before any public exposure |
| 3 | Fix V3 (integration tests and CI cannot run from a clean clone) | before the first push |
| 4 | Fix V4 (a refresh token replayed within 10 s is accepted) | before production |
| 5 | Run the checks under "Not tested" on the real server | before production |

The other defects are for the owner to schedule.

The fixes made since then are listed under [Fixes (2026-12-13)](#fixes-2026-12-13). Everything else in this report
describes `0b15799` as it was tested.

## Fixes (2026-12-13)

All 13 defects were worked on in two steps. V1, V2, V3 and V5 were fixed in `16ed92a` by the session that found them. The
others were fixed, and those four reviewed, by another session, which also wrote this section. So this part is not
independent verification. The findings under [Defects](#defects) are unchanged.

"Seen failing" means that the new test was run against the unfixed code first and failed there.

| # | Status | What changed | Regression test |
|---|---|---|---|
| V1 | Fixed | Links use `TVT_BASE_URL`, never the request. Both compose files set it and the server refuses a malformed value at start | `TvtAuthHardeningIT`, `TvtLinkBaseUrlTest` |
| V2 | Fixed: removed | Endpoints, sign-in, API documentation and UI of API keys. Rows from an older build stay in the table, unusable (OPERATIONS.md §7.1) | `TvtAuthHardeningIT.apiKeysAreNotProvided` (old key refused, no endpoint left for anyone) |
| V3 | **Fixed for our suites and CI; CE security tests limited** (below) | The test base class switches off the LwM2M test credentials, which are off in the product too | All `Tvt*IT` suites from a clean clone |
| V4 | Fixed | The server refuses a used refresh token at any time. The tabs of a browser take turns and share the new pair | `TvtVerificationFixesIT`, `RefreshTokenServiceTest`, `verification-fixes.spec.ts` (two tabs), `refresh-turn.test.mjs`. Seen failing |
| V5 | Fixed with V1 | The address in the links includes the port | `f6-customer-user.spec.ts` opens the link as mailed |
| V6 | Fixed | `.gitattributes` keeps LF in the files the containers use | `tests/deploy/windows-clone.sh`, also in CI. Seen failing |
| V7 | Fixed | No IoT Hub tab, card or link in the widget picker | `verification-fixes.spec.ts`. Seen failing |
| V8 | Fixed | `/api/system/info`, the whole API documentation, and no Edge rules for new tenants. Existing tenants keep theirs; they never fire. Java class names and the service types `TB-CORE` and so on stay, because the API accepts them as values | `m8-brand-runtime.spec.ts`, `ApiDocsBrandingTest`, `TvtVerificationFixesIT` |
| V9 | Fixed in the code | 429 with `Retry-After`, as documented. Devices never call the login, and unknown users get the same answer. The login page shows the reason | `LoginGuardTest`, `TvtAuthHardeningIT`, `verification-fixes.spec.ts`. Seen failing |
| V10 | Fixed in the document | The codes are CE's, and existing applications may rely on them: `/api/rpc` 504, the older `/api/plugins/rpc` 408 and 409 | `TvtDeviceApiIT.mqttServerSideRpc`, `TvtVerificationFixesIT.twoWayRpcToAnOfflineDevice` |
| V11 | Fixed | A socket that does not sign in within 10 s is closed with 1008, also when nothing else happens on the server | `TvtVerificationFixesIT.silentWebSocketIsClosedAfterTheAuthTimeout`. Seen failing |
| V12 | Fixed | No console error, "0 of 0", and the Home numbers are read again every 10 s (15 s since the new Home page of 2026-12-24) while the page is visible | `verification-fixes.spec.ts`. Seen failing |
| V13 | Fixed | The three documents, and the README gaps under "Fresh install" | `gen-ledger.js` and `docs-check` run in CI |

### V4: is a tolerance needed for several tabs?

No token is accepted twice any more. One tolerance stays, and SECURITY.md §2 already described it: a token used again
within 10 s is refused, but the session is not revoked. Without it, two tabs that refresh at the same moment would sign
the user out. On `https` and on `localhost` the tabs take turns, so only one request is sent. Over plain `http` on another host name
browsers offer no lock; there the second tab is refused and uses the pair of the first. What remains: a thief who replays
a token within those 10 s gets nothing, but is not detected either. If the answer to a refresh is lost on the network,
the user has to sign in again.

### V3: CE tests that still need upstream's fixtures

The repository never commits certificates or keystores, so these upstream tests fail from a clean clone. Neither CI nor
the commands in the README run them.

| Tests | Missing file |
|---|---|
| `CertPemCredentialsTest` (rule-engine-components) | `src/test/resources/pem/*.pem` |
| `DeviceProvisionServiceTest`, `DefaultTransportApiServiceTest` | `provision/x509ChainProvisionTest.pem` |
| CoAP security: `CoapClientX509SecurityJksIntegrationTest`, `CoapClientX509SecurityPemIntegrationTest` | `coap/credentials/` |
| LwM2M: every test based on `AbstractSecurityLwM2MIntegrationTest` (no-security, PSK, RPK and X.509) | `lwm2m/credentials/*.jks` |
| Every other CE test that starts the whole server | `application-test.properties` names the LwM2M keystores |

To run them, fetch the files from the public Apache-2.0 release and do not commit them (`.gitignore` covers them):

```sh
git clone --depth 1 --branch v4.3.1.9 https://github.com/thingsboard/thingsboard.git ../tb-fixtures
for d in application/src/test/resources/coap application/src/test/resources/lwm2m \
         application/src/test/resources/provision \
         rule-engine/rule-engine-components/src/test/resources/pem; do
  cp -r "../tb-fixtures/$d/." "backend/$d/"
done
```

`ApiKeyEdgeTest` and `ClientDocsExampleTest` fail in any case: they call the API-key endpoints that V2 removed. The
DigiCert root under `backend/application/src/main/data/certs/azure/` is not needed: only the Azure IoT Hub rule node reads
it, and that node is out of scope and refused by the server.

### Results from a clean clone (2026-12-13)

Commit `42d6539` was cloned with `core.autocrlf=true`, as Git for Windows does, into an empty folder, and everything
below was built and run there. The Maven, yarn and Docker caches of the PC were used. The commit after it changes only
this file and `tools/docs-check/docs-check.mjs`; for that one the docs, ledger, brand-source, Windows-clone and gitleaks
checks were repeated, not the test suites.

| Check | Result |
|---|---|
| Unit tests and server jar (CI command) | 80 of 80 passed |
| Integration tests (CI command) | 121 of 121 passed, none skipped: the 113 from before and 8 new |
| Licence headers, brand check (sources and built UI), gitleaks (whole history) | Passed, 0 findings |
| Missing Tamil keys | 0 of 4505 |
| Node unit tests; simulator | 9 and 23 passed; 8 passed |
| UI install and production build | Passed |
| `tests/deploy/windows-clone.sh` | Passed; the dev and production stacks also started from this clone |
| Full E2E suite, one uninterrupted run | 47 of 47 passed in 8.6 minutes |
| `tests/deploy/smoke-tls.sh` (production compose, self-signed certificate) | Passed, 104 checks |
| `docs-check` | **Failed at `42d6539`**: it looked for the folder of the DigiCert root, which a clone does not have. Corrected in the next commit |

Checked by hand on the dev stack and again through the production nginx over HTTPS:

- V1: three password-reset requests with forged `Host`, `X-Forwarded-*` and `Forwarded` headers. All links in the mails
  had the configured address.
- V2: a key written straight into `api_key` gave no access. The answer is the one for any unknown sign-in scheme, a
  redirect (302) to the login page, not 401. The create, list, change and delete addresses answer 404.
- V4: a replay within 10 s got 401 and the session went on; of four requests at once, one succeeded; a replay after 10 s
  revoked the session.
- V5: on the dev stack the links kept the port (18180). The README's own address, port 8080, was only checked in the resolved
  compose file (`http://localhost:8080`), because another stack was using that port.

Not tested: a public domain with a Let's Encrypt certificate, GitHub Actions itself (its commands were run on a Windows PC),
browsers other than Chromium, and the CE tests listed above.

## Results per area

| Area | Result | Evidence |
|---|---|---|
| 1. Fresh install from the README | **Pass, with README gaps** | Server build 23:38 min with an empty Maven repository; UI build 3 min; `docker compose up` healthy 141 s after start |
| 2. Flows F1-F6, alarm rule, Tamil in a browser | **Pass** (activation links need a workaround, V5) | 4 hand-written walks, screenshots below |
| 3. Test suites from the clean export | **Fail as committed**, pass with 3 files added | V3 |
| 4. Security spot checks | **Isolation passes; 4 defects** | V1, V2, V4, V9 |
| 5. Ledger audit | **Pass, 1 weak row of 25** | L053 |
| 6. Licensing | **Pass** | File-by-file comparison with upstream |
| 6. Branding | **Partial** | V7, V8 |
| 7. Docs against the running system | **Mostly pass** | V2, V4, V9, V10, V11, V13 |

## 1. Fresh install

Exported with `git archive`, installed outside the repository as compose project `tvt-verify` with its own ports, volumes
and image tag. The commands in the README work, with these gaps:

| README step | Problem |
|---|---|
| Requirements | Git is not listed, but `yarn install` needs it (four git dependencies): "Couldn't find the binary git" |
| Clone on Windows | With `core.autocrlf=true` the shell scripts get CRLF and the server container stops with "not found", exit 127 (V6) |
| Build time | "About 15 minutes the first time" took 23:38 min here |
| After the first login | Does not say how to go from the system administrator to a first tenant and its administrator |
| Opening an activation link | The link has lost its port and does not open on `:8080` (V5) |

**Deviation:** this PC has no Git, so `yarn install` ran from an existing yarn cache. A UI install with an empty cache was
not shown to work. My stack also used a smaller Java heap (1.2 GB), because it shared Docker's 4 GB with the owner's stack.

## 2. Flows in the browser

My own Playwright steps, done in the UI wherever the repository's specs use REST.

| Flow | What was done | Result |
|---|---|---|
| Set-up | Tenant and administrator created in the UI, password set from the activation link | Pass after putting the port back (V5) |
| F1 | Device created; token shown once; then hidden in the dialogs and in the API | Pass |
| F2 | Simulator over MQTT, then HTTP; chart updated live without a reload (24 updates in 12 s each) | Pass |
| F3 | Three rule nodes dragged and three links drawn in the editor; notification rule and template made in the UI; 31 °C raised a critical alarm, the bell and an email; 4 °C cleared it | Pass |
| F4 | Field `t * 9 / 5 + 32`: 0, 10 and -18 °C gave 32, 50 and -0.4 °F | Pass |
| F5 | Dashboard built with the widget picker; dashboard and device made public; anonymous viewer saw live data, no edit controls, 5 of 5 writes refused (403) | Pass |
| F6 | Customer, user and device assignment; the user saw one device and no add or delete button; six tenant pages gave "Access Forbidden" | Pass |
| Alarm rule | Raise over 70, clear under 60: nothing at 70, raised at 71, stayed at 65, cleared at 59 | Pass |
| Tamil | Switched in the profile; four pages in Tamil, no raw keys | Pass |

Customer users can send telemetry to the devices assigned to them (HTTP 200). That is upstream behaviour, but the F6 spec
calls the role "read-only".

| | |
|---|---|
| ![Rule chain drawn in the editor](verification/21-f3-chain.png) F3 rule chain, before the last link was drawn | ![Bell with the new alarm](verification/28-f3-bell.png) F3 bell |
| ![Live chart over MQTT](verification/13-f2-live-chart-mqtt.png) F2 live chart | ![Anonymous public dashboard](verification/17-f5-anonymous-view.png) F5 anonymous view |
| ![Calculated field dialog](verification/31-f4-dialog.png) F4 field definition | ![Alarm raised by the rule](verification/34-alarm-rule-active.png) Alarm rule |
| ![Customer user's device list](verification/36-f6-customer-devices.png) F6 customer user | ![Home page in Tamil](verification/37-tamil-home.png) Tamil |

## 3. Suites from the clean export

| Suite | Result |
|---|---|
| Server unit tests | 72 of 72 (16 classes) |
| Integration tests, as committed | **108 errors in 113** (V3) |
| Integration tests, with 3 upstream key files added | 113 of 113 (17 suites, 20 min) |
| E2E | First run 37 passed, 2 failed, 1 not run, while I was building images on the same PC. The two failed files then passed 12 of 12 (two repeats) with nothing else running. The full suite was not repeated |
| Restore test, including point-in-time recovery | 32 of 32 checks |
| TLS smoke test | 104 of 104 checks |
| TimescaleDB upgrade test (2.22.1 to 2.32.3) | 12 of 12 checks |
| License headers | Pass |
| Brand check (built UI, `--sources`, its 9 tests) | Pass, 0 findings (but see V7 and V8) |
| Tamil missing keys | 4,505 keys, 0 missing |
| Tamil and Home logic tests; simulator tests | 18 of 18; 8 of 8 |
| Documentation check, ledger generator | Pass; `LEDGER.md` unchanged |
| Load sanity: 5 min at 100 msg/s, 200 devices, MQTT and HTTP | 29,999 sent, acknowledged and stored; 0 failures; p99 acknowledgement 55 ms |

I planted a defect for the brand, Tamil and documentation checks; each one failed as it should.

## 4. Security

| Check | Result |
|---|---|
| Cross-tenant and cross-customer REST: 38 endpoints x 3 attackers = 114 probes, most not in `openapi.yaml` | Pass: no data leaked, victim unchanged |
| WebSocket: ENTITY_DATA, ALARM_DATA, ALARM_COUNT, ENTITY_COUNT, TIMESERIES and a broad device query x 3 attackers | Pass, with a working control user |
| Public session: 19 writes and private reads | Pass: all 403; "make private" stops the old token |
| Lockout after 5 failures, same answer for unknown users; blocking by address; forged `X-Forwarded-For` ignored | Pass; wrong status code (V9) |
| Refresh token reused after 10 s revokes the session and is audited; within 10 s | Pass; **fail (V4)** |
| Logout and password change end the session; tokens stored hashed; BCrypt cost 12 | Pass |
| Device limit (60 posts at once: 21 accepted, 39 got 429); public login limit | Pass |
| Password-reset link with a forged Host header | **Fail (V1)** |
| API keys | **Fail (V2)** |
| gitleaks 8.28.0, full history (11 commits), repository config | Pass, 0 leaks |
| gitleaks with default rules and no allowlist | 737 hits, all under `backend/` and `ui/`, nearly all in upstream widget files. One is in a Tanuvintech test (`TvtMetricsAccessFilterTest.java`, line 17); I did not open it |
| Evidence files, device tokens, owner's personal data in files or history | Pass, none found |

Two things to know before publishing the repository: commit metadata carries the author's name and a personal email address,
and the first commit still holds the public map keys that upstream ships, which may trigger secret-scanning alerts.

## 5. Ledger audit

25 closed IN rows. "Covers" means I read the linked test, it exercises the item, and it passed in section 3.

| Category | Rows | Result |
|---|---|---|
| Screens | L001, L009, L012, L025, L033, L046 | Covers |
| Detail and editor | L047 | Covers |
| Detail and editor | L053 Dashboard editor and widget picker | **Weak:** no linked test opens the picker or adds a widget. I did both by hand and they work |
| REST | L068, L078, L098, L115, L126 | Covers |
| REST (static) | L137, L145, L154, L162 | Covers |
| WebSocket | L169, L177 | Covers |
| Entities | L186, L193 | Covers |
| Widget bundles | L206 | Covers, with one widget per bundle |
| Flows | L228, L231 | Covers |
| Device API | L241 | Covers |

- The two deferred IN rows (L017 Users page, L045 "Go to...") say plainly that they are not built.
- The OUT rows and the two DECIDE rows (L223, L226) match ARCHITECTURE.md §12 and its out-of-scope list. IoT Hub (L003) is
  OUT but still visible in one place (V7).
- I found no designed item presented as observed. V2 and V4 are cases where a security document states behaviour that the
  system does not have.

## 6. Licensing and branding

- LICENSE, NOTICE and both PROVENANCE files are present. Only Apache-2.0 SPDX headers are used, and no upstream header was lost.
- The upstream checkout I compared with is the public tag `v4.3.1.9`. Of 5,969 server files 5,815 are identical, 76 changed and
  78 added; of 3,787 UI files 3,657, 101 and 29. Every changed file is covered in PROVENANCE, and every added source file has a
  Tanuvintech header, so I found no code from 4.4 or later and no PE code.
- A text search over all 9,881 source files found no BUSL or PE license text, only the project's own notes about it. The UI language
  files still contain unused-looking upstream strings such as "Only on Tanuvintech Professional Edition"; I did not see them on any screen.
- All 17 emails checked, the login page, the menus and the error pages show only Tanuvintech. V7 and V8 are the exceptions.

## 7. Docs against the running system

| Document | Checked | Result |
|---|---|---|
| openapi.yaml | "Served" flag of the operations it lists (DELETE skipped) | Pass |
| WEBSOCKET.md | Bad token, token in the URL, unknown command, session limit; no auth frame | Pass; V11 |
| DEVICE_API.md | Three payload shapes, 400, CONNACK codes, attributes, shared updates, two-way RPC, token replacement, log redaction | Pass; V10 |
| RULE_NODES.md | All 46 nodes match the palette; Kafka and JavaScript refused on save | Pass |
| WIDGETS.md | Exactly the 20 listed bundles are installed; map-key endpoint | Pass |
| OPERATIONS.md | 7-day compression, 365-day retention, metrics not proxied; backup, restore, TLS and upgrade through the suites | Pass |
| SECURITY.md | Section 4 above | V2, V4, V9 |

## Defects

### High

**V1. Password-reset links can be pointed at another site.**
Anyone can request a reset for a known address with a forged Host header. The genuine email then links to the attacker's site
with a valid reset token; if the user clicks it, the attacker can take over the account.

1. Send `POST /api/noauth/resetPasswordByEmail` with the header `Host: attacker.invalid` and a user's email.
2. The mail links to `http://attacker.invalid:80/api/noauth/resetPassword?resetToken=...`.

Reproduced through both the development and the production nginx configuration. Cause: nginx passes on the Host it receives
and its 443 server accepts any name; the server builds links from it (`DefaultSystemSecurityService.getBaseUrl`).
**Stopgap (tested):** as system administrator, set the base URL in the general settings and prohibit other URLs
(`prohibitDifferentUrl`). OPERATIONS.md does not mention this.

**V2. API keys exist, although SECURITY.md says "Not provided".**
`POST /api/apiKey` works and the key signs in with `X-Authorization: ApiKey <value>`. A key:

- can be made without an expiry date;
- still works after logout and after a password change;
- is stored in clear text in the database;
- leaves no audit entry when created;
- can be created by one tenant administrator for another, and then signs in as that person, although "Login as" is off.

So someone who briefly controls a session can keep access after the password is reset.

**V3. The integration tests fail from a clean clone.**
`.gitignore` excludes `*.pem` and `*.jks`, so 23 upstream files were never committed and exist only on the developer's PC.
Every suite that starts the server fails on the missing `lwm2m/credentials/lwm2mserver.jks`.

1. Export or clone `0b15799` and run the integration-test command from the README.
2. 108 of 113 tests end in "Failed to load ApplicationContext".

The CI job `backend-security-it` runs the same command, so it should fail on the first push. One of the 23 files is not a
test file: `DigiCertGlobalRootG2.crt.pem` under `backend/application/src/main/data/certs/azure/`.

### Medium

**V4. A refresh token replayed within 10 seconds is accepted.**
SECURITY.md §2 and the ledger say it is refused. `RefreshTokenService.consume` lets it through, so a second, parallel session
starts. Mine refreshed three more times after the 10 seconds without being detected. The integration test sets the grace period
to 0, so it cannot see this. To reproduce: log in, then call `POST /api/auth/token` twice with the same refresh token.

**V5. Activation, reset and login links lose the port.**
On the README's default `http://localhost:8080`, the activation link starts with `http://localhost/` and cannot be opened. Cause:
nginx forwards `$host`, which has no port. The F6 spec takes only the token out of the link, so it does not notice. Production
on port 443 is not affected.

**V6. A Windows clone with `core.autocrlf=true` does not start.**
There is no `.gitattributes`; `deploy/server/entrypoint.sh` gets CRLF and the container exits with 127. The CHANGELOG mentions
the missing file; the README does not.

### Low

| # | Defect | How to see it |
|---|---|---|
| V7 | The widget picker shows an "IoT Hub" tab, which is OUT. It is empty and calls an address that never resolves ([screenshot](verification/12-iot-hub-tab.png)) | Edit a dashboard, "Add widget" |
| V8 | Upstream name still visible: `/api/system/info` returns "ThingsBoard Server Application" to every signed-in user; the API docs, open without login, name their definition "thingsboard" and link to upstream's site ([screenshot](verification/42-swagger-ui.png)); each new tenant gets two "Edge" notification rules (Edge is OUT), one saying "between TB and Edge" ([screenshot](verification/22-notification-rules.png)) | Open `/swagger-ui/index.html`; Notification center, Rules |
| V9 | A locked user gets 401 without `Retry-After`; SECURITY.md §2 and §5a say 429 with it | Six wrong passwords |
| V10 | `POST /api/rpc/twoway/...` answers 504 for "no reply" and "offline"; DEVICE_API.md §5 says 408 and 409 | Call it for an offline device |
| V11 | A WebSocket that never authenticates was still open after 75 s; WEBSOCKET.md says it closes | Connect to `/api/ws` and send nothing |
| V12 | Browser console error (`reading 'authority'` of null) when opened signed out; the pager of an empty table shows "1 - 0 of 0"; the alarm count on the Home page changes only after a reload | Open `/login`; an empty Calculated fields page; raise an alarm with Home open |
| V13 | Document slips: the ledger says D1-D13 (there are D15); ARCHITECTURE.md gives 263 obligations (there are 241); DEVICE_API.md §7 says the tenant rate limits are not in the integration tests, but they are | Read the files |

## Not tested

| What | Why |
|---|---|
| The real server (4 vCPU, 8 GB, 200 GB) and the 1,000-device load | Not available here; only a 5-minute sanity run was asked for |
| A real domain and a Let's Encrypt certificate | Needs public DNS; TLS was tested with self-signed certificates |
| Off-site backup to another machine | Only a copy to a second local directory was tested |
| Real mail delivery | Mail went to the local catcher |
| Quality of the Tamil text | Needs a human reviewer; only missing keys and display were checked |
| A UI install without any yarn cache | No Git on this PC |
| CI on GitHub | Nothing was pushed |
| Browsers other than Chromium | Not in scope |
