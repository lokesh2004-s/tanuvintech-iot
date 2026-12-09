// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.security.model.JwtSettings;
import org.thingsboard.server.common.data.security.model.SecuritySettings;
import org.thingsboard.server.common.data.security.model.UserPasswordPolicy;
import org.thingsboard.server.common.data.security.model.mfa.PlatformTwoFaSettings;
import org.thingsboard.server.common.data.security.model.mfa.provider.TotpTwoFaProviderConfig;
import org.thingsboard.server.common.data.security.model.mfa.provider.TwoFaProviderConfig;
import org.thingsboard.server.common.data.security.model.mfa.provider.TwoFaProviderType;
import org.thingsboard.server.exception.DataValidationException;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The Tanuvintech security baseline (docs/SECURITY.md, AUTH.md part D), expressed on CE's own settings objects:
 * <ul>
 *   <li>passwords: at least {@code min-password-length} (10) and at most 72 characters (the BCrypt limit);</li>
 *   <li>access tokens at most 15 minutes, refresh tokens at most 7 days;</li>
 *   <li>activation and reset links at most 24 hours;</li>
 *   <li>CE's permanent "disable the account after N failures" lock off: the temporary lockout in
 *       {@code LoginGuard} replaces it;</li>
 *   <li>2FA: TOTP only (D5); SMS, email and backup codes off.</li>
 * </ul>
 * {@code apply*} raises a settings object to the baseline (used on start); {@code validate*} rejects an
 * admin save that would weaken it (used by the settings endpoints). Owners may still make settings stricter.
 */
@Component
@Getter
public class SecurityPolicy {

    public static final int BCRYPT_MAX_PASSWORD_LENGTH = 72;

    private final boolean enabled;
    private final int minPasswordLength;
    private final int maxAccessTokenSeconds;
    private final int maxRefreshTokenSeconds;
    private final int maxLinkTtlHours;
    private final String tokenIssuer;
    private final String totpIssuer;

    public SecurityPolicy(@Value("${tvt.security.baseline.enabled:true}") boolean enabled,
                          @Value("${tvt.security.min-password-length:10}") int minPasswordLength,
                          @Value("${tvt.security.access-token-seconds:900}") int maxAccessTokenSeconds,
                          @Value("${tvt.security.refresh-token-seconds:604800}") int maxRefreshTokenSeconds,
                          @Value("${tvt.security.link-ttl-hours:24}") int maxLinkTtlHours,
                          @Value("${tvt.security.token-issuer:tanuvintech}") String tokenIssuer,
                          @Value("${tvt.security.totp-issuer:Tanuvintech}") String totpIssuer) {
        this.enabled = enabled;
        this.minPasswordLength = minPasswordLength;
        this.maxAccessTokenSeconds = maxAccessTokenSeconds;
        this.maxRefreshTokenSeconds = maxRefreshTokenSeconds;
        this.maxLinkTtlHours = maxLinkTtlHours;
        this.tokenIssuer = tokenIssuer;
        this.totpIssuer = totpIssuer;
    }

    // ---- password policy, link TTLs, CE lockout -------------------------------------------------------------

    public boolean apply(SecuritySettings s) {
        boolean changed = false;
        UserPasswordPolicy p = s.getPasswordPolicy();
        if (p == null) {
            p = new UserPasswordPolicy();
            s.setPasswordPolicy(p);
            changed = true;
        }
        if (p.getMinimumLength() == null || p.getMinimumLength() < minPasswordLength) {
            p.setMinimumLength(minPasswordLength);
            changed = true;
        }
        if (p.getMaximumLength() == null || p.getMaximumLength() > BCRYPT_MAX_PASSWORD_LENGTH || p.getMaximumLength() < p.getMinimumLength()) {
            p.setMaximumLength(BCRYPT_MAX_PASSWORD_LENGTH);
            changed = true;
        }
        if (s.getUserActivationTokenTtl() == null || s.getUserActivationTokenTtl() > maxLinkTtlHours || s.getUserActivationTokenTtl() < 1) {
            s.setUserActivationTokenTtl(maxLinkTtlHours);
            changed = true;
        }
        if (s.getPasswordResetTokenTtl() == null || s.getPasswordResetTokenTtl() > maxLinkTtlHours || s.getPasswordResetTokenTtl() < 1) {
            s.setPasswordResetTokenTtl(maxLinkTtlHours);
            changed = true;
        }
        if (s.getMaxFailedLoginAttempts() == null || s.getMaxFailedLoginAttempts() != 0) {
            s.setMaxFailedLoginAttempts(0);
            changed = true;
        }
        return changed;
    }

