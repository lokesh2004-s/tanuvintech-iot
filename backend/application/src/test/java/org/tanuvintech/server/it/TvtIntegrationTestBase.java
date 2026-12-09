// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.Before;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.tanuvintech.server.security.login.LoginGuard;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.config.ThingsboardSecurityConfiguration;
import org.thingsboard.server.controller.AbstractControllerTest;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.service.security.auth.rest.LoginRequest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Base for Tanuvintech integration suites: the full server (CE controller-test harness) on a throw-away
 * PostgreSQL 16 + TimescaleDB container (the production image), with the Tanuvintech security code active.
 * <p>
 * The startup baseline stays off ({@code apply-on-start=false}) because the upstream harness creates users with
 * short passwords before every test; suites that need the baseline call {@code SecurityBaseline.apply()} and
 * restore the settings afterwards. Save-time validation ({@code baseline.enabled}) is on.
 * Requests from 127.0.0.1 (the harness) skip the login rate limits; tests that probe the limits send requests
 * from other addresses.
 */
@DaoSqlTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:tc:timescaledb:2.22.1-pg16:///thingsboard?TC_DAEMON=true&TC_TMPFS=/testtmpfs:rw&?TC_INITFUNCTION=org.thingsboard.server.dao.PostgreSqlInitializer::initDb",
        "tvt.security.baseline.enabled=true",
        "tvt.security.baseline.apply-on-start=false",
        "tvt.security.login-rate-limit.exempt-ips=127.0.0.1",
        "security.user_token_access_enabled=false"
})
public abstract class TvtIntegrationTestBase extends AbstractControllerTest {

    protected static final String BEARER = "Bearer ";

    @Autowired
    protected LoginGuard loginGuard;

    @Before
    public void resetLoginGuard() {
        loginGuard.reset();
    }

    /** Sends a request with an explicit bearer token (or none) from an explicit client address. */
    protected ResultActions send(HttpMethod method, String url, Object body, String bearer, String remoteAddr) throws Exception {
        MockHttpServletRequestBuilder rb = request(method, url);
        if (body != null) {
            rb.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : JacksonUtil.toString(body));
        }
        if (bearer != null) {
            rb.header(ThingsboardSecurityConfiguration.AUTHORIZATION_HEADER, BEARER + bearer);
        }
        String addr = remoteAddr == null ? "127.0.0.1" : remoteAddr;
        rb.with(r -> {
            r.setRemoteAddr(addr);
            return r;
        });
        ResultActions actions = mockMvc.perform(rb);
        MvcResult started = actions.andReturn();
        if (started.getRequest().isAsyncStarted()) {
            // DeferredResult endpoints (telemetry, entity queries): wait for the real answer, as CE tests do.
            started.getAsyncResult(15000);
            return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch(started));
        }
        return actions;
    }

    protected ResultActions loginFrom(String remoteAddr, String username, String password) throws Exception {
        return send(HttpMethod.POST, "/api/auth/login", new LoginRequest(username, password), null, remoteAddr);
    }

    protected JsonNode body(ResultActions result) throws Exception {
        MvcResult r = result.andReturn();
        String s = r.getResponse().getContentAsString();
        return s.isEmpty() ? JacksonUtil.newObjectNode() : JacksonUtil.toJsonNode(s);
    }

}
