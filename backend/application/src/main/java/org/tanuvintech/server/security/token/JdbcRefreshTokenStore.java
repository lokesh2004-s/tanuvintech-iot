// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.token;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL store for refresh tokens. The table is created on start ({@code IF NOT EXISTS}), so it exists on
 * fresh installs and on databases installed before M2 alike. Table: {@code tvt_refresh_token}.
 */
@Repository
@RequiredArgsConstructor
public class JdbcRefreshTokenStore implements RefreshTokenStore {

    static final String DDL = """
            CREATE TABLE IF NOT EXISTS tvt_refresh_token (
                token_hash varchar(64) PRIMARY KEY,
                family_id varchar(64) NOT NULL,
                user_id uuid NOT NULL,
                created_time bigint NOT NULL,
                expires_time bigint NOT NULL,
                used_time bigint,
                revoked_time bigint,
                revoke_reason varchar(32)
            );
            CREATE INDEX IF NOT EXISTS idx_tvt_refresh_token_family ON tvt_refresh_token(family_id);
            CREATE INDEX IF NOT EXISTS idx_tvt_refresh_token_user ON tvt_refresh_token(user_id);
            CREATE INDEX IF NOT EXISTS idx_tvt_refresh_token_expires ON tvt_refresh_token(expires_time);
            """;

    private static final RowMapper<RefreshTokenRecord> MAPPER = (rs, i) -> new RefreshTokenRecord(
            rs.getString("token_hash"), rs.getString("family_id"), rs.getObject("user_id", UUID.class),
            rs.getLong("created_time"), rs.getLong("expires_time"),
            (Long) rs.getObject("used_time"), (Long) rs.getObject("revoked_time"), rs.getString("revoke_reason"));

    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void createSchema() {
        jdbcTemplate.execute(DDL);
    }

    @Override
    public void insert(RefreshTokenRecord r) {
        jdbcTemplate.update("INSERT INTO tvt_refresh_token (token_hash, family_id, user_id, created_time, expires_time) " +
                        "VALUES (?, ?, ?, ?, ?) ON CONFLICT (token_hash) DO NOTHING",
                r.tokenHash(), r.familyId(), r.userId(), r.createdTime(), r.expiresTime());
    }

    @Override
    public Optional<RefreshTokenRecord> findByHash(String tokenHash) {
        List<RefreshTokenRecord> rows = jdbcTemplate.query("SELECT * FROM tvt_refresh_token WHERE token_hash = ?", MAPPER, tokenHash);
        return rows.stream().findFirst();
    }

    @Override
    public boolean markUsed(String tokenHash, long usedTime) {
        return jdbcTemplate.update("UPDATE tvt_refresh_token SET used_time = ? WHERE token_hash = ? AND used_time IS NULL",
                usedTime, tokenHash) == 1;
    }

    @Override
    public int revokeFamily(String familyId, long revokedTime, String reason) {
        return jdbcTemplate.update("UPDATE tvt_refresh_token SET revoked_time = ?, revoke_reason = ? " +
                "WHERE family_id = ? AND revoked_time IS NULL", revokedTime, reason, familyId);
    }

    @Override
    public int revokeUser(UUID userId, long revokedTime, String reason) {
        return jdbcTemplate.update("UPDATE tvt_refresh_token SET revoked_time = ?, revoke_reason = ? " +
                "WHERE user_id = ? AND revoked_time IS NULL", revokedTime, reason, userId);
    }

    @Override
    public int deleteExpired(long expiredBefore) {
        return jdbcTemplate.update("DELETE FROM tvt_refresh_token WHERE expires_time < ?", expiredBefore);
    }

}
