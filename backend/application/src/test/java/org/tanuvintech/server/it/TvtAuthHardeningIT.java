// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.awaitility.Awaitility;
import org.jboss.aerogear.security.otp.Totp;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.tanuvintech.common.security.TokenHashes;
import org.tanuvintech.server.security.SecurityBaseline;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.pat.ApiKey;
import org.thingsboard.server.common.data.pat.ApiKeyInfo;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.model.JwtPair;
import org.thingsboard.server.common.data.security.model.JwtSettings;
import org.thingsboard.server.common.data.security.model.SecuritySettings;
import org.thingsboard.server.common.data.security.model.mfa.PlatformTwoFaSettings;
import org.thingsboard.server.common.data.security.model.mfa.account.TotpTwoFaAccountConfig;
import org.thingsboard.server.common.data.security.model.mfa.provider.TwoFaProviderType;
import org.thingsboard.server.dao.pat.ApiKeyService;
import org.thingsboard.server.dao.settings.SecuritySettingsService;
import org.thingsboard.server.dao.user.UserService;
import org.thingsboard.server.service.security.auth.jwt.RefreshTokenRequest;
import org.thingsboard.server.service.security.auth.jwt.settings.JwtSettingsService;
import org.thingsboard.server.service.security.auth.mfa.config.TwoFaConfigManager;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;

import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M2 authentication hardening, end to end through the HTTP API (docs/SECURITY.md "Tokens", "Login limits",
 * "Passwords", "Links", "2FA"). Each test names the LEDGER item or design rule it proves.
 */
@TestPropertySource(properties = {
        "tvt.base-url=" + TvtAuthHardeningIT.BASE_URL,
        "tvt.security.refresh.reuse-grace-seconds=0",
        "tvt.security.lockout.duration-seconds=2",
        "tvt.security.lockout.ip-max-failures=100",
        "tvt.security.login-rate-limit.per-ip=6:60",
        "tvt.security.login-rate-limit.per-user=8:60"
})
public class TvtAuthHardeningIT extends TvtIntegrationTestBase {

    static final String BASE_URL = "https://iot.example.test:8443";
    private static final String STRONG_PASSWORD = "Correct-Horse-42";

    @Autowired
    private SecurityBaseline securityBaseline;
    @Autowired
    private SecuritySettingsService securitySettingsService;
    @Autowired
    private JwtSettingsService jwtSettingsService;
    @Autowired
    private TwoFaConfigManager twoFaConfigManager;
    @Autowired
    private JwtTokenFactory tokenFactory;
    @Autowired
    private BCryptPasswordEncoder passwordEncoder;
    @Autowired
    private UserService tvtUserService;
    @Autowired
    private ApiKeyService apiKeyService;

    // ---- helpers ----------------------------------------------------------------------------------------------

    private static com.fasterxml.jackson.databind.node.ObjectNode pw(String current, String next) {
        return JacksonUtil.newObjectNode().put("currentPassword", current).put("newPassword", next);
    }

    private JwtPair loginPair(String username, String password) throws Exception {
        return JacksonUtil.treeToValue(body(loginFrom(null, username, password).andExpect(status().isOk())), JwtPair.class);
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return send(HttpMethod.POST, "/api/auth/token", new RefreshTokenRequest(refreshToken), null, null);
    }

    private Claims claims(String jwt) {
        return tokenFactory.parseTokenClaims(jwt).getPayload();
    }

    private interface Body {
        void run() throws Exception;
    }

    /** Runs {@code body} with the security baseline applied, then restores the previous settings. */
    private void withBaseline(Body body) throws Exception {
        SecuritySettings security = securitySettingsService.getSecuritySettings();
        SecuritySettings securityCopy = JacksonUtil.clone(security);
        JwtSettings jwtCopy = JacksonUtil.clone(jwtSettingsService.getJwtSettings());
        Optional<PlatformTwoFaSettings> twoFaCopy = twoFaConfigManager.getPlatformTwoFaSettings(TenantId.SYS_TENANT_ID, false);
        try {
            securityBaseline.apply();
            body.run();
        } finally {
            securitySettingsService.saveSecuritySettings(securityCopy);
            jwtSettingsService.saveJwtSettings(jwtCopy);
            if (twoFaCopy.isPresent()) {
                twoFaConfigManager.savePlatformTwoFaSettings(TenantId.SYS_TENANT_ID, twoFaCopy.get());
            } else {
                twoFaConfigManager.deletePlatformTwoFaSettings(TenantId.SYS_TENANT_ID);
            }
        }
    }

