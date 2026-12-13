// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.token;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.tanuvintech.common.security.TokenHashes;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.security.event.UserCredentialsInvalidationEvent;
import org.thingsboard.server.common.data.security.event.UserSessionInvalidationEvent;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshTokenServiceTest {

    static final class MutableClock extends Clock {
        long now = 1_700_000_000_000L;

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now);
        }
    }

    static final class InMemoryStore implements RefreshTokenStore {
        final Map<String, RefreshTokenRecord> rows = new ConcurrentHashMap<>();

        @Override
        public void insert(RefreshTokenRecord r) {
            rows.putIfAbsent(r.tokenHash(), r);
        }

        @Override
        public Optional<RefreshTokenRecord> findByHash(String h) {
            return Optional.ofNullable(rows.get(h));
        }

        @Override
        public synchronized boolean markUsed(String h, long t) {
            RefreshTokenRecord r = rows.get(h);
            if (r == null || r.usedTime() != null) {
                return false;
            }
            rows.put(h, new RefreshTokenRecord(r.tokenHash(), r.familyId(), r.userId(), r.createdTime(), r.expiresTime(), t, r.revokedTime(), r.revokeReason()));
            return true;
        }

        @Override
        public int revokeFamily(String familyId, long t, String reason) {
            return revokeWhere(r -> r.familyId().equals(familyId), t, reason);
        }

        @Override
        public int revokeUser(UUID userId, long t, String reason) {
            return revokeWhere(r -> r.userId().equals(userId), t, reason);
        }

        private synchronized int revokeWhere(java.util.function.Predicate<RefreshTokenRecord> p, long t, String reason) {
            int n = 0;
            for (RefreshTokenRecord r : new ArrayList<>(rows.values())) {
                if (p.test(r) && r.revokedTime() == null) {
                    rows.put(r.tokenHash(), new RefreshTokenRecord(r.tokenHash(), r.familyId(), r.userId(), r.createdTime(), r.expiresTime(), r.usedTime(), t, reason));
                    n++;
                }
            }
            return n;
        }

        @Override
        public int deleteExpired(long before) {
            int n = rows.size();
            rows.values().removeIf(r -> r.expiresTime() < before);
            return n - rows.size();
        }
    }

    private final MutableClock clock = new MutableClock();
    private final InMemoryStore store = new InMemoryStore();
    private final List<Object> events = new ArrayList<>();
    private final ApplicationEventPublisher publisher = events::add;
    private final UserId user = new UserId(UUID.randomUUID());
    private final long week = 7 * 24 * 3600 * 1000L;

    private RefreshTokenService service(long graceSeconds) {
        return new RefreshTokenService(store, publisher, graceSeconds, clock);
    }

    @Test
    void storesOnlyTheHash() {
        RefreshTokenService s = service(0);
        s.register("token-plaintext-1", user, "fam-1", clock.millis() + week);
        assertThat(store.rows).containsOnlyKeys(TokenHashes.hash("token-plaintext-1"));
        assertThat(store.rows.values()).noneMatch(r -> r.tokenHash().contains("token-plaintext-1"));
    }

    @Test
    void tokenCanBeExchangedOnceAndReuseRevokesTheFamily() {
        RefreshTokenService s = service(0);
        s.register("r1", user, "fam", clock.millis() + week);
        s.consume("r1", user, "fam");
        s.register("r2", user, "fam", clock.millis() + week); // the rotated token
        clock.now += 1000;

        assertThatThrownBy(() -> s.consume("r1", user, "fam"))
                .isInstanceOf(RefreshTokenService.RefreshTokenReuseException.class);
        assertThat(events).hasSize(1).first().isInstanceOf(UserSessionInvalidationEvent.class);
        assertThat(((UserSessionInvalidationEvent) events.get(0)).getId()).isEqualTo("fam");
        assertThatThrownBy(() -> s.consume("r2", user, "fam")).as("the legitimate child is revoked too")
                .isInstanceOf(CredentialsExpiredException.class).hasMessageContaining("revoked");
    }

    @Test
    void reuseWithinTheGracePeriodIsRefusedButKeepsTheSession() {
        RefreshTokenService s = service(10);
        s.register("r1", user, "fam", clock.millis() + week);
        s.consume("r1", user, "fam");
        s.register("r2", user, "fam", clock.millis() + week); // the rotated token
        clock.now += 5_000;
        assertThatThrownBy(() -> s.consume("r1", user, "fam")).isInstanceOf(CredentialsExpiredException.class)
                .isNotInstanceOf(RefreshTokenService.RefreshTokenReuseException.class).hasMessageContaining("already used");
        assertThat(events).isEmpty();
        assertThatCode(() -> s.consume("r2", user, "fam")).as("the session goes on").doesNotThrowAnyException();
        clock.now += 6_000;
        assertThatThrownBy(() -> s.consume("r1", user, "fam")).isInstanceOf(RefreshTokenService.RefreshTokenReuseException.class);
    }

    @Test
    void unknownExpiredOrMismatchedTokensAreRefused() {
        RefreshTokenService s = service(0);
        assertThatThrownBy(() -> s.consume("never-issued", user, "fam")).hasMessageContaining("not recognised");

        s.register("r-exp", user, "fam", clock.millis() + 1000);
        clock.now += 2000;
        assertThatThrownBy(() -> s.consume("r-exp", user, "fam")).hasMessageContaining("expired");

        s.register("r-other", user, "fam", clock.millis() + week);
        assertThatThrownBy(() -> s.consume("r-other", new UserId(UUID.randomUUID()), "fam")).hasMessageContaining("does not match");
        assertThatThrownBy(() -> s.consume("r-other", user, "another-session")).hasMessageContaining("does not match");
    }

    @Test
    void logoutRevokesOnlyThatSession() {
        RefreshTokenService s = service(0);
        s.register("a", user, "session-a", clock.millis() + week);
        s.register("b", user, "session-b", clock.millis() + week);
        s.onLogout(new UserSessionInvalidationEvent("session-a"));
        assertThatThrownBy(() -> s.consume("a", user, "session-a")).hasMessageContaining("revoked");
        assertThatCode(() -> s.consume("b", user, "session-b")).doesNotThrowAnyException();
        assertThat(store.rows.get(TokenHashes.hash("a")).revokeReason()).isEqualTo(RefreshTokenService.REASON_LOGOUT);
    }

    @Test
    void passwordChangeRevokesEverySessionOfTheUser() {
        RefreshTokenService s = service(0);
        UserId other = new UserId(UUID.randomUUID());
        s.register("a", user, "session-a", clock.millis() + week);
        s.register("b", user, "session-b", clock.millis() + week);
        s.register("c", other, "session-c", clock.millis() + week);
        s.onCredentialsChanged(new UserCredentialsInvalidationEvent(user));
        assertThatThrownBy(() -> s.consume("a", user, "session-a")).hasMessageContaining("revoked");
        assertThatThrownBy(() -> s.consume("b", user, "session-b")).hasMessageContaining("revoked");
        assertThatCode(() -> s.consume("c", other, "session-c")).doesNotThrowAnyException();
    }

    @Test
    void cleanupDeletesTokensExpiredForMoreThanADay() {
        RefreshTokenService s = service(0);
        s.register("old", user, "f", clock.millis() + 1000);
        s.register("new", user, "f", clock.millis() + week);
        clock.now += 2 * 24 * 3600 * 1000L;
        s.deleteExpired();
        assertThat(store.rows).containsOnlyKeys(TokenHashes.hash("new"));
    }

}
