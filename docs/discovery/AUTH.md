# Authentication and access control: discovery notes

Input for `docs/SECURITY.md` (Phase 2/3).

Tags:

- **O**: observed in the owner's own tenant.
- **R**: from the Apache-2.0 ThingsBoard CE public reference (documentation and API). Not observed on Cloud.
- **D**: designed for Tanuvintech.

## Observed (O)

| Item | Evidence |
|---|---|
| REST requests carry an `X-Authorization` header. Values were never captured. | bundle-11 network metadata, 492 requests |
| WebSocket `/api/ws` authenticates with a first-frame `authCmd {cmdId, token}` | ws-observed.json |
| Roles shown in the UI: Tenant administrator, Customer user | user menu; user create dialog (`authority`, `customerId`) |
| `POST /api/user?sendActivationMail=…`: user creation can skip the email and show an activation link instead | bundle-05 |
| `GET /api/user/{id}/activationLinkInfo` and the "Display activation link" / "Resend activation" actions | bundle-12 |
| An activation path under `/api/noauth/activate` | bundle text; the link itself was not read |
| "Login as Customer User" action on the user detail drawer (impersonation) | bundle-12 |
| A per-user "API keys" tab | bundle-12 |
| `GET /api/permissions/allowedPermissions`: the UI loads the effective permission set at startup | api-observed.json |
| Security section: Two-factor authentication, OAuth 2.0 (domains), Self registration, Secrets storage, Audit logs | NAVIGATION.md N29–N33 |
| Roles page (`/roles`) and "Owner and groups" tabs on customer and user dialogs. These are PE-style RBAC. | NAVIGATION.md |

## Not observed (open unknowns)

Each item is recorded with `record_unknown` and listed in LEDGER.md.

- **Login, refresh and logout requests, and token lifetimes.** You signed in before I attached.
- **Password policy, lockout and rate limits on login.** I didn't probe these, by rule.
- **2FA enrolment and verification.** I only looked at the settings page.

## Static bundle evidence (S)

These strings are in the UI JavaScript (ev_85bb5dcdf681…, no source maps, nothing executed). They
narrow the open login unknown but do not resolve it, because a string in the code doesn't prove a runtime call.

- **Auth paths:** `/api/auth/login`, `/api/auth/login/public`, `/api/auth/2fa/providers`
- **Unauthenticated paths:** `/api/noauth/resetPasswordByEmail`, `/api/noauth/userPasswordPolicy`, `/api/noauth/signup`, `/api/noauth/selfRegistration/*`
- **Config keys:** `tokenExpirationTime`, `refreshTokenExpTime`, `tokenIssuer`, `tokenSigningKey`, `userActivationTokenTtl`, `passwordResetTokenTtl`
- **Error key:** `access.refresh-token-expired`

No refresh or logout path string was found in the 58 scripts loaded on the dashboard page (lazy chunks were not loaded).

## Reference behaviour (R), to verify against CE source while building

- `POST /api/auth/login {username, password}` returns `{token, refreshToken}` (JWT).
- `POST /api/auth/token {refreshToken}` returns a new pair.
- `POST /api/auth/logout`.
- Header format: `X-Authorization: Bearer <token>`.
- JWT claims include the user id, tenant id, customer id and scopes (authority).

## Tanuvintech design (D)

**Tokens.** JWT access tokens last 15 minutes. Refresh tokens last 7 days, rotate on every use and are revocable (stored hashed). Logout revokes the refresh token.

**Passwords.** Hashed with BCrypt, cost 12. Minimum 10 characters. Breached-password check is optional.

**Login limits.** 5 failed logins in 15 minutes locks the account for 15 minutes, per user and per IP. The login endpoint is rate-limited with a token bucket.

**Authorization roles:**

| Role | Scope |
|---|---|
| `SYS_ADMIN` | Platform settings and tenants |
| `TENANT_ADMIN` | Everything inside one tenant |
| `CUSTOMER_USER` | Only entities assigned to their customer |

Role checks run at the service layer. Every repository query is scoped by `tenantId`, plus `customerId` for customer users. Cross-tenant access returns 404, not 403, so ids can't be probed.

**Device credentials.** Access tokens are 20 random characters, stored hashed and shown once at creation. X.509 is optional and planned for a later milestone.

**Activation and reset links.** Single-use, expire after 24 hours, and only token hashes are stored.

**Not in scope** unless approved in Phase 2:

- Login-as / impersonation
- OAuth2 / SSO
- Self registration
- Per-user API keys
- Custom roles

**Secrets.** Read only from environment variables (`.env` is gitignored). Never sent to the front end.

**Audit log.** Records every create, update and delete, plus login success and failure. The audit log can't be disabled from the UI.