    private String signedJwt(Map<String, Object> claims, Date issuedAt, Date expiresAt) {
        byte[] key = Base64.getDecoder().decode(jwtSettingsService.getJwtSettings().getTokenSigningKey());
        return Jwts.builder().claims(claims).subject(TENANT_ADMIN_EMAIL).issuer("tanuvintech")
                .issuedAt(issuedAt).expiration(expiresAt).signWith(Keys.hmacShaKeyFor(key), Jwts.SIG.HS512).compact();
    }

    // ---- tokens -----------------------------------------------------------------------------------------------

    /** Design: access tokens 15 min, refresh tokens 7 days (AUTH.md D, ARCHITECTURE.md §9); issuer rebranded. */
    @Test
    public void baselineIssuesFifteenMinuteAccessAndSevenDayRefreshTokens() throws Exception {
        withBaseline(() -> {
            JwtPair pair = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
            Claims access = claims(pair.getToken());
            Claims refresh = claims(pair.getRefreshToken());
            assertThat((access.getExpiration().getTime() - access.getIssuedAt().getTime()) / 1000).isEqualTo(900);
            assertThat((refresh.getExpiration().getTime() - refresh.getIssuedAt().getTime()) / 1000).isEqualTo(604800);
            assertThat(access.getIssuer()).isEqualTo("tanuvintech");
            assertThat(access.get("sessionId", String.class)).isEqualTo(refresh.get("sessionId", String.class));

            SecuritySettings s = securitySettingsService.getSecuritySettings();
            assertThat(s.getPasswordPolicy().getMinimumLength()).isEqualTo(10);
            assertThat(s.getUserActivationTokenTtl()).isEqualTo(24);
            assertThat(s.getPasswordResetTokenTtl()).isEqualTo(24);
            assertThat(s.getMaxFailedLoginAttempts()).isZero();
        });
    }

    /** An expired access token and an expired refresh token are both refused. */
    @Test
    public void expiredTokensAreRefused() throws Exception {
        Date past = new Date(System.currentTimeMillis() - 3_600_000);
        Date expired = new Date(System.currentTimeMillis() - 1_000);
        String access = signedJwt(Map.of("userId", tenantAdminUserId.getId().toString(), "scopes", List.of("TENANT_ADMIN"),
                "tenantId", tenantId.getId().toString(), "enabled", true, "isPublic", false), past, expired);
        JsonNode err = body(send(HttpMethod.GET, "/api/auth/user", null, access, null).andExpect(status().isUnauthorized()));
        assertThat(err.get("message").asText()).isEqualTo("Token has expired");

        String refresh = signedJwt(Map.of("userId", tenantAdminUserId.getId().toString(),
                "scopes", List.of("REFRESH_TOKEN"), "isPublic", false), past, expired);
        refresh(refresh).andExpect(status().isUnauthorized());
    }

