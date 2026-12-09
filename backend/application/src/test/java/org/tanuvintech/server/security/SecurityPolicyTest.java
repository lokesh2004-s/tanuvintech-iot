// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security;

import org.junit.jupiter.api.Test;
import org.tanuvintech.common.security.TokenHashes;
import org.thingsboard.server.common.data.security.model.JwtSettings;
import org.thingsboard.server.common.data.security.model.SecuritySettings;
import org.thingsboard.server.common.data.security.model.UserPasswordPolicy;
import org.thingsboard.server.common.data.security.model.mfa.PlatformTwoFaSettings;
import org.thingsboard.server.common.data.security.model.mfa.provider.EmailTwoFaProviderConfig;
import org.thingsboard.server.common.data.security.model.mfa.provider.SmsTwoFaProviderConfig;
import org.thingsboard.server.common.data.security.model.mfa.provider.TotpTwoFaProviderConfig;
import org.thingsboard.server.common.data.security.model.mfa.provider.TwoFaProviderType;
import org.thingsboard.server.exception.DataValidationException;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityPolicyTest {

    private final SecurityPolicy policy = new SecurityPolicy(true, 10, 900, 604800, 24, "tanuvintech", "Tanuvintech");

    @Test
    void upstreamDefaultSecuritySettingsAreRaisedToTheBaseline() {
        SecuritySettings s = new SecuritySettings(); // CE's in-code defaults: min 6, max 72, TTL 24, CE lock
        s.setPasswordPolicy(new UserPasswordPolicy());
        s.getPasswordPolicy().setMinimumLength(6);
        s.getPasswordPolicy().setMaximumLength(72);
        s.setUserActivationTokenTtl(24);
        s.setPasswordResetTokenTtl(24);
        s.setMaxFailedLoginAttempts(5);

        assertThat(policy.apply(s)).isTrue();
        assertThat(s.getPasswordPolicy().getMinimumLength()).isEqualTo(10);
        assertThat(s.getPasswordPolicy().getMaximumLength()).isEqualTo(72);
        assertThat(s.getMaxFailedLoginAttempts()).as("CE permanent lock off").isZero();
        assertThat(policy.apply(s)).as("idempotent").isFalse();
        assertThatCode(() -> policy.validate(s)).doesNotThrowAnyException();
    }

    @Test
    void stricterOwnerSettingsAreKept() {
        SecuritySettings s = new SecuritySettings();
        s.setPasswordPolicy(new UserPasswordPolicy());
        s.getPasswordPolicy().setMinimumLength(16);
        s.getPasswordPolicy().setMaximumLength(64);
        s.setUserActivationTokenTtl(2);
        s.setPasswordResetTokenTtl(1);
        s.setMaxFailedLoginAttempts(0);
        assertThat(policy.apply(s)).isFalse();
        assertThat(s.getPasswordPolicy().getMinimumLength()).isEqualTo(16);
        assertThat(s.getUserActivationTokenTtl()).isEqualTo(2);
    }

    @Test
    void weakerSecuritySettingsAreRejectedOnSave() {
        SecuritySettings s = new SecuritySettings();
        s.setPasswordPolicy(new UserPasswordPolicy());
        s.getPasswordPolicy().setMinimumLength(8);
        s.setUserActivationTokenTtl(24);
        s.setPasswordResetTokenTtl(24);
        s.setMaxFailedLoginAttempts(3);
        assertThatThrownBy(() -> policy.validate(s)).isInstanceOf(DataValidationException.class)
                .hasMessageContaining("at least 10").hasMessageContaining("permanent account lock");
    }

    @Test
    void jwtLifetimesAreCappedAndTheUpstreamIssuerReplaced() {
        JwtSettings j = new JwtSettings(9000, 604800, "thingsboard.io", "k");
        assertThat(policy.apply(j)).isTrue();
        assertThat(j.getTokenExpirationTime()).isEqualTo(900);
        assertThat(j.getRefreshTokenExpTime()).isEqualTo(604800);
        assertThat(j.getTokenIssuer()).isEqualTo("tanuvintech");

        assertThatThrownBy(() -> policy.validate(new JwtSettings(3600, 604800, "x", "k"))).hasMessageContaining("900");
        assertThatThrownBy(() -> policy.validate(new JwtSettings(900, 30 * 24 * 3600, "x", "k"))).hasMessageContaining("604800");
        assertThatCode(() -> policy.validate(new JwtSettings(300, 86400, "x", "k"))).doesNotThrowAnyException();
    }

    @Test
    void twoFactorIsTotpOnly() {
        PlatformTwoFaSettings defaults = policy.defaultTwoFaSettings();
        assertThat(defaults.getProviders()).extracting(p -> p.getProviderType()).containsExactly(TwoFaProviderType.TOTP);
        assertThat(((TotpTwoFaProviderConfig) defaults.getProviders().get(0)).getIssuerName()).isEqualTo("Tanuvintech");

        PlatformTwoFaSettings mixed = policy.defaultTwoFaSettings();
        mixed.setProviders(new ArrayList<>(List.of(new SmsTwoFaProviderConfig(), new EmailTwoFaProviderConfig())));
        assertThatThrownBy(() -> policy.validate(mixed)).hasMessageContaining("SMS").hasMessageContaining("EMAIL");
        assertThat(policy.apply(mixed)).isTrue();
        assertThat(mixed.getProviders()).extracting(p -> p.getProviderType()).containsExactly(TwoFaProviderType.TOTP);
        assertThatCode(() -> policy.validate(mixed)).doesNotThrowAnyException();
    }

    @Test
    void disabledPolicyValidatesNothing() {
        SecurityPolicy off = new SecurityPolicy(false, 10, 900, 604800, 24, "t", "T");
        assertThatCode(() -> off.validate(new JwtSettings(99999, 999999, "x", "k"))).doesNotThrowAnyException();
    }

    @Test
    void tokenHashesArePrefixedOneWayAndStable() {
        String h = TokenHashes.hash("abc");
        assertThat(h).startsWith(TokenHashes.PREFIX).doesNotContain("abc").hasSize(TokenHashes.PREFIX.length() + 43);
        assertThat(TokenHashes.hash("abc")).isEqualTo(h);
        assertThat(TokenHashes.hashIfPlain(h)).as("never double-hashed").isEqualTo(h);
        assertThat(TokenHashes.isHashed("abc")).isFalse();
        assertThat(TokenHashes.hash(null)).isNull();
    }

}
