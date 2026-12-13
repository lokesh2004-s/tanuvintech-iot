// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.token;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.stereotype.Service;
import org.tanuvintech.common.security.TokenHashes;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.security.event.UserCredentialsInvalidationEvent;
import org.thingsboard.server.common.data.security.event.UserSessionInvalidationEvent;

import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Rotating, revocable refresh tokens (docs/SECURITY.md "Tokens").
 * <ul>
 *   <li>Every refresh token the server issues is registered here by its SHA-256 hash.</li>
 *   <li>A refresh token can be exchanged once. The new pair stays in the same family (login session).</li>
 *   <li>Presenting an already-used token again is reuse: the whole family is revoked and the session's access
 *       tokens are outdated. Within a short grace period ({@code tvt.security.refresh.reuse-grace-seconds}) the token
 *       is refused too, but the session is kept: two browser tabs may refresh with the same token at the same
 *       moment, and the second one then uses the pair of the first.</li>
 *   <li>Logout revokes the family; a password change or reset revokes every family of the user.</li>
 *   <li>Tokens not found here (forged, or issued before M2) are rejected.</li>
 * </ul>
 */
@Slf4j
@Service
public class RefreshTokenService {

    public static final String REASON_LOGOUT = "logout";
    public static final String REASON_CREDENTIALS = "credentials_changed";
    public static final String REASON_REUSE = "reuse_detected";

    private final RefreshTokenStore store;
    private final ApplicationEventPublisher eventPublisher;
    private final long reuseGraceMs;
    private final Clock clock;

    @Autowired
    public RefreshTokenService(RefreshTokenStore store, ApplicationEventPublisher eventPublisher,
                               @Value("${tvt.security.refresh.reuse-grace-seconds:10}") long reuseGraceSeconds) {
        this(store, eventPublisher, reuseGraceSeconds, Clock.systemUTC());
    }

    RefreshTokenService(RefreshTokenStore store, ApplicationEventPublisher eventPublisher, long reuseGraceSeconds, Clock clock) {
        this.store = store;
        this.eventPublisher = eventPublisher;
        this.reuseGraceMs = TimeUnit.SECONDS.toMillis(Math.max(0, reuseGraceSeconds));
        this.clock = clock;
    }

    /** Registers a newly issued refresh token. */
    public void register(String token, UserId userId, String familyId, long expiresTime) {
        store.insert(new RefreshTokenRecord(TokenHashes.hash(token), familyId, userId.getId(), clock.millis(), expiresTime,
                null, null, null));
    }

    /**
     * Exchanges a refresh token whose signature and expiry were already checked. Throws if the token is unknown,
     * revoked, expired, or already used; on reuse after the grace period the family is revoked first.
     */
    public void consume(String token, UserId userId, String familyId) {
        String hash = TokenHashes.hash(token);
        long now = clock.millis();
        Optional<RefreshTokenRecord> found = store.findByHash(hash);
        if (found.isEmpty()) {
            throw new CredentialsExpiredException("Refresh token is not recognised");
        }
        RefreshTokenRecord r = found.get();
        if (!r.userId().equals(userId.getId()) || (familyId != null && !familyId.equals(r.familyId()))) {
            throw new CredentialsExpiredException("Refresh token does not match its session");
        }
        if (r.revokedTime() != null) {
            throw new CredentialsExpiredException("Refresh token was revoked");
        }
        if (r.expiresTime() < now) {
            throw new CredentialsExpiredException("Refresh token expired");
        }
        if (r.usedTime() != null || !store.markUsed(hash, now)) {
            long usedAt = r.usedTime() != null ? r.usedTime() : now;
            if (now - usedAt <= reuseGraceMs) {
                log.debug("[{}] Refresh token reused within the grace period; family {} kept", userId, r.familyId());
                throw new CredentialsExpiredException("Refresh token was already used");
            }
            revokeFamily(r.familyId(), REASON_REUSE);
            log.warn("[{}] Refresh token reuse detected; session {} revoked", userId, r.familyId());
            throw new RefreshTokenReuseException("Refresh token reuse detected; the session was revoked");
        }
    }

    public int revokeFamily(String familyId, String reason) {
        int n = store.revokeFamily(familyId, clock.millis(), reason);
        // Outdate the session's access tokens too (CE TokenOutdatingService listens to this event).
        if (REASON_REUSE.equals(reason)) {
            eventPublisher.publishEvent(new UserSessionInvalidationEvent(familyId));
        }
        return n;
    }

    public int revokeUser(UserId userId, String reason) {
        return store.revokeUser(userId.getId(), clock.millis(), reason);
    }

    @EventListener
    public void onLogout(UserSessionInvalidationEvent event) {
        if (event.getId() != null) {
            store.revokeFamily(event.getId(), clock.millis(), REASON_LOGOUT);
        }
    }

    @EventListener
    public void onCredentialsChanged(UserCredentialsInvalidationEvent event) {
        if (event.getId() != null) {
            store.revokeUser(java.util.UUID.fromString(event.getId()), clock.millis(), REASON_CREDENTIALS);
        }
    }

    /** Expired tokens are kept one extra day (for reuse forensics in logs), then deleted. */
    @Scheduled(fixedDelayString = "${tvt.security.refresh.cleanup-interval-ms:3600000}", initialDelay = 60000)
    public void deleteExpired() {
        int n = store.deleteExpired(clock.millis() - TimeUnit.DAYS.toMillis(1));
        if (n > 0) {
            log.debug("Deleted {} expired refresh tokens", n);
        }
    }

    public static class RefreshTokenReuseException extends CredentialsExpiredException {
        public RefreshTokenReuseException(String msg) {
            super(msg);
        }
    }

}