    /** Rotation on every use; replaying a used refresh token revokes the session (reuse detection). */
    @Test
    public void refreshRotatesAndReuseRevokesTheWholeSession() throws Exception {
        JwtPair first = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        JwtPair second = JacksonUtil.treeToValue(body(refresh(first.getRefreshToken()).andExpect(status().isOk())), JwtPair.class);
        assertThat(second.getRefreshToken()).isNotEqualTo(first.getRefreshToken());
        assertThat(claims(second.getToken()).get("sessionId", String.class))
                .as("rotation stays in the same session").isEqualTo(claims(first.getToken()).get("sessionId", String.class));
        send(HttpMethod.GET, "/api/auth/user", null, second.getToken(), null).andExpect(status().isOk());

        Thread.sleep(1100); // CE outdates tokens by whole seconds
        JsonNode err = body(refresh(first.getRefreshToken()).andExpect(status().isUnauthorized()));
        assertThat(err.get("message").asText()).contains("reuse");

        refresh(second.getRefreshToken()).andExpect(status().isUnauthorized()); // the family is revoked
        send(HttpMethod.GET, "/api/auth/user", null, second.getToken(), null).andExpect(status().isUnauthorized());

        Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_log WHERE entity_id = ? AND action_type = 'LOGIN' AND action_status = 'FAILURE' " +
                        "AND action_failure_details LIKE '%reuse%'", Long.class, tenantAdminUserId.getId()) > 0);
    }

    /** Logout revokes the session's refresh token (and its access tokens). */
    @Test
    public void logoutRevokesTheRefreshToken() throws Exception {
        JwtPair pair = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        Thread.sleep(1100);
        send(HttpMethod.POST, "/api/auth/logout", null, pair.getToken(), null).andExpect(status().isOk());
        refresh(pair.getRefreshToken()).andExpect(status().isUnauthorized());
        send(HttpMethod.GET, "/api/auth/user", null, pair.getToken(), null).andExpect(status().isUnauthorized());
    }

    /** A password change revokes the user's other sessions; the pair it returns keeps working. */
    @Test
    public void passwordChangeRevokesOtherSessions() throws Exception {
        JwtPair a = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        JwtPair b = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        Thread.sleep(1100);
        JwtPair changed = JacksonUtil.treeToValue(body(send(HttpMethod.POST, "/api/auth/changePassword",
                pw(TENANT_ADMIN_PASSWORD, STRONG_PASSWORD), a.getToken(), null).andExpect(status().isOk())), JwtPair.class);
        refresh(a.getRefreshToken()).andExpect(status().isUnauthorized());
        refresh(b.getRefreshToken()).andExpect(status().isUnauthorized());
        refresh(changed.getRefreshToken()).andExpect(status().isOk());
        // put the harness password back for the next tests
        loginPair(TENANT_ADMIN_EMAIL, STRONG_PASSWORD);
        JwtPair c = loginPair(TENANT_ADMIN_EMAIL, STRONG_PASSWORD);
        send(HttpMethod.POST, "/api/auth/changePassword", pw(STRONG_PASSWORD, TENANT_ADMIN_PASSWORD),
                c.getToken(), null).andExpect(status().isOk());
    }

    /** Refresh tokens are stored as SHA-256 hashes only; a token missing from the store is refused. */
    @Test
    public void refreshTokensAreStoredHashedAndUnknownTokensRefused() throws Exception {
        JwtPair pair = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        List<String> hashes = jdbcTemplate.queryForList("SELECT token_hash FROM tvt_refresh_token WHERE user_id = ?",
                String.class, tenantAdminUserId.getId());
        assertThat(hashes).contains(TokenHashes.hash(pair.getRefreshToken()));
        assertThat(hashes).noneMatch(h -> h.contains(pair.getRefreshToken()) || pair.getRefreshToken().contains(h.substring(3)));

        jdbcTemplate.update("DELETE FROM tvt_refresh_token WHERE token_hash = ?", TokenHashes.hash(pair.getRefreshToken()));
        JsonNode err = body(refresh(pair.getRefreshToken()).andExpect(status().isUnauthorized()));
        assertThat(err.get("message").asText()).contains("not recognised");
    }

    // ---- login limits -----------------------------------------------------------------------------------------

    /** Five failed logins within 15 minutes lock the account (temporarily); the lock is audited. */
    @Test
    public void fiveFailuresLockTheAccountTemporarily() throws Exception {
        for (int i = 1; i <= 5; i++) {
            JsonNode err = body(loginFrom("10.4.4." + i, TENANT_ADMIN_EMAIL, "wrong-password-" + i).andExpect(status().isUnauthorized()));
            assertThat(err.get("message").asText()).isEqualTo("Invalid username or password");
        }
        JsonNode locked = body(loginFrom("10.4.4.6", TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD).andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER)));
        assertThat(locked.get("message").asText()).contains("locked");

        Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_log WHERE entity_id = ? AND action_type = 'LOCKOUT'", Long.class, tenantAdminUserId.getId()) > 0);

        Thread.sleep(2200); // lock duration is 2 s in this suite (15 min by default)
        loginFrom("10.4.4.7", TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD).andExpect(status().isOk());
    }

    /** Unknown usernames get the same answers (no account enumeration through the lockout). */
    @Test
    public void unknownUsersAreLockedLikeRealOnes() throws Exception {
        for (int i = 1; i <= 5; i++) {
            loginFrom("10.5.5." + i, "nobody-" + tenantId.getId() + "@example.com", "x").andExpect(status().isUnauthorized());
        }
        JsonNode locked = body(loginFrom("10.5.5.6", "nobody-" + tenantId.getId() + "@example.com", "x").andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER)));
        assertThat(locked.get("message").asText()).contains("locked");
    }

    /** Per-IP login rate limit: 429 with Retry-After. */
    @Test
    public void loginIsRateLimitedPerIp() throws Exception {
        for (int i = 0; i < 6; i++) {
            loginFrom("10.2.2.2", "probe" + i + "@example.com", "x").andExpect(status().isUnauthorized());
        }
        loginFrom("10.2.2.2", "probe9@example.com", "x").andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        loginFrom("10.2.2.3", TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD).andExpect(status().isOk());
    }

    /** Per-user login rate limit applies across addresses, even with the right password. */
    @Test
    public void loginIsRateLimitedPerUser() throws Exception {
        for (int i = 1; i <= 8; i++) {
            loginFrom("10.3.3." + i, TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD).andExpect(status().isOk());
        }
        loginFrom("10.3.3.9", TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD).andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }

    // ---- passwords --------------------------------------------------------------------------------------------

    /** New hashes use BCrypt cost 12; an old cost-10 hash is upgraded at the next login. */
    @Test
    public void bcryptCostTwelveAndUpgradeOnLogin() throws Exception {
        String hash = jdbcTemplate.queryForObject("SELECT password FROM user_credentials WHERE user_id = ?", String.class, tenantAdminUserId.getId());
        assertThat(hash).startsWith("$2a$12$");

        jdbcTemplate.update("UPDATE user_credentials SET password = ? WHERE user_id = ?",
                new BCryptPasswordEncoder(10).encode(TENANT_ADMIN_PASSWORD), tenantAdminUserId.getId());
        loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        String upgraded = jdbcTemplate.queryForObject("SELECT password FROM user_credentials WHERE user_id = ?", String.class, tenantAdminUserId.getId());
        assertThat(upgraded).startsWith("$2a$12$");
        assertThat(passwordEncoder.matches(TENANT_ADMIN_PASSWORD, upgraded)).isTrue();
    }

    /** Password policy (min 10) on change, activation and reset; weaker policies cannot be saved. */
    @Test
    public void passwordPolicyIsEnforced() throws Exception {
        withBaseline(() -> {
            JwtPair pair = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
            send(HttpMethod.POST, "/api/auth/changePassword", pw(TENANT_ADMIN_PASSWORD, "Short-1"),
                    pair.getToken(), null).andExpect(status().isBadRequest());
            send(HttpMethod.GET, "/api/noauth/userPasswordPolicy", null, null, null).andExpect(status().isOk());
            assertThat(body(send(HttpMethod.GET, "/api/noauth/userPasswordPolicy", null, null, null)).get("minimumLength").asInt()).isEqualTo(10);

            JwtPair sys = loginPair(SYS_ADMIN_EMAIL, SYS_ADMIN_PASSWORD);
            SecuritySettings weaker = securitySettingsService.getSecuritySettings();
            weaker.getPasswordPolicy().setMinimumLength(6);
            send(HttpMethod.POST, "/api/admin/securitySettings", weaker, sys.getToken(), null).andExpect(status().isBadRequest());
            JwtSettings longTokens = jwtSettingsService.getJwtSettings();
            longTokens.setTokenExpirationTime(9000);
            send(HttpMethod.POST, "/api/admin/jwtSettings", longTokens, sys.getToken(), null).andExpect(status().isBadRequest());
        });
    }

    // ---- activation and reset links ---------------------------------------------------------------------------

    /** Links: only hashes stored, single use, a re-issued link invalidates the old one, expiry honoured. */
    @Test
    public void activationAndResetLinksAreHashedSingleUseAndExpire() throws Exception {
        loginTenantAdmin();
        User u = new User();
        u.setAuthority(Authority.TENANT_ADMIN);
        u.setTenantId(tenantId);
        u.setEmail("link-test-" + StringUtils.randomAlphanumeric(6).toLowerCase() + "@example.com");
        User saved = doPost("/api/user?sendActivationMail=true", u, User.class);
        String firstToken = currentActivateToken;
        String stored = jdbcTemplate.queryForObject("SELECT activate_token FROM user_credentials WHERE user_id = ?", String.class, saved.getId().getId());
        assertThat(stored).isEqualTo(TokenHashes.hash(firstToken)).doesNotContain(firstToken);

        // "Display activation link" issues a fresh token; the emailed one stops working.
        JsonNode info = body(doGet("/api/user/" + saved.getId() + "/activationLinkInfo").andExpect(status().isOk()));
        String secondToken = info.get("value").asText().split("activateToken=")[1];
        assertThat(secondToken).isNotEqualTo(firstToken);
        doGet("/api/noauth/activate?activateToken={t}", firstToken).andExpect(status().isConflict());
        doGet("/api/noauth/activate?activateToken={t}", secondToken).andExpect(status().isSeeOther());

        resetTokens();
        doPost("/api/noauth/activate", JacksonUtil.newObjectNode().put("activateToken", secondToken).put("password", STRONG_PASSWORD))
                .andExpect(status().isOk());
        doPost("/api/noauth/activate", JacksonUtil.newObjectNode().put("activateToken", secondToken).put("password", STRONG_PASSWORD))
                .andExpect(status().isBadRequest()); // single use
        assertThat(jdbcTemplate.queryForObject("SELECT activate_token FROM user_credentials WHERE user_id = ?", String.class, saved.getId().getId())).isNull();

        // Password reset: hashed, single use, expiry, and it revokes existing sessions.
        JwtPair session = loginPair(saved.getEmail(), STRONG_PASSWORD);
        doPost("/api/noauth/resetPasswordByEmail", JacksonUtil.newObjectNode().put("email", saved.getEmail())).andExpect(status().isOk());
        String resetToken = currentResetPasswordToken;
        assertThat(jdbcTemplate.queryForObject("SELECT reset_token FROM user_credentials WHERE user_id = ?", String.class, saved.getId().getId()))
                .isEqualTo(TokenHashes.hash(resetToken));
        Thread.sleep(1100);
        doPost("/api/noauth/resetPassword", JacksonUtil.newObjectNode().put("resetToken", resetToken).put("password", "Another-Pass-77"))
                .andExpect(status().isOk());
        doPost("/api/noauth/resetPassword", JacksonUtil.newObjectNode().put("resetToken", resetToken).put("password", "Third-Pass-99"))
                .andExpect(status().isBadRequest());
        refresh(session.getRefreshToken()).andExpect(status().isUnauthorized());

        doPost("/api/noauth/resetPasswordByEmail", JacksonUtil.newObjectNode().put("email", saved.getEmail())).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE user_credentials SET reset_token_exp_time = ? WHERE user_id = ?", System.currentTimeMillis() - 1000, saved.getId().getId());
        doGet("/api/noauth/resetPassword?resetToken={t}", currentResetPasswordToken).andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/passwordResetLinkExpired"));
    }

    /** Verification V1: a forged Host header must not decide where the mailed reset link points. */
    @Test
    public void resetLinkIgnoresTheHostOfTheRequest() throws Exception {
        mockMvc.perform(post("/api/noauth/resetPasswordByEmail").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(JacksonUtil.newObjectNode().put("email", TENANT_ADMIN_EMAIL).toString())
                .header("Host", "attacker.invalid").header("X-Forwarded-Host", "attacker.invalid")
                .header("X-Forwarded-Proto", "http").header("X-Forwarded-Port", "81")
                .with(r -> {
                    r.setServerName("attacker.invalid");
                    return r;
                })).andExpect(status().isOk());
        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        Mockito.verify(mailService, Mockito.atLeastOnce()).sendResetPasswordEmailAsync(link.capture(), Mockito.anyLong(), Mockito.eq(TENANT_ADMIN_EMAIL));
        assertThat(link.getAllValues()).allSatisfy(l -> assertThat(l).startsWith(BASE_URL + "/api/noauth/resetPassword?resetToken="));
    }

    // ---- API keys (not provided, docs/SECURITY.md section 7) ---------------------------------------------------

    /** Verification V2: no endpoint creates or lists API keys, and a key left in the database does not sign in. */
    @Test
    public void apiKeysAreNotProvided() throws Exception {
        String token = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD).getToken();
        ApiKeyInfo info = new ApiKeyInfo();
        info.setTenantId(tenantId);
        info.setUserId(tenantAdminUserId);
        info.setDescription("left over");
        info.setEnabled(true);
        send(HttpMethod.POST, "/api/apiKey", info, token, null).andExpect(status().isNotFound());
        send(HttpMethod.GET, "/api/apiKeys/" + tenantAdminUserId.getId() + "?pageSize=10&page=0", null, token, null).andExpect(status().isNotFound());

        ApiKey stored = apiKeyService.saveApiKey(tenantId, info);
        assertThat(stored.getValue()).isNotBlank();
        String keyUrl = "/api/apiKey/" + stored.getId().getId();
        send(HttpMethod.PUT, keyUrl + "/enabled/true", null, token, null).andExpect(status().isNotFound());
        send(HttpMethod.PUT, keyUrl + "/description", "changed", token, null).andExpect(status().isNotFound());
        send(HttpMethod.DELETE, keyUrl, null, token, null).andExpect(status().isNotFound());
        for (String headerName : List.of("X-Authorization", "Authorization")) {
            // Not signed in: like any unknown scheme, the request is sent to the login page (302).
            var answer = mockMvc.perform(get("/api/auth/user").header(headerName, "ApiKey " + stored.getValue())).andReturn().getResponse();
            assertThat(answer.getStatus()).as(headerName).isIn(302, 401, 403);
            assertThat(answer.getContentAsString()).as(headerName).doesNotContain(TENANT_ADMIN_EMAIL);
        }
        send(HttpMethod.GET, "/api/auth/user", null, token, null).andExpect(status().isOk()); // control: the user itself is fine
        apiKeyService.deleteApiKey(tenantId, stored, true);
    }

    // ---- 2FA (D5) ---------------------------------------------------------------------------------------------

    /** TOTP is the only 2FA provider; a full TOTP login works; SMS cannot be enabled. */
    @Test
    public void totpIsTheOnlyTwoFactorProvider() throws Exception {
        withBaseline(() -> {
            JwtPair sys = loginPair(SYS_ADMIN_EMAIL, SYS_ADMIN_PASSWORD);
            JsonNode settings = body(send(HttpMethod.GET, "/api/2fa/settings", null, sys.getToken(), null).andExpect(status().isOk()));
            assertThat(settings.get("providers")).hasSize(1);
            assertThat(settings.get("providers").get(0).get("providerType").asText()).isEqualTo("TOTP");

            JsonNode withSms = settings.deepCopy();
            ((com.fasterxml.jackson.databind.node.ArrayNode) withSms.get("providers")).add(JacksonUtil.newObjectNode()
                    .put("providerType", "SMS").put("smsVerificationMessageTemplate", "${code}").put("verificationCodeLifetime", 60));
            send(HttpMethod.POST, "/api/2fa/settings", withSms, sys.getToken(), null).andExpect(status().isBadRequest());

            // Tenant admin enrols an authenticator app and logs in with a code.
            JwtPair admin = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
            JsonNode available = body(send(HttpMethod.GET, "/api/2fa/providers", null, admin.getToken(), null).andExpect(status().isOk()));
            assertThat(available.toString()).contains("TOTP").doesNotContain("SMS").doesNotContain("EMAIL");
            TotpTwoFaAccountConfig config = JacksonUtil.treeToValue(body(send(HttpMethod.POST,
                    "/api/2fa/account/config/generate?providerType=TOTP", null, admin.getToken(), null).andExpect(status().isOk())), TotpTwoFaAccountConfig.class);
            assertThat(config.getAuthUrl()).contains("issuer=Tanuvintech");
            String secret = StringUtils.substringAfterLast(config.getAuthUrl(), "secret=");
            send(HttpMethod.POST, "/api/2fa/account/config/submit", config, admin.getToken(), null).andExpect(status().isOk());
            send(HttpMethod.POST, "/api/2fa/account/config?verificationCode=" + new Totp(secret).now(), config, admin.getToken(), null)
                    .andExpect(status().isOk());

            JsonNode accountSettings = body(send(HttpMethod.GET, "/api/2fa/account/settings", null, admin.getToken(), null).andExpect(status().isOk()));
            assertThat(accountSettings.toString()).contains("TOTP");

            JwtPair pre = loginPair(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
            assertThat(pre.getRefreshToken()).isNull();
            assertThat(pre.getScope()).isEqualTo(Authority.PRE_VERIFICATION_TOKEN);
            send(HttpMethod.GET, "/api/auth/2fa/providers", null, pre.getToken(), null).andExpect(status().isOk());
            JsonNode full = body(send(HttpMethod.POST, "/api/auth/2fa/verification/check?providerType=TOTP&verificationCode=" + new Totp(secret).now(),
                    null, pre.getToken(), null).andExpect(status().isOk()));
            send(HttpMethod.GET, "/api/auth/user", null, full.get("token").asText(), null).andExpect(status().isOk());
            refresh(full.get("refreshToken").asText()).andExpect(status().isOk());

            twoFaConfigManager.deleteTwoFaAccountConfig(tenantId, tvtUserService.findUserById(tenantId, tenantAdminUserId), TwoFaProviderType.TOTP);
        });
    }

    /** "Login as" impersonation is out of scope and switched off. */
    @Test
    public void impersonationIsDisabled() throws Exception {
        JwtPair sys = loginPair(SYS_ADMIN_EMAIL, SYS_ADMIN_PASSWORD);
        send(HttpMethod.GET, "/api/user/" + tenantAdminUserId + "/token", null, sys.getToken(), null).andExpect(status().isForbidden());
    }

}
