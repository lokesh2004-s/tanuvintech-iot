// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.id.EntityId;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M7 calculated fields (FLOWS.md F4; LEDGER L021, L055, L057, L074, L075, L189, L230): the CE 4.3 engine, limited to
 * the Simple and Script (TBEL) types ({@code TvtCalculatedFieldScope}); alarm rules are in {@link TvtAlarmRulesIT}.
 * <p>
 * Telemetry comes in over the HTTP device API, as the simulator sends it, so each test covers the whole path:
 * transport → rule engine (Save Timeseries) → calculated field → output to time series or attributes.
 * The request bodies are the F4 save body ({@code POST /api/calculatedField}).
 */
@TestPropertySource(properties = {"transport.http.enabled=true"})
public class TvtCalculatedFieldsIT extends TvtIntegrationTestBase {

    private static final long WAIT_S = 30;

    private String tag;

    @Before
    public void setUpCalculatedFields() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 8);
        loginTenantAdmin();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private Device device(String name, String token, DeviceProfile profile) throws Exception {
        Device d = new Device();
        d.setName(name + " " + tag);
        d.setType("default");
        if (profile != null) {
            d.setDeviceProfileId(profile.getId());
        }
        return doPost("/api/device?accessToken=" + token, d, Device.class);
    }

    static ObjectNode argument(String key, String type, String scope) {
        ObjectNode ref = JacksonUtil.newObjectNode().put("key", key).put("type", type);
        if (scope != null) {
            ref.put("scope", scope);
        }
        ObjectNode a = JacksonUtil.newObjectNode();
        a.set("refEntityKey", ref);
        return a;
    }

    static ObjectNode timeSeriesOutput(String name, Integer decimals, boolean immediate) {
        ObjectNode o = JacksonUtil.newObjectNode().put("type", "TIME_SERIES").put("name", name);
        if (decimals != null) {
            o.put("decimalsByDefault", decimals);
        }
        o.set("strategy", immediate
                ? JacksonUtil.newObjectNode().put("type", "IMMEDIATE").put("saveTimeSeries", true).put("saveLatest", true)
                .put("sendWsUpdate", true).put("processCfs", false).put("ttl", 0)
                : JacksonUtil.newObjectNode().put("type", "RULE_CHAIN"));
        return o;
    }

    static ObjectNode attributesOutput(String name, String scope) {
        ObjectNode o = JacksonUtil.newObjectNode().put("type", "ATTRIBUTES").put("name", name).put("scope", scope);
        o.set("strategy", JacksonUtil.newObjectNode().put("type", "RULE_CHAIN"));
        return o;
    }

    /** The F4 save body: {entityId, name, type, debugSettings, configuration:{arguments, expression, output, useLatestTs, type}}. */
    static ObjectNode calculatedField(EntityId entityId, String name, String type, ObjectNode arguments, String expression, ObjectNode output) {
        ObjectNode cf = JacksonUtil.newObjectNode();
        cf.set("entityId", JacksonUtil.valueToTree(entityId));
        cf.put("name", name);
        cf.put("type", type);
        cf.put("configurationVersion", 1);
        cf.set("debugSettings", JacksonUtil.newObjectNode().put("failuresEnabled", true).put("allEnabled", true));
        ObjectNode cfg = cf.putObject("configuration");
        cfg.put("type", type);
        cfg.set("arguments", arguments);
        cfg.put("expression", expression);
        cfg.set("output", output);
        if ("SIMPLE".equals(type)) {
            cfg.put("useLatestTs", false);
        }
        return cf;
    }

    private JsonNode save(ObjectNode cf) throws Exception {
        return body(doPost("/api/calculatedField", cf).andExpect(status().isOk()));
    }

    private JsonNode latest(EntityId id, String key) throws Exception {
        return body(send(HttpMethod.GET, "/api/plugins/telemetry/" + id.getEntityType() + "/" + id.getId()
                + "/values/timeseries?keys=" + key, null, token, null).andExpect(status().isOk())).path(key).path(0);
    }

    private JsonNode serverAttribute(EntityId id, String key) throws Exception {
        JsonNode arr = body(send(HttpMethod.GET, "/api/plugins/telemetry/" + id.getEntityType() + "/" + id.getId()
                + "/values/attributes/SERVER_SCOPE?keys=" + key, null, token, null).andExpect(status().isOk()));
        return arr.path(0);
    }

    private void serverAttributes(EntityId id, String json) throws Exception {
        send(HttpMethod.POST, "/api/plugins/telemetry/" + id.getEntityType() + "/" + id.getId() + "/attributes/SERVER_SCOPE",
                json, token, null).andExpect(status().isOk());
    }

    private JsonNode testScript(String expression, ObjectNode arguments) throws Exception {
        ObjectNode req = JacksonUtil.newObjectNode().put("expression", expression);
        req.set("arguments", arguments);
        return body(doPost("/api/calculatedField/testScript", req).andExpect(status().isOk()));
    }

    // ---- tests ------------------------------------------------------------------------------------------------

    /** F4 at integration level: Simple type, latest-telemetry argument, time-series output with decimals. */
    @Test
    public void simpleFieldComputesFromLatestTelemetryIntoTimeSeries() throws Exception {
        String tok = "cf-simple-device-" + tag;
        Device dev = device("CF simple", tok, null);
        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("T", argument("temperature", "TS_LATEST", null).put("defaultValue", "0"));
        JsonNode saved = save(calculatedField(dev.getId(), "Fahrenheit " + tag, "SIMPLE", args, "(T * 9/5) + 32",
                timeSeriesOutput("temperatureF", 1, false)));
        assertThat(saved.path("id").path("id").asText()).isNotBlank();
        assertThat(saved.path("configuration").path("output").path("strategy").path("type").asText()).isEqualTo("RULE_CHAIN");

        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":21.37}");
            assertThat(latest(dev.getId(), "temperatureF").path("value").asDouble()).isEqualTo(70.5); // 70.466 → 1 decimal
        });

        // the lists the screens read: the page (L075), the per-entity tab (L057), by id
        JsonNode page = doGet("/api/calculatedFields?pageSize=50&page=0&types=SIMPLE", JsonNode.class);
        assertThat(page.toString()).contains("Fahrenheit " + tag);
        JsonNode tab = doGet("/api/calculatedField/DEVICE/" + dev.getId().getId() + "?pageSize=10&page=0", JsonNode.class);
        assertThat(tab.path("data").get(0).path("name").asText()).isEqualTo("Fahrenheit " + tag);
        doGet("/api/DEVICE/" + dev.getId().getId() + "/calculatedFields?pageSize=10&page=0").andExpect(status().isOk());
        doGet("/api/calculatedField/" + saved.path("id").path("id").asText()).andExpect(status().isOk());
    }

    /** Script type (TBEL): attribute + rolling arguments, output to server attributes, "process right away". */
    @Test
    public void scriptFieldUsesAttributeAndRollingArgumentsAndWritesAttributes() throws Exception {
        String tok = "cf-script-device-" + tag;
        Device dev = device("CF script", tok, null);
        serverAttributes(dev.getId(), "{\"factor\":2}");
        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("factor", argument("factor", "ATTRIBUTE", "SERVER_SCOPE").put("defaultValue", "1"));
        args.set("temps", argument("temperature", "TS_ROLLING", null).put("limit", 10).put("timeWindow", 3_600_000L));
        ObjectNode output = attributesOutput("ignored", "SERVER_SCOPE");
        output.set("strategy", JacksonUtil.newObjectNode().put("type", "IMMEDIATE").put("saveAttribute", true)
                .put("sendWsUpdate", true).put("processCfs", false).put("updateAttributesOnlyOnValueChange", false)
                .put("sendAttributesUpdatedNotification", false));
        save(calculatedField(dev.getId(), "Scaled max " + tag, "SCRIPT", args,
                "return {\"scaledMax\": temps.max() * factor};", output));

        deviceTelemetry(tok, "{\"temperature\":10}");
        deviceTelemetry(tok, "{\"temperature\":30}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":20}");
            assertThat(serverAttribute(dev.getId(), "scaledMax").path("value").asDouble()).isEqualTo(60.0);
        });

        // the attribute argument is live: a new factor recomputes
        serverAttributes(dev.getId(), "{\"factor\":3}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(serverAttribute(dev.getId(), "scaledMax").path("value").asDouble()).isEqualTo(90.0));
    }

    /** A field on a device profile applies to every device of that profile (entity type "Device profile" in F4). */
    @Test
    public void deviceProfileFieldAppliesToItsDevices() throws Exception {
        DeviceProfile profile = doPost("/api/deviceProfile", createDeviceProfile("CF profile " + tag), DeviceProfile.class);
        String tokA = "cf-profile-device-a-" + tag;
        String tokB = "cf-profile-device-b-" + tag;
        Device a = device("CF profile A", tokA, profile);
        Device b = device("CF profile B", tokB, profile);
        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("p", argument("power", "TS_LATEST", null));
        save(calculatedField(profile.getId(), "kW " + tag, "SIMPLE", args, "p / 1000",
                timeSeriesOutput("powerKw", 2, true)));

        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tokA, "{\"power\":1500}");
            deviceTelemetry(tokB, "{\"power\":250}");
            assertThat(latest(a.getId(), "powerKw").path("value").asDouble()).isEqualTo(1.5);
            assertThat(latest(b.getId(), "powerKw").path("value").asDouble()).isEqualTo(0.25);
        });
    }

    /** Only Simple, Script (and Alarm, through /api/alarm/rule) can be saved; the save body is validated. */
    @Test
    public void outOfScopeTypesAndInvalidBodiesAreRefused() throws Exception {
        Device dev = device("CF refused", "cf-refused-device-" + tag, null);
        for (String type : new String[]{"GEOFENCING", "PROPAGATION", "RELATED_ENTITIES_AGGREGATION", "ENTITY_AGGREGATION"}) {
            ObjectNode cf = JacksonUtil.newObjectNode();
            cf.set("entityId", JacksonUtil.valueToTree(dev.getId()));
            cf.put("name", type + " " + tag);
            cf.put("type", type);
            cf.putObject("configuration").put("type", type);
            assertThat(getErrorMessage(doPost("/api/calculatedField", cf).andExpect(status().isBadRequest())))
                    .as(type).contains("not available in Tanuvintech");
        }

        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("T", argument("temperature", "TS_LATEST", null));
        // Simple fields cannot take a rolling argument (CE validation)
        ObjectNode rolling = JacksonUtil.newObjectNode();
        rolling.set("T", argument("temperature", "TS_ROLLING", null).put("limit", 5).put("timeWindow", 60_000L));
        doPost("/api/calculatedField", calculatedField(dev.getId(), "rolling " + tag, "SIMPLE", rolling, "T + 1",
                timeSeriesOutput("x", null, false))).andExpect(status().isBadRequest());
        // a field on another tenant's device or an unsupported entity type is refused
        ObjectNode onTenant = calculatedField(tenantId, "tenant " + tag, "SIMPLE", args, "T + 1", timeSeriesOutput("x", null, false));
        refused(doPost("/api/calculatedField", onTenant), "field on the tenant entity");

        assertThat(doGet("/api/calculatedFields?pageSize=100&page=0", JsonNode.class).toString()).doesNotContain("GEOFENCING " + tag);
    }

    /** Scripts are TBEL with the M6 limits (TVT_SCRIPT_TIMEOUT_MS / _MAX_MEMORY_MB): runaway scripts stop with an error. */
    @Test
    public void tbelScriptsRunWithLimits() throws Exception {
        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("T", JacksonUtil.newObjectNode().put("type", "SINGLE_VALUE").put("ts", 1739776478057L).put("value", 20));

        JsonNode ok = testScript("return {\"f\": T * 1.8 + 32};", args);
        assertThat(ok.path("error").asText()).isEmpty();
        assertThat(ok.path("output").asText()).contains("68");

        JsonNode loop = testScript("var i = 0; while (true) { i = i + 1; } return {\"i\": i};", args);
        assertThat(loop.path("error").asText()).as("endless loop is stopped").isNotEmpty();

        JsonNode memory = testScript("var s = 'x'; while (true) { s = s + s; } return {\"s\": s};", args);
        assertThat(memory.path("error").asText()).as("memory growth is stopped").isNotEmpty();

        JsonNode sandbox = testScript("return {\"x\": java.lang.System.getenv('PATH')};", args);
        assertThat(sandbox.path("error").asText()).as("no Java access from TBEL").isNotEmpty();

        // a saved field whose script fails writes nothing, and other fields of the device keep working
        String tok = "cf-limits-device-" + tag;
        Device dev = device("CF limits", tok, null);
        ObjectNode a = JacksonUtil.newObjectNode();
        a.set("T", argument("temperature", "TS_LATEST", null));
        save(calculatedField(dev.getId(), "Runaway " + tag, "SCRIPT", a,
                "var i = 0; while (true) { i = i + 1; } return {\"never\": i};", timeSeriesOutput("ignored", null, false)));
        save(calculatedField(dev.getId(), "Healthy " + tag, "SIMPLE", a, "T * 2", timeSeriesOutput("doubled", null, false)));
        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":4}");
            assertThat(latest(dev.getId(), "doubled").path("value").asDouble()).isEqualTo(8.0);
        });
        JsonNode never = latest(dev.getId(), "never").path("value"); // CE answers an unknown key with a null value
        assertThat(never.isNull() || never.isMissingNode()).as("the runaway script wrote nothing: " + never).isTrue();
    }

    /** Update and delete; delete stops the output. */
    @Test
    public void updateAndDelete() throws Exception {
        String tok = "cf-update-device-" + tag;
        Device dev = device("CF update", tok, null);
        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("T", argument("temperature", "TS_LATEST", null));
        ObjectNode saved = (ObjectNode) save(calculatedField(dev.getId(), "Offset " + tag, "SIMPLE", args, "T + 1",
                timeSeriesOutput("offset", null, false)));
        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":10}");
            assertThat(latest(dev.getId(), "offset").path("value").asDouble()).isEqualTo(11.0);
        });
        ((ObjectNode) saved.path("configuration")).put("expression", "T + 100");
        save(saved);
        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":10}");
            assertThat(latest(dev.getId(), "offset").path("value").asDouble()).isEqualTo(110.0);
        });
        String id = saved.path("id").path("id").asText();
        doDelete("/api/calculatedField/" + id).andExpect(status().isOk());
        doGet("/api/calculatedField/" + id).andExpect(status().isNotFound());
    }

    /** Cross-tenant and customer probes (ARCHITECTURE.md §9): 403 and 404 both count as refused (tvt_m2_cross_tenant_403_vs_404). */
    @Test
    public void otherTenantsAndCustomersCannotReachCalculatedFields() throws Exception {
        String tok = "cf-isolation-device-" + tag;
        Device dev = device("CF isolation", tok, null);
        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("T", argument("temperature", "TS_LATEST", null));
        ObjectNode saved = (ObjectNode) save(calculatedField(dev.getId(), "Private " + tag, "SIMPLE", args, "T + 1",
                timeSeriesOutput("private", null, false)));
        String id = saved.path("id").path("id").asText();

        for (String who : new String[]{"tenant B admin", "customer user"}) {
            if (who.startsWith("tenant B")) {
                loginDifferentTenant();
            } else {
                loginCustomerUser();
            }
            refused(doGet("/api/calculatedField/" + id), who + " get");
            refused(doGet("/api/calculatedField/DEVICE/" + dev.getId().getId() + "?pageSize=10&page=0"), who + " list by entity");
            refused(doGet("/api/calculatedField/" + id + "/debug"), who + " debug");
            refused(doDelete("/api/calculatedField/" + id), who + " delete");
            ObjectNode hijack = saved.deepCopy();
            ((ObjectNode) hijack.path("configuration")).put("expression", "T * 0");
            refused(doPost("/api/calculatedField", hijack), who + " update");
            ObjectNode plant = calculatedField(dev.getId(), "Planted " + tag, "SIMPLE", args, "T", timeSeriesOutput("planted", null, false));
            refused(doPost("/api/calculatedField", plant), who + " create on A's device");
            if (who.startsWith("tenant B")) {
                assertThat(doGet("/api/calculatedFields?pageSize=100&page=0", JsonNode.class).toString()).doesNotContain(id);
                // an argument that points at tenant A's device is refused
                Device own = doPost("/api/device?accessToken=cf-isolation-b-" + tag, deviceNamed("B own " + tag), Device.class);
                ObjectNode foreign = JacksonUtil.newObjectNode();
                foreign.set("T", argument("temperature", "TS_LATEST", null).set("refEntityId", JacksonUtil.valueToTree(dev.getId())));
                refused(doPost("/api/calculatedField", calculatedField(own.getId(), "Foreign " + tag, "SIMPLE", foreign, "T",
                        timeSeriesOutput("foreign", null, false))), who + " argument on A's device");
            } else {
                refused(doGet("/api/calculatedFields?pageSize=100&page=0"), who + " page");
            }
        }

        loginTenantAdmin();
        JsonNode still = doGet("/api/calculatedField/" + id, JsonNode.class);
        assertThat(still.path("configuration").path("expression").asText()).isEqualTo("T + 1");
    }

    private static Device deviceNamed(String name) {
        Device d = new Device();
        d.setName(name);
        d.setType("default");
        return d;
    }

    static void refused(org.springframework.test.web.servlet.ResultActions r, String what) throws Exception {
        int s = r.andReturn().getResponse().getStatus();
        assertThat(s).as(what + " answered " + s).isIn(400, 401, 403, 404);
    }

}
