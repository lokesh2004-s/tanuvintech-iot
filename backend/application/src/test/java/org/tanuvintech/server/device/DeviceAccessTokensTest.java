// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.device;

import org.junit.jupiter.api.Test;
import org.tanuvintech.common.security.DeviceAccessTokens;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Device access-token format rules (docs/SECURITY.md "Device credentials"). */
class DeviceAccessTokensTest {

    @Test
    void hashIsPrefixedDeterministicAndMaskIsShort() {
        String h = DeviceAccessTokens.hash("some-device-token-1");
        assertThat(h).startsWith("h1$").isEqualTo(DeviceAccessTokens.hash("some-device-token-1"));
        assertThat(DeviceAccessTokens.isHashed(h)).isTrue();
        String mask = DeviceAccessTokens.mask(h);
        assertThat(mask).isEqualTo("tvt-hidden:" + h.substring(3, 11));
        assertThat(DeviceAccessTokens.isMask(mask)).isTrue();
        assertThat(DeviceAccessTokens.mask("not-a-hash")).isNull();
    }

    @Test
    void generatedTokensAreLongRandomAndValid() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String t = DeviceAccessTokens.generate();
            assertThat(t).hasSize(DeviceAccessTokens.GENERATED_LENGTH).matches("[A-Za-z0-9]+");
            assertThat(DeviceAccessTokens.validatePlain(t)).isNull();
            seen.add(t);
        }
        assertThat(seen).hasSize(200);
    }

    @Test
    void validationRejectsShortUnsafeAndReservedValues() {
        assertThat(DeviceAccessTokens.validatePlain(null)).isNotNull();
        assertThat(DeviceAccessTokens.validatePlain("short-token")).isNotNull();
        assertThat(DeviceAccessTokens.validatePlain("x".repeat(257))).isNotNull();
        assertThat(DeviceAccessTokens.validatePlain("has space-in-token-123")).isNotNull();
        assertThat(DeviceAccessTokens.validatePlain("quote\"in-token-12345")).isNotNull();
        assertThat(DeviceAccessTokens.validatePlain("h1$abcdefghijklmnopqrstuv")).isNotNull();
        assertThat(DeviceAccessTokens.validatePlain("tvt-hidden:abcdefgh")).isNotNull();
        assertThat(DeviceAccessTokens.validatePlain("Valid.token_with-safe~chars")).isNull();
    }

    @Test
    void sentinelReplacesOnlyHashedAccessTokens() {
        DeviceCredentials token = new DeviceCredentials();
        token.setCredentialsType(DeviceCredentialsType.ACCESS_TOKEN);
        token.setCredentialsId(DeviceAccessTokens.hash("some-device-token-1"));
        DeviceCredentials out = DeviceAccessTokens.withSentinel(token);
        assertThat(out.getCredentialsId()).isEqualTo(DeviceAccessTokens.SENTINEL);
        assertThat(token.getCredentialsId()).startsWith("h1$");

        DeviceCredentials mqtt = new DeviceCredentials();
        mqtt.setCredentialsType(DeviceCredentialsType.MQTT_BASIC);
        mqtt.setCredentialsId("client-hash");
        assertThat(DeviceAccessTokens.withSentinel(mqtt)).isSameAs(mqtt);
        assertThat(DeviceAccessTokens.withSentinel(null)).isNull();
    }

}
