// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.token;

import java.util.UUID;

/**
 * One issued refresh token. Only the SHA-256 hash of the token is kept ({@code tokenHash}).
 * A family is one login session: every rotation adds a token to the same family, whose id is the JWT
 * {@code sessionId} claim. {@code usedTime} is set when the token is exchanged; {@code revokedTime} when the
 * family is revoked (logout, password change, reuse detected).
 */
public record RefreshTokenRecord(String tokenHash, String familyId, UUID userId, long createdTime, long expiresTime,
                                 Long usedTime, Long revokedTime, String revokeReason) {
}