    public void validate(SecuritySettings s) {
        if (!enabled) {
            return;
        }
        List<String> errors = new ArrayList<>();
        UserPasswordPolicy p = s.getPasswordPolicy();
        if (p == null || p.getMinimumLength() == null || p.getMinimumLength() < minPasswordLength) {
            errors.add("minimum password length must be at least " + minPasswordLength);
        }
        if (p != null && p.getMaximumLength() != null && p.getMaximumLength() > BCRYPT_MAX_PASSWORD_LENGTH) {
            errors.add("maximum password length must be at most " + BCRYPT_MAX_PASSWORD_LENGTH);
        }
        if (s.getUserActivationTokenTtl() != null && s.getUserActivationTokenTtl() > maxLinkTtlHours) {
            errors.add("activation link lifetime must be at most " + maxLinkTtlHours + " hours");
        }
        if (s.getPasswordResetTokenTtl() != null && s.getPasswordResetTokenTtl() > maxLinkTtlHours) {
            errors.add("password reset link lifetime must be at most " + maxLinkTtlHours + " hours");
        }
        if (s.getMaxFailedLoginAttempts() != null && s.getMaxFailedLoginAttempts() != 0) {
            errors.add("the permanent account lock is disabled; failed logins lock an account temporarily (tvt.security.lockout.*)");
        }
        fail(errors);
    }

    // ---- JWT ------------------------------------------------------------------------------------------------

    public boolean apply(JwtSettings j) {
        boolean changed = false;
        if (j.getTokenExpirationTime() == null || j.getTokenExpirationTime() > maxAccessTokenSeconds || j.getTokenExpirationTime() < 60) {
            j.setTokenExpirationTime(maxAccessTokenSeconds);
            changed = true;
        }
        if (j.getRefreshTokenExpTime() == null || j.getRefreshTokenExpTime() > maxRefreshTokenSeconds
                || j.getRefreshTokenExpTime() <= j.getTokenExpirationTime()) {
            j.setRefreshTokenExpTime(maxRefreshTokenSeconds);
            changed = true;
        }
        if (j.getTokenIssuer() == null || j.getTokenIssuer().isBlank() || j.getTokenIssuer().toLowerCase().contains("thingsboard")) {
            j.setTokenIssuer(tokenIssuer);
            changed = true;
        }
        return changed;
    }

    public void validate(JwtSettings j) {
        if (!enabled) {
            return;
        }
        List<String> errors = new ArrayList<>();
        if (j.getTokenExpirationTime() == null || j.getTokenExpirationTime() > maxAccessTokenSeconds) {
            errors.add("access token lifetime must be at most " + maxAccessTokenSeconds + " seconds");
        }
        if (j.getRefreshTokenExpTime() == null || j.getRefreshTokenExpTime() > maxRefreshTokenSeconds) {
            errors.add("refresh token lifetime must be at most " + maxRefreshTokenSeconds + " seconds");
        }
        fail(errors);
    }

    // ---- 2FA (D5: TOTP only) --------------------------------------------------------------------------------

    public PlatformTwoFaSettings defaultTwoFaSettings() {
        PlatformTwoFaSettings s = new PlatformTwoFaSettings();
        TotpTwoFaProviderConfig totp = new TotpTwoFaProviderConfig();
        totp.setIssuerName(totpIssuer);
        s.setProviders(new ArrayList<>(List.of(totp)));
        s.setMinVerificationCodeSendPeriod(30);
        s.setVerificationCodeCheckRateLimit("5:900");
        s.setMaxVerificationFailuresBeforeUserLockout(10);
        s.setTotalAllowedTimeForVerification(600);
        s.setEnforceTwoFa(false);
        return s;
    }

    public boolean apply(PlatformTwoFaSettings s) {
        boolean changed = false;
        if (s.getProviders() == null) {
            s.setProviders(new ArrayList<>());
        }
        List<TwoFaProviderConfig> kept = s.getProviders().stream().filter(Objects::nonNull)
                .filter(p -> p.getProviderType() == TwoFaProviderType.TOTP).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (kept.size() != s.getProviders().size()) {
            changed = true;
        }
        if (kept.isEmpty()) {
            TotpTwoFaProviderConfig totp = new TotpTwoFaProviderConfig();
            totp.setIssuerName(totpIssuer);
            kept.add(totp);
            changed = true;
        }
        for (TwoFaProviderConfig p : kept) {
            if (p instanceof TotpTwoFaProviderConfig totp && (totp.getIssuerName() == null || totp.getIssuerName().toLowerCase().contains("thingsboard"))) {
                totp.setIssuerName(totpIssuer);
                changed = true;
            }
        }
        s.setProviders(kept);
        return changed;
    }

    public void validate(PlatformTwoFaSettings s) {
        if (!enabled || s == null || s.getProviders() == null) {
            return;
        }
        List<String> errors = new ArrayList<>();
        for (TwoFaProviderConfig p : s.getProviders()) {
            if (p != null && p.getProviderType() != TwoFaProviderType.TOTP) {
                errors.add("2FA provider " + p.getProviderType() + " is not available; only TOTP (authenticator app) is supported");
            }
        }
        fail(errors);
    }

    private static void fail(List<String> errors) {
        if (!errors.isEmpty()) {
            throw new DataValidationException("Security baseline: " + String.join("; ", errors));
        }
    }

}
