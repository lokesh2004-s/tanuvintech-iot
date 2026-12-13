// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.config;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.thingsboard.common.util.JacksonUtil;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TvtLinkBaseUrlTest {

    private static ObjectNode general(String baseUrl, boolean prohibitDifferentUrl) {
        return JacksonUtil.newObjectNode().put("baseUrl", baseUrl).put("prohibitDifferentUrl", prohibitDifferentUrl);
    }

    @Test
    public void environmentWinsUnlessTheAdministratorFixedTheUrl() {
        TvtLinkBaseUrl env = new TvtLinkBaseUrl("https://iot.example.com/");
        assertThat(env.resolve(general("http://localhost:8080", false))).isEqualTo("https://iot.example.com");
        assertThat(env.resolve(general("https://other.example.com/", true))).isEqualTo("https://other.example.com");
        assertThat(env.resolve(general("", true))).isEqualTo("https://iot.example.com");
        assertThat(env.resolve(null)).isEqualTo("https://iot.example.com");
    }

    @Test
    public void withoutTheVariableTheStoredUrlIsUsed() {
        TvtLinkBaseUrl unset = new TvtLinkBaseUrl(" ");
        assertThat(unset.resolve(general("http://10.0.0.5:8080", false))).isEqualTo("http://10.0.0.5:8080");
        assertThat(unset.resolve(JacksonUtil.newObjectNode())).isEqualTo(TvtLinkBaseUrl.DEFAULT);
    }

    @Test
    public void aMalformedVariableStopsTheServer() {
        for (String bad : new String[]{"iot.example.com", "ftp://iot.example.com", "https://", "https://user@iot.example.com",
                "https://iot.example.com/?a=b", "https://<iot.example.com>"}) {
            assertThatThrownBy(() -> new TvtLinkBaseUrl(bad)).as(bad)
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("TVT_BASE_URL");
        }
    }
}
