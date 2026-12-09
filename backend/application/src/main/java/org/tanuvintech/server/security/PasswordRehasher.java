// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.security.UserCredentials;

/**
 * Re-hashes a password stored with a lower BCrypt cost (CE used 10) at the configured cost (12) right after a
 * successful login, when the plaintext is known. Updates only that row and only if the hash is unchanged, so it
 * fires no credential-change events and never invalidates sessions.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordRehasher {

    private final BCryptPasswordEncoder encoder;
    private final JdbcTemplate jdbcTemplate;

    public void upgradeIfNeeded(UserCredentials credentials, String rawPassword) {
        String hash = credentials.getPassword();
        if (hash == null || rawPassword == null || !encoder.upgradeEncoding(hash)) {
            return;
        }
        try {
            String upgraded = encoder.encode(rawPassword);
            int n = jdbcTemplate.update("UPDATE user_credentials SET password = ? WHERE id = ? AND password = ?",
                    upgraded, credentials.getId().getId(), hash);
            if (n == 1) {
                credentials.setPassword(upgraded);
                log.debug("[{}] Password hash upgraded to the configured BCrypt cost", credentials.getUserId());
            }
        } catch (Exception e) {
            log.warn("[{}] Could not upgrade the password hash", credentials.getUserId(), e);
        }
    }

}
