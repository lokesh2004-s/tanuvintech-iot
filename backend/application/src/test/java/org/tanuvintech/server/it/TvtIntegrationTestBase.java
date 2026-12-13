// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
        "spring.datasource.url=jdbc:tc:timescaledb:2.32.3-pg16:///thingsboard?TC_DAEMON=true&TC_TMPFS=/testtmpfs:rw&?TC_INITFUNCTION=org.thingsboard.server.dao.PostgreSqlInitializer::initDb",
        "tvt.security.baseline.enabled=true",
        "tvt.security.baseline.apply-on-start=false",
        "tvt.security.login-rate-limit.exempt-ips=127.0.0.1",
        "security.user_token_access_enabled=false",
        // LwM2M is off, and its upstream test keystores are not in the repository (docs/PROVENANCE.md "Not committed").
        "transport.lwm2m.server.security.credentials.enabled=false",
        "transport.lwm2m.bootstrap.security.credentials.enabled=false",
        "transport.lwm2m.security.trust-credentials.enabled=false",
        // M9: the default-profile rate limits stay off for the suites; TvtRateLimitsIT applies them itself.
        "tvt.rate-limits.apply-on-start=off"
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

    // ---- Rule chains (M6) --------------------------------------------------------------------------------------

    protected static final String NODE = "org.thingsboard.rule.engine.";
    protected static final String ALL_COMPONENT_TYPES = "ENRICHMENT,FILTER,TRANSFORMATION,ACTION,EXTERNAL,FLOW";

    /** The rule-node palette as the editor loads it (GET /api/components), for the logged-in tenant admin. */
    protected JsonNode palette() throws Exception {
        return doGet("/api/components?componentTypes=" + ALL_COMPONENT_TYPES + "&ruleChainType=CORE", JsonNode.class);
    }

    /** The default configuration the palette offers for a node type (a fresh copy). */
    protected ObjectNode defaultConfig(String nodeType) throws Exception {
        for (JsonNode c : palette()) {
            if (nodeType.equals(c.path("clazz").asText())) {
                return (ObjectNode) c.path("configurationDescriptor").path("nodeDefinition").path("defaultConfiguration").deepCopy();
            }
        }
        throw new AssertionError("Node type not in the palette: " + nodeType);
    }

    protected String rootRuleChainId() throws Exception {
        JsonNode page = doGet("/api/ruleChains?pageSize=100&page=0", JsonNode.class);
        for (JsonNode rc : page.path("data")) {
            if (rc.path("root").asBoolean()) {
                return rc.path("id").path("id").asText();
            }
        }
        throw new AssertionError("Tenant has no root rule chain");
    }

    protected ObjectNode ruleChainMetadata(String ruleChainId) throws Exception {
        return (ObjectNode) doGet("/api/ruleChain/" + ruleChainId + "/metadata", JsonNode.class);
    }

    protected static ObjectNode node(String type, String name, ObjectNode configuration) {
        ObjectNode n = JacksonUtil.newObjectNode();
        n.put("type", type);
        n.put("name", name);
        n.put("debugMode", false);
        n.set("configuration", configuration);
        n.set("additionalInfo", JacksonUtil.newObjectNode().put("layoutX", 1100).put("layoutY", 150));
        return n;
    }

    protected static void connect(ObjectNode metadata, int from, int to, String type) {
        metadata.withArray("connections").add(JacksonUtil.newObjectNode().put("fromIndex", from).put("toIndex", to).put("type", type));
    }

    protected static int indexOf(ObjectNode metadata, String type) {
        ArrayNode nodes = metadata.withArray("nodes");
        for (int i = 0; i < nodes.size(); i++) {
            if (type.equals(nodes.get(i).path("type").asText())) {
                return i;
            }
        }
        throw new AssertionError("No node of type " + type);
    }

    /**
     * F3 chain (docs/RULE_NODES.md "Example: threshold alarm"): on the tenant root chain, after "Save Timeseries",
     * a TBEL filter raises {@code alarmType} with {@code severity} when {@code key > threshold}, and a second TBEL
     * filter clears it when {@code key <= threshold}. Messages without the key are ignored.
     */
    protected void installThresholdAlarmChain(String key, double threshold, String alarmType, String severity) throws Exception {
        String rootId = rootRuleChainId();
        ObjectNode md = ruleChainMetadata(rootId);
        ArrayNode nodes = md.withArray("nodes");
        int save = indexOf(md, NODE + "telemetry.TbMsgTimeseriesNode");

        ObjectNode over = defaultConfig(NODE + "filter.TbJsFilterNode");
        over.put("scriptLang", "TBEL");
        over.put("tbelScript", "return msg." + key + " != null && msg." + key + " > " + threshold + ";");
        ObjectNode normal = defaultConfig(NODE + "filter.TbJsFilterNode");
        normal.put("scriptLang", "TBEL");
        normal.put("tbelScript", "return msg." + key + " != null && msg." + key + " <= " + threshold + ";");
        ObjectNode create = defaultConfig(NODE + "action.TbCreateAlarmNode");
        create.put("alarmType", alarmType);
        create.put("severity", severity);
        create.put("scriptLang", "TBEL");
        create.put("alarmDetailsBuildTbel", "var details = {}; if (metadata.prevAlarmDetails != null) { "
                + "details = JSON.parse(metadata.prevAlarmDetails); metadata.remove('prevAlarmDetails'); } "
                + "details.data = msg; return details;");
        ObjectNode clear = defaultConfig(NODE + "action.TbClearAlarmNode");
        clear.put("alarmType", alarmType);
        clear.put("scriptLang", "TBEL");

        int iOver = nodes.size();
        nodes.add(node(NODE + "filter.TbJsFilterNode", key + " above " + threshold, over));
        int iCreate = nodes.size();
        nodes.add(node(NODE + "action.TbCreateAlarmNode", "Raise " + alarmType, create));
        int iNormal = nodes.size();
        nodes.add(node(NODE + "filter.TbJsFilterNode", key + " back to normal", normal));
        int iClear = nodes.size();
        nodes.add(node(NODE + "action.TbClearAlarmNode", "Clear " + alarmType, clear));
        connect(md, save, iOver, "Success");
        connect(md, iOver, iCreate, "True");
        connect(md, save, iNormal, "Success");
        connect(md, iNormal, iClear, "True");
        doPost("/api/ruleChain/metadata", md).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    /** Device telemetry over the HTTP device API (needs transport.http.enabled=true). */
    protected void deviceTelemetry(String accessToken, String json) throws Exception {
        int status = send(HttpMethod.POST, "/api/v1/" + accessToken + "/telemetry", json, null, null).andReturn().getResponse().getStatus();
        if (status != 200) {
            throw new AssertionError("Device telemetry answered " + status);
        }
    }

    /** Alarms of one entity, newest first (GET /api/v2/alarm/{type}/{id}), as the logged-in user. */
    protected JsonNode alarmsOf(org.thingsboard.server.common.data.id.EntityId id) throws Exception {
        return doGet("/api/v2/alarm/" + id.getEntityType() + "/" + id.getId()
                + "?pageSize=20&page=0&sortProperty=createdTime&sortOrder=DESC", JsonNode.class).path("data");
    }

}
