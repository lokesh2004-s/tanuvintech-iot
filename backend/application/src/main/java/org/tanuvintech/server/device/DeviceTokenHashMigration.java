// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.device;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Hashes access tokens written before M3 (plain text in {@code device_credentials.credentials_id}) on every start.
 * Idempotent: rows already carrying the hash prefix are skipped. The SQL computes exactly
 * {@code TokenHashes.hash()}: {@code "h1$" + base64url(sha256(utf8(token)))} without padding.
 * Devices keep working with the same token; only its plaintext is no longer readable.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceTokenHashMigration {

    static final String SQL = "UPDATE device_credentials SET credentials_id = 'h1$' || "
            + "translate(encode(sha256(convert_to(credentials_id, 'UTF8')), 'base64'), '+/=', '-_') "
            + "WHERE credentials_type = 'ACCESS_TOKEN' AND credentials_id IS NOT NULL AND credentials_id NOT LIKE 'h1$%'";

    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void migrateOnStart() {
        try {
            int n = migrate();
            if (n > 0) {
                log.info("Hashed {} plain-text device access token(s) (M3 token hashing)", n);
            }
        } catch (Exception e) {
            // Before the schema is installed the table does not exist yet; the next start migrates.
            log.warn("Device access-token hashing skipped: {}", e.getMessage());
        }
    }

    public int migrate() {
        return jdbcTemplate.update(SQL);
    }

}
