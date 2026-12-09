// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.security.model.JwtSettings;
import org.thingsboard.server.common.data.security.model.SecuritySettings;
import org.thingsboard.server.common.data.security.model.mfa.PlatformTwoFaSettings;
import org.thingsboard.server.dao.settings.SecuritySettingsService;
import org.thingsboard.server.service.security.auth.jwt.settings.JwtSettingsService;
import org.thingsboard.server.service.security.auth.mfa.config.TwoFaConfigManager;

/**
 * Brings the stored CE security settings up to the {@link SecurityPolicy} baseline when the server starts, on
 * fresh installs and on databases installed before M2. It only ever tightens settings and logs each change.
 * Disable with {@code TVT_SECURITY_BASELINE_ENABLED=false} (upstream test suites only).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SecurityBaseline {

    private final SecurityPolicy policy;
    private final SecuritySettingsService securitySettingsService;
    private final JwtSettingsService jwtSettingsService;
    private final TwoFaConfigManager twoFaConfigManager;

    @Value("${tvt.security.baseline.apply-on-start:true}")
    private boolean applyOnStart;

    @EventListener(ApplicationReadyEvent.class)
    @Order(10)
    public void applyOnStart() {
        if (!policy.isEnabled() || !applyOnStart) {
            log.warn("Security baseline is not applied on start (tvt.security.baseline.enabled={}, apply-on-start={})",
                    policy.isEnabled(), applyOnStart);
            return;
        }
        try {
            apply();
        } catch (Exception e) {
            // Never block start-up on this; the settings endpoints still enforce the baseline on save.
            log.error("Failed to apply the security baseline", e);
        }
    }

    public void apply() throws Exception {
        SecuritySettings security = securitySettingsService.getSecuritySettings();
        if (policy.apply(security)) {
            securitySettingsService.saveSecuritySettings(security);
            log.info("Security baseline applied to security settings: password min length {}, link TTL {} h, permanent lock off",
                    security.getPasswordPolicy().getMinimumLength(), security.getUserActivationTokenTtl());
        }

        JwtSettings jwt = jwtSettingsService.getJwtSettings();
        if (jwt != null && policy.apply(jwt)) {
            jwtSettingsService.saveJwtSettings(jwt);
            log.info("Security baseline applied to JWT settings: access {} s, refresh {} s",
                    jwt.getTokenExpirationTime(), jwt.getRefreshTokenExpTime());
        }

        PlatformTwoFaSettings twoFa = twoFaConfigManager.getPlatformTwoFaSettings(TenantId.SYS_TENANT_ID, false)
                .orElse(null);
        if (twoFa == null) {
            twoFaConfigManager.savePlatformTwoFaSettings(TenantId.SYS_TENANT_ID, policy.defaultTwoFaSettings());
            log.info("Security baseline: 2FA available with TOTP only (D5)");
        } else if (policy.apply(twoFa)) {
            twoFaConfigManager.savePlatformTwoFaSettings(TenantId.SYS_TENANT_ID, twoFa);
            log.info("Security baseline: 2FA providers other than TOTP removed (D5)");
        }
    }

}
