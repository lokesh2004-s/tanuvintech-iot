// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.login;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginGuardTest {

    /** A clock the test moves by hand. */
    static final class TestClock extends Clock {
        long now = 1_700_000_000_000L;

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now);
        }

        @Override
        public long millis() {
            return now;
        }

        void advance(Duration d) {
            now += d.toMillis();
        }
    }

    private final TestClock clock = new TestClock();

    private LoginGuard guard(String perIp, String perUser, String exempt) {
        return new LoginGuard(5, 20, Duration.ofMinutes(15), Duration.ofMinutes(15), perIp, perUser, exempt, clock);
    }

    @Test
    void fiveFailuresWithinFifteenMinutesLockTheUserForFifteenMinutes() {
        LoginGuard g = guard("1000:60", "1000:60", "");
        for (int i = 1; i <= 4; i++) {
            g.checkAllowed("Alice@Example.com", "10.0.0." + i);
            assertThat(g.recordFailure("Alice@Example.com", "10.0.0." + i)).isFalse();
        }
        g.checkAllowed("alice@example.com", "10.0.0.5");
        assertThat(g.recordFailure("alice@example.com", "10.0.0.5")).as("5th failure locks").isTrue();

        // Locked even from a fresh address and with any case of the username.
        assertThatThrownBy(() -> g.checkAllowed("ALICE@example.com", "10.9.9.9")).hasMessageContaining("locked")
                .isInstanceOfSatisfying(LoginThrottledException.class, e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(900));
        clock.advance(Duration.ofMinutes(14));
        assertThatThrownBy(() -> g.checkAllowed("alice@example.com", "10.9.9.9"))
                .isInstanceOfSatisfying(LoginThrottledException.class, e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(60));
        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        assertThatCode(() -> g.checkAllowed("alice@example.com", "10.9.9.9")).as("lock ends by itself").doesNotThrowAnyException();
    }

    @Test
    void failuresOutsideTheWindowDoNotAccumulate() {
        LoginGuard g = guard("1000:60", "1000:60", "");
        for (int i = 0; i < 4; i++) {
            assertThat(g.recordFailure("bob", null)).isFalse();
        }
        clock.advance(Duration.ofMinutes(16));
        assertThat(g.recordFailure("bob", null)).as("old failures expired").isFalse();
        assertThatCode(() -> g.checkAllowed("bob", null)).doesNotThrowAnyException();
    }

    @Test
    void successClearsTheUsersFailures() {
        LoginGuard g = guard("1000:60", "1000:60", "");
        for (int i = 0; i < 4; i++) {
            g.recordFailure("carol", null);
        }
        g.recordSuccess("carol", null);
        assertThat(g.recordFailure("carol", null)).isFalse();
    }

    @Test
    void unknownUsernamesAreLockedTheSameWay() {
        LoginGuard g = guard("1000:60", "1000:60", "");
        for (int i = 0; i < 5; i++) {
            g.recordFailure("nobody@example.com", null);
        }
        assertThatThrownBy(() -> g.checkAllowed("nobody@example.com", null)).isInstanceOf(LoginThrottledException.class)
                .hasMessageContaining("locked");
    }

    @Test
    void perIpRateLimitReturnsRetryAfter() {
        LoginGuard g = guard("3:60", "1000:60", "");
        for (int i = 0; i < 3; i++) {
            g.checkAllowed("user" + i, "10.1.1.1");
        }
        assertThatThrownBy(() -> g.checkAllowed("user9", "10.1.1.1"))
                .isInstanceOfSatisfying(LoginThrottledException.class, e -> assertThat(e.getRetryAfterSeconds()).isBetween(1L, 20L));
        assertThatCode(() -> g.checkAllowed("user9", "10.1.1.2")).as("other address unaffected").doesNotThrowAnyException();
        clock.advance(Duration.ofSeconds(20));
        assertThatCode(() -> g.checkAllowed("user9", "10.1.1.1")).as("bucket refilled").doesNotThrowAnyException();
    }

    @Test
    void perUserRateLimitAppliesAcrossAddresses() {
        LoginGuard g = guard("1000:60", "2:60", "");
        g.checkAllowed("dave", "10.0.0.1");
        g.checkAllowed("dave", "10.0.0.2");
        assertThatThrownBy(() -> g.checkAllowed("dave", "10.0.0.3")).isInstanceOf(LoginThrottledException.class);
    }

    @Test
    void ipLockoutAfterManyFailures() {
        LoginGuard g = guard("1000:60", "1000:60", "");
        for (int i = 0; i < 20; i++) {
            g.recordFailure("spray" + i, "10.6.6.6");
        }
        assertThatThrownBy(() -> g.checkAllowed("someone", "10.6.6.6")).isInstanceOf(LoginThrottledException.class);
        assertThatCode(() -> g.checkAllowed("someone", "10.6.6.7")).doesNotThrowAnyException();
    }

    @Test
    void exemptAddressesSkipRateLimitsButNotUserLockout() {
        LoginGuard g = guard("1:60", "1:60", "127.0.0.1, 10.10.10.10");
        for (int i = 0; i < 10; i++) {
            g.checkAllowed("probe", "127.0.0.1");
        }
        for (int i = 0; i < 5; i++) {
            g.recordFailure("probe", "127.0.0.1");
        }
        assertThatThrownBy(() -> g.checkAllowed("probe", "127.0.0.1")).isInstanceOf(LoginThrottledException.class)
                .hasMessageContaining("locked");
    }

    @Test
    void invalidLimitSpecIsRejected() {
        assertThatThrownBy(() -> guard("30", "10:60", "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> guard("0:60", "10:60", "")).isInstanceOf(IllegalArgumentException.class);
    }

}
