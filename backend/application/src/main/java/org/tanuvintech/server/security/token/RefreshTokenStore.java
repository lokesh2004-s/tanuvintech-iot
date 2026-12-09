// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.token;

import java.util.Optional;
import java.util.UUID;

/** Persistence for {@link RefreshTokenRecord}s. Implementations never see plaintext tokens. */
public interface RefreshTokenStore {

    void insert(RefreshTokenRecord record);

    Optional<RefreshTokenRecord> findByHash(String tokenHash);

    /** Marks the token used if it is not used yet. Returns false if another request used it first. */
    boolean markUsed(String tokenHash, long usedTime);

    /** Revokes every not-yet-revoked token of the family. Returns the number of tokens revoked. */
    int revokeFamily(String familyId, long revokedTime, String reason);

    /** Revokes every not-yet-revoked token of the user. Returns the number of tokens revoked. */
    int revokeUser(UUID userId, long revokedTime, String reason);

    /** Deletes tokens that expired before {@code expiredBefore}. Returns the number deleted. */
    int deleteExpired(long expiredBefore);

}
