// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.ws;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TvtWsLimitsTest {

    private static SecurityUser user(UserPrincipal.Type type, CustomerId customer) {
        SecurityUser u = new SecurityUser(new UserId(UUID.randomUUID()));
        u.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        u.setCustomerId(customer);
        u.setAuthority(Authority.CUSTOMER_USER);
        u.setUserPrincipal(new UserPrincipal(type, "x"));
        return u;
    }

    @Test
    void sessionsPerUserAndPerPublicCustomer() {
        TvtWsLimits l = new TvtWsLimits(2, 3, 5, 1024);
        SecurityUser u = user(UserPrincipal.Type.USER_NAME, new CustomerId(UUID.randomUUID()));
        assertThat(l.tryOpenSession(u, "a")).isNull();
        assertThat(l.tryOpenSession(u, "a")).as("idempotent").isNull();
        assertThat(l.tryOpenSession(u, "b")).isNull();
        assertThat(l.tryOpenSession(u, "c")).contains("limit reached").contains("sessions");
        l.closeSession(u, "a");
        assertThat(l.tryOpenSession(u, "c")).isNull();

        // every anonymous viewer of one public customer shares one budget
        CustomerId pubCustomer = new CustomerId(UUID.randomUUID());
        for (int i = 0; i < 3; i++) {
            assertThat(l.tryOpenSession(user(UserPrincipal.Type.PUBLIC_ID, pubCustomer), "p" + i)).isNull();
        }
        assertThat(l.tryOpenSession(user(UserPrincipal.Type.PUBLIC_ID, pubCustomer), "p3")).contains("public sessions");
        assertThat(l.tryOpenSession(user(UserPrincipal.Type.PUBLIC_ID, new CustomerId(UUID.randomUUID())), "q")).isNull();
    }

    @Test
    void subscriptionsAreCountedByCmdId() {
        TvtWsLimits l = new TvtWsLimits(10, 100, 2, 1024);
        assertThat(l.trySubscribe("s", 1)).isTrue();
        assertThat(l.trySubscribe("s", 1)).as("same cmdId updates in place").isTrue();
        assertThat(l.trySubscribe("s", 2)).isTrue();
        assertThat(l.trySubscribe("s", 3)).isFalse();
        assertThat(l.subscriptionCount("s")).isEqualTo(2);
        l.unsubscribe("s", 1);
        assertThat(l.trySubscribe("s", 3)).isTrue();
        l.clearSubscriptions("s");
        assertThat(l.subscriptionCount("s")).isZero();
    }

    @Test
    void zeroMeansUnlimited() {
        TvtWsLimits l = new TvtWsLimits(0, 0, 0, 0);
        SecurityUser u = user(UserPrincipal.Type.USER_NAME, new CustomerId(UUID.randomUUID()));
        for (int i = 0; i < 50; i++) {
            assertThat(l.tryOpenSession(u, "s" + i)).isNull();
            assertThat(l.trySubscribe("x", i)).isTrue();
        }
    }

    @Test
    void jwtExpiryReadsTheExpClaim() {
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"a\",\"exp\":1700000000}".getBytes(StandardCharsets.UTF_8));
        assertThat(JwtExpiry.expiresAtMillis("h." + payload + ".s")).isEqualTo(1_700_000_000_000L);
        String noExp = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"a\"}".getBytes(StandardCharsets.UTF_8));
        assertThat(JwtExpiry.expiresAtMillis("h." + noExp + ".s")).isEqualTo(Long.MAX_VALUE);
        assertThat(JwtExpiry.expiresAtMillis("garbage")).isEqualTo(Long.MAX_VALUE);
        assertThat(JwtExpiry.expiresAtMillis(null)).isEqualTo(Long.MAX_VALUE);
    }
}
