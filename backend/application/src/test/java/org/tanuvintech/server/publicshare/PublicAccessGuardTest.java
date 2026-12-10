// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.publicshare;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.permission.Operation;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PublicAccessGuardTest {

    private static SecurityUser user(UserPrincipal.Type type) {
        SecurityUser u = new SecurityUser(new UserId(UUID.randomUUID()));
        u.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        u.setCustomerId(new CustomerId(UUID.randomUUID()));
        u.setAuthority(Authority.CUSTOMER_USER);
        u.setUserPrincipal(new UserPrincipal(type, "x"));
        return u;
    }

    @Test
    void publicSessionsMayOnlyRead() {
        SecurityUser pub = user(UserPrincipal.Type.PUBLIC_ID);
        SecurityUser regular = user(UserPrincipal.Type.USER_NAME);
        for (Operation op : Operation.values()) {
            boolean read = op == Operation.READ || op == Operation.READ_ATTRIBUTES || op == Operation.READ_TELEMETRY;
            assertThat(PublicAccessGuard.allows(pub, op)).as(op.name()).isEqualTo(read);
            assertThat(PublicAccessGuard.allows(regular, op)).as(op.name()).isTrue();
        }
    }

    @Test
    void readOnlyRequests() {
        assertThat(PublicAccessGuard.isReadOnlyRequest("GET", "/api/dashboard/1")).isTrue();
        assertThat(PublicAccessGuard.isReadOnlyRequest("POST", "/api/entitiesQuery/find")).isTrue();
        assertThat(PublicAccessGuard.isReadOnlyRequest("POST", "/api/alarmsQuery/count")).isTrue();
        assertThat(PublicAccessGuard.isReadOnlyRequest("POST", "/api/plugins/telemetry/DEVICE/1/timeseries/ANY")).isFalse();
        assertThat(PublicAccessGuard.isReadOnlyRequest("POST", "/api/rpc/oneway/1")).isFalse();
        assertThat(PublicAccessGuard.isReadOnlyRequest("POST", "/api/entitiesQuery/findX")).isFalse();
        assertThat(PublicAccessGuard.isReadOnlyRequest("DELETE", "/api/device/1")).isFalse();
        assertThat(PublicAccessGuard.isReadOnlyRequest("PUT", "/api/user/settings")).isFalse();
        // reads a dashboard never needs
        assertThat(PublicAccessGuard.isReadOnlyRequest("GET", "/api/users")).isFalse();
        assertThat(PublicAccessGuard.isReadOnlyRequest("GET", "/api/customer/abc/users")).isFalse();
        assertThat(PublicAccessGuard.isReadOnlyRequest("GET", "/api/audit/logs")).isFalse();
    }

    @Test
    void rateBucketsRefillAndReportRetryAfter() {
        MutableClock clock = new MutableClock();
        RateBuckets b = new RateBuckets("3:60", clock);
        assertThat(b.tryTake("k")).isZero();
        assertThat(b.tryTake("k")).isZero();
        assertThat(b.tryTake("k")).isZero();
        long wait = b.tryTake("k");
        assertThat(wait).isBetween(1L, 20L); // one token per 20 s
        assertThat(b.tryTake("other")).isZero();
        clock.advance(20_000);
        assertThat(b.tryTake("k")).isZero();
        b.reset();
        assertThat(b.tryTake("k")).isZero();
    }

    static final class MutableClock extends Clock {
        private long now = 1_000_000;

        void advance(long ms) {
            now += ms;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public long millis() {
            return now;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now);
        }
    }
}
