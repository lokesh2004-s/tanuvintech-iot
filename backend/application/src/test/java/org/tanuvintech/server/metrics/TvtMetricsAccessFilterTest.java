// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.metrics;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** /actuator protection (M9, docs/SECURITY.md "Metrics"). */
class TvtMetricsAccessFilterTest {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";

    private static int status(TvtMetricsAccessFilter f, String path, String auth) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
        if (auth != null) {
            req.addHeader("Authorization", auth);
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        f.doFilter(req, res, chain);
        return chain.getRequest() == null ? res.getStatus() : 200;
    }

    @Test
    void withoutATokenTheActuatorIsNotThere() throws Exception {
        TvtMetricsAccessFilter f = new TvtMetricsAccessFilter("");
        assertThat(status(f, "/actuator/prometheus", "Bearer " + TOKEN)).isEqualTo(404);
        assertThat(status(f, "/actuator", null)).isEqualTo(404);
        assertThat(status(f, "/api/auth/user", null)).as("other paths pass").isEqualTo(200);
    }

    @Test
    void withATokenOnlyTheExactBearerPasses() throws Exception {
        TvtMetricsAccessFilter f = new TvtMetricsAccessFilter(TOKEN);
        assertThat(status(f, "/actuator/prometheus", null)).isEqualTo(401);
        assertThat(status(f, "/actuator/prometheus", "Bearer " + TOKEN + "x")).isEqualTo(401);
        assertThat(status(f, "/actuator/prometheus", "Basic " + TOKEN)).isEqualTo(401);
        assertThat(status(f, "/actuator/prometheus", "Bearer " + TOKEN)).isEqualTo(200);
        assertThat(status(f, "/actuatorx", null)).as("not an actuator path").isEqualTo(200);
    }

    @Test
    void shortTokensAreRefusedAtStart() {
        assertThatThrownBy(() -> new TvtMetricsAccessFilter("short")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32");
    }
}
