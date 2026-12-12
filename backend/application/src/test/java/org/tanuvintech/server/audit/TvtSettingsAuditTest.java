// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.audit;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.thingsboard.common.util.JacksonUtil;

import static org.assertj.core.api.Assertions.assertThat;

/** Settings audit entries never carry secrets (M9). */
class TvtSettingsAuditTest {

    @Test
    void masksSecretLookingFieldsAtAnyDepthAndKeepsTheRest() {
        JsonNode in = JacksonUtil.toJsonNode("{\"tokenSigningKey\":\"abc\",\"tokenExpirationTime\":900,"
                + "\"smtp\":{\"password\":\"p\",\"host\":\"h\"},\"providers\":[{\"apiKey\":\"k\",\"name\":\"n\"}],"
                + "\"refreshToken\":null,\"passwordPolicy\":{\"minimumLength\":10}}");
        JsonNode out = TvtSettingsAudit.redact(in);
        assertThat(out.path("tokenSigningKey").asText()).isEqualTo("***");
        assertThat(out.path("tokenExpirationTime").asInt()).isEqualTo(900);
        assertThat(out.path("smtp").path("password").asText()).isEqualTo("***");
        assertThat(out.path("smtp").path("host").asText()).isEqualTo("h");
        assertThat(out.path("providers").path(0).path("apiKey").asText()).isEqualTo("***");
        assertThat(out.path("refreshToken").isNull()).isTrue();
        assertThat(out.path("passwordPolicy").path("minimumLength").asInt()).isEqualTo(10);
        assertThat(in.path("tokenSigningKey").asText()).as("input unchanged").isEqualTo("abc");
    }

    @Test
    void settingsIdsAreStablePerKey() {
        assertThat(TvtSettingsAudit.settingsId("jwt")).isEqualTo(TvtSettingsAudit.settingsId("jwt"));
        assertThat(TvtSettingsAudit.settingsId("jwt")).isNotEqualTo(TvtSettingsAudit.settingsId("general"));
    }
}
