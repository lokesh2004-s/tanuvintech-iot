// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.id.EntityId;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tanuvintech.server.it.TvtCalculatedFieldsIT.argument;
import static org.tanuvintech.server.it.TvtCalculatedFieldsIT.refused;

/**
 * M7 alarm rules (LEDGER L056, L062, L063, L190; unk_e36394a40873). CE 4.3 stores an alarm rule as a calculated field of
 * type ALARM and serves it at {@code /api/alarm/rule(s)}. The save request
 * ({@code POST /api/alarm/rule}, body {@code {entityId, name, configuration:{type:"ALARM", arguments, createRules:{<severity>:
 * {condition:{type, expression, schedule}}}, clearRule}}}) follows the CE 4.3 reference; it was never observed on the
 * reference UI, so it is designed and tested here, not observed.
 * <p>
 * Alarms raised by rules go through the M6 alarm service: same lifecycle (TvtAlarmLifecycleIT) and the same ALARM
 * notification trigger → bell + email (TvtNotificationsIT). Telemetry comes over the HTTP device API.
 */
@TestPropertySource(properties = {"transport.http.enabled=true"})
public class TvtAlarmRulesIT extends TvtIntegrationTestBase {

    private static final long WAIT_S = 30;
    private static final String MAIL_FROM = "alerts@tanuvintech.test";

    @SuppressWarnings("resource")
    private static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.27")
            .withExposedPorts(1025, 8025)
            .waitingFor(Wait.forHttp("/api/v1/messages").forPort(8025));

    static {
        MAILPIT.start();
    }

    @DynamicPropertySource
    static void mail(DynamicPropertyRegistry r) {
        r.add("tvt.mail.host", MAILPIT::getHost);
        r.add("tvt.mail.port", () -> MAILPIT.getMappedPort(1025));
        r.add("tvt.mail.from", () -> MAIL_FROM);
    }

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<TvtWsClient> clients = new ArrayList<>();
    private String tag;

    @Before
    public void setUpAlarmRules() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 8);
        loginTenantAdmin();
    }

    @After
    public void closeWs() throws Exception {
        for (TvtWsClient c : clients) {
            c.closeBlocking();
        }
        clients.clear();
    }

    // ---- rule builders (the designed save body) ---------------------------------------------------------------

    /** A numeric argument filter: {argument, valueType:NUMERIC, operation:AND, predicates:[{type:NUMERIC, operation, value:{staticValue}}]}. */
    static ObjectNode numericFilter(String argument, String operation, double value) {
        ObjectNode f = JacksonUtil.newObjectNode().put("argument", argument).put("valueType", "NUMERIC").put("operation", "AND");
        ObjectNode p = f.putArray("predicates").addObject().put("type", "NUMERIC").put("operation", operation);
        p.putObject("value").put("staticValue", value);
        return f;
    }

    static ObjectNode simpleExpression(ObjectNode... filters) {
        ObjectNode e = JacksonUtil.newObjectNode().put("type", "SIMPLE").put("operation", "AND");
        ArrayNode arr = e.putArray("filters");
        for (ObjectNode f : filters) {
            arr.add(f);
        }
        return e;
    }

    static ObjectNode tbelExpression(String expression) {
        return JacksonUtil.newObjectNode().put("type", "TBEL").put("expression", expression);
    }

    static ObjectNode condition(String type, ObjectNode expression) {
        ObjectNode c = JacksonUtil.newObjectNode().put("type", type);
        c.set("expression", expression);
        return c;
    }

    static ObjectNode rule(ObjectNode condition) {
        ObjectNode r = JacksonUtil.newObjectNode();
        r.set("condition", condition);
        return r;
    }

    static ObjectNode alarmRule(EntityId entityId, String name, ObjectNode arguments, ObjectNode createRules, ObjectNode clearRule) {
        ObjectNode ar = JacksonUtil.newObjectNode();
        ar.set("entityId", JacksonUtil.valueToTree(entityId));
        ar.put("name", name);
        ar.put("configurationVersion", 1);
        ar.set("debugSettings", JacksonUtil.newObjectNode().put("failuresEnabled", true).put("allEnabled", true));
        ar.set("additionalInfo", JacksonUtil.newObjectNode().put("description", "M7 IT rule"));
        ObjectNode cfg = ar.putObject("configuration");
        cfg.put("type", "ALARM");
        cfg.set("arguments", arguments);
        cfg.set("createRules", createRules);
        if (clearRule != null) {
            cfg.set("clearRule", clearRule);
        }
        cfg.put("propagate", false).put("propagateToOwner", false).put("propagateToTenant", false);
        return ar;
    }

    private static ObjectNode temperatureArgs() {
        ObjectNode args = JacksonUtil.newObjectNode();
        args.set("temperature", argument("temperature", "TS_LATEST", null));
        return args;
    }

    /** Over 50 → CRITICAL, over 40 → MAJOR; at or under 30 → clear. */
    private ObjectNode thresholdRule(EntityId entityId, String name) {
        ObjectNode create = JacksonUtil.newObjectNode();
        create.set("CRITICAL", rule(condition("SIMPLE", simpleExpression(numericFilter("temperature", "GREATER", 50)))));
        create.set("MAJOR", rule(condition("SIMPLE", simpleExpression(numericFilter("temperature", "GREATER", 40)))));
        ObjectNode clear = rule(condition("SIMPLE", simpleExpression(numericFilter("temperature", "LESS_OR_EQUAL", 30))));
        return alarmRule(entityId, name, temperatureArgs(), create, clear);
    }

    private JsonNode saveRule(ObjectNode rule) throws Exception {
        return body(doPost("/api/alarm/rule", rule).andExpect(status().isOk()));
    }

    private Device device(String name, String token, DeviceProfile profile) throws Exception {
        Device d = new Device();
        d.setName(name + " " + tag);
        d.setType("default");
        if (profile != null) {
            d.setDeviceProfileId(profile.getId());
        }
        return doPost("/api/device?accessToken=" + token, d, Device.class);
    }

    private JsonNode alarmOfType(EntityId id, String type) throws Exception {
        for (JsonNode a : alarmsOf(id)) {
            if (type.equals(a.path("type").asText())) {
                return a;
            }
        }
        return JacksonUtil.newObjectNode();
    }

    private JsonNode mailpit(String method, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        String b = http.send(req, HttpResponse.BodyHandlers.ofString()).body();
        return b == null || b.isBlank() || !b.trim().startsWith("{") ? JacksonUtil.newObjectNode() : JacksonUtil.toJsonNode(b);
    }

    private List<JsonNode> mails(String to, String subjectPart) throws Exception {
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode m : mailpit("GET", "/api/v1/messages?limit=200").path("messages")) {
            boolean toMatches = m.path("To").findValuesAsText("Address").stream().anyMatch(a -> a.equalsIgnoreCase(to));
            if (toMatches && m.path("Subject").asText().contains(subjectPart)) {
                out.add(m);
            }
        }
        return out;
    }

    // ---- tests ------------------------------------------------------------------------------------------------

    /** Create → severity change → clear, driven by device telemetry; the reads the screens use (L062, L063). */
    @Test
    public void ruleRaisesEscalatesDeescalatesAndClearsTheAlarm() throws Exception {
        String tok = "alarm-rule-device-" + tag;
        Device dev = device("Rule sensor", tok, null);
        String type = "Overheat " + tag;
        JsonNode saved = saveRule(thresholdRule(dev.getId(), type));
        String id = saved.path("id").path("id").asText();
        assertThat(saved.path("configuration").path("createRules").has("CRITICAL")).isTrue();
        assertThat(saved.path("configuration").path("clearRule").path("condition").path("type").asText()).isEqualTo("SIMPLE");

        // the reads (L062, L063) and the rule by id; alarm rules are not in the calculated-field page's type filter
        assertThat(doGet("/api/alarm/rules?pageSize=50&page=0", JsonNode.class).toString()).contains(type);
        assertThat(doGet("/api/alarm/rules/DEVICE/" + dev.getId().getId() + "?pageSize=10&page=0", JsonNode.class)
                .path("data").get(0).path("name").asText()).isEqualTo(type);
        assertThat(doGet("/api/alarm/rule/" + id, JsonNode.class).path("name").asText()).isEqualTo(type);
        assertThat(doGet("/api/alarm/rules/names?pageSize=10&page=0&textSearch=" + tag, JsonNode.class).toString()).contains(type);

        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":45}");
            JsonNode a = alarmOfType(dev.getId(), type);
            assertThat(a.path("severity").asText()).isEqualTo("MAJOR");
            assertThat(a.path("status").asText()).isEqualTo("ACTIVE_UNACK");
        });
        deviceTelemetry(tok, "{\"temperature\":55}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(alarmOfType(dev.getId(), type).path("severity").asText()).isEqualTo("CRITICAL"));
        // one alarm, updated in place
        assertThat(alarmsOf(dev.getId()).findValuesAsText("type").stream().filter(type::equals).count()).isEqualTo(1);

        // 35: no create rule and no clear rule matches → the alarm stays as it is
        deviceTelemetry(tok, "{\"temperature\":35}");
        Thread.sleep(2_000);
        assertThat(alarmOfType(dev.getId(), type).path("status").asText()).isEqualTo("ACTIVE_UNACK");

        deviceTelemetry(tok, "{\"temperature\":20}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(alarmOfType(dev.getId(), type).path("status").asText()).isEqualTo("CLEARED_UNACK"));

        // the M6 lifecycle applies: acknowledge the cleared alarm
        String alarmId = alarmOfType(dev.getId(), type).path("id").path("id").asText();
        doPost("/api/alarm/" + alarmId + "/ack").andExpect(status().isOk());
        assertThat(alarmOfType(dev.getId(), type).path("status").asText()).isEqualTo("CLEARED_ACK");
    }

    /** REPEATING: the alarm is raised on the third matching reading in a row. */
    @Test
    public void repeatingConditionNeedsTheCount() throws Exception {
        String tok = "alarm-repeat-device-" + tag;
        Device dev = device("Repeat sensor", tok, null);
        String type = "Repeated overheat " + tag;
        ObjectNode cond = condition("REPEATING", simpleExpression(numericFilter("temperature", "GREATER", 50)));
        cond.putObject("count").put("staticValue", 3);
        ObjectNode create = JacksonUtil.newObjectNode();
        create.set("WARNING", rule(cond));
        saveRule(alarmRule(dev.getId(), type, temperatureArgs(), create, null));

        // let the rule's state load before counting (the engine initialises it right after the save)
        Thread.sleep(3_000);
        deviceTelemetry(tok, "{\"temperature\":10}");
        deviceTelemetry(tok, "{\"temperature\":60}");
        deviceTelemetry(tok, "{\"temperature\":61}");
        Thread.sleep(2_000);
        assertThat(alarmOfType(dev.getId(), type).has("id")).as("two readings are not enough").isFalse();
        deviceTelemetry(tok, "{\"temperature\":62}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(alarmOfType(dev.getId(), type).path("severity").asText()).isEqualTo("WARNING"));
    }

    /** SPECIFIC_TIME schedule: a rule that is only active on other weekdays raises nothing today. */
    @Test
    public void scheduleLimitsWhenTheRuleIsActive() throws Exception {
        String tok = "alarm-schedule-device-" + tag;
        Device dev = device("Schedule sensor", tok, null);
        int today = ZonedDateTime.now(ZoneOffset.UTC).getDayOfWeek().getValue(); // 1 = Monday … 7 = Sunday (CE numbering)
        String off = "Off today " + tag;
        String on = "On today " + tag;
        for (String name : new String[]{off, on}) {
            ObjectNode cond = condition("SIMPLE", simpleExpression(numericFilter("temperature", "GREATER", 50)));
            ObjectNode sched = JacksonUtil.newObjectNode().put("type", "SPECIFIC_TIME").put("timezone", "UTC")
                    .put("startsOn", 0).put("endsOn", 0);
            ArrayNode days = sched.putArray("daysOfWeek");
            for (int d = 1; d <= 7; d++) {
                if ((d == today) == name.equals(on)) {
                    days.add(d);
                }
            }
            cond.putObject("schedule").set("staticValue", sched);
            ObjectNode create = JacksonUtil.newObjectNode();
            create.set("MINOR", rule(cond));
            saveRule(alarmRule(dev.getId(), name, temperatureArgs(), create, null));
        }
        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":70}");
            assertThat(alarmOfType(dev.getId(), on).path("severity").asText()).isEqualTo("MINOR");
        });
        assertThat(alarmOfType(dev.getId(), off).has("id")).as("the off-schedule rule stays quiet").isFalse();
    }

    /** TBEL condition on a device-profile rule; the script test endpoint; JavaScript-style bodies do not exist here. */
    @Test
    public void tbelConditionOnADeviceProfileRule() throws Exception {
        DeviceProfile profile = doPost("/api/deviceProfile", createDeviceProfile("Rule profile " + tag), DeviceProfile.class);
        String tok = "alarm-tbel-device-" + tag;
        Device dev = device("TBEL sensor", tok, profile);
        String type = "Humid and hot " + tag;
        ObjectNode args = temperatureArgs();
        args.set("humidity", argument("humidity", "TS_LATEST", null).put("defaultValue", "0"));
        ObjectNode create = JacksonUtil.newObjectNode();
        create.set("MAJOR", rule(condition("SIMPLE", tbelExpression("return temperature > 30 && humidity > 80;"))));
        ObjectNode clear = rule(condition("SIMPLE", tbelExpression("return humidity < 50;")));
        saveRule(alarmRule(profile.getId(), type, args, create, clear));

        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":35,\"humidity\":90}");
            assertThat(alarmOfType(dev.getId(), type).path("severity").asText()).isEqualTo("MAJOR");
        });
        deviceTelemetry(tok, "{\"humidity\":40}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(alarmOfType(dev.getId(), type).path("status").asText()).isEqualTo("CLEARED_UNACK"));

        ObjectNode req = JacksonUtil.newObjectNode().put("expression", "return temperature > 50;");
        req.putObject("arguments").putObject("temperature").put("type", "SINGLE_VALUE").put("ts", 1739776478057L).put("value", 55);
        JsonNode result = body(doPost("/api/alarm/rule/testScript", req).andExpect(status().isOk()));
        assertThat(result.path("output").asText()).isEqualTo("true");
        ObjectNode loop = req.deepCopy().put("expression", "while (true) {} return true;");
        assertThat(body(doPost("/api/alarm/rule/testScript", loop).andExpect(status().isOk())).path("error").asText())
                .as("TBEL limits apply to alarm conditions").isNotEmpty();
    }

    /** Invalid save bodies answer 400 (the editor's validation mirrors these). */
    @Test
    public void invalidRulesAreRefused() throws Exception {
        Device dev = device("Invalid sensor", "alarm-invalid-device-" + tag, null);
        // no create rule
        refusedWith(alarmRule(dev.getId(), "No create " + tag, temperatureArgs(), JacksonUtil.newObjectNode(), null), 400);
        // a filter without predicates
        ObjectNode empty = numericFilter("temperature", "GREATER", 1);
        empty.putArray("predicates");
        ObjectNode create = JacksonUtil.newObjectNode();
        create.set("CRITICAL", rule(condition("SIMPLE", simpleExpression(empty))));
        refusedWith(alarmRule(dev.getId(), "No predicate " + tag, temperatureArgs(), create, null), 400);
        // rolling arguments are not allowed in alarm rules (CE validation)
        ObjectNode rolling = JacksonUtil.newObjectNode();
        rolling.set("temperature", argument("temperature", "TS_ROLLING", null).put("limit", 5).put("timeWindow", 60_000L));
        ObjectNode ok = JacksonUtil.newObjectNode();
        ok.set("CRITICAL", rule(condition("SIMPLE", simpleExpression(numericFilter("temperature", "GREATER", 1)))));
        refusedWith(alarmRule(dev.getId(), "Rolling " + tag, rolling, ok, null), 400);
        // a REPEATING condition without a count
        ObjectNode noCount = JacksonUtil.newObjectNode();
        noCount.set("CRITICAL", rule(condition("REPEATING", simpleExpression(numericFilter("temperature", "GREATER", 1)))));
        refusedWith(alarmRule(dev.getId(), "No count " + tag, temperatureArgs(), noCount, null), 400);

        assertThat(doGet("/api/alarm/rules?pageSize=100&page=0", JsonNode.class).toString()).doesNotContain(tag);
    }

    private void refusedWith(ObjectNode rule, int expected) throws Exception {
        assertThat(doPost("/api/alarm/rule", rule).andReturn().getResponse().getStatus()).isEqualTo(expected);
    }

    /** The M6 notification path: notification rule with the ALARM trigger → bell over /api/ws + email (Mailpit). */
    @Test
    public void ruleAlarmNotifiesTheBellAndByEmailOnCreateAndClear() throws Exception {
        mailpit("DELETE", "/api/v1/messages");
        String type = "Rule notify " + tag;
        ObjectNode t = JacksonUtil.newObjectNode();
        t.put("name", "Tenant admins " + tag);
        t.putObject("configuration").put("type", "PLATFORM_USERS").putObject("usersFilter").put("type", "TENANT_ADMINISTRATORS");
        String target = body(doPost("/api/notification/target", t).andExpect(status().isOk())).path("id").path("id").asText();
        ObjectNode tpl = JacksonUtil.newObjectNode();
        tpl.put("name", "Rule alarm template " + tag);
        tpl.put("notificationType", "ALARM");
        ObjectNode methods = tpl.putObject("configuration").putObject("deliveryMethodsTemplates");
        methods.putObject("WEB").put("method", "WEB").put("enabled", true).put("subject", "Alarm ${alarmType}: ${action}")
                .put("body", "Severity ${alarmSeverity} on ${alarmOriginatorName}");
        methods.putObject("EMAIL").put("method", "EMAIL").put("enabled", true).put("subject", "Alarm ${alarmType}: ${action}")
                .put("body", "<p>Severity ${alarmSeverity} on ${alarmOriginatorName}</p>");
        String templateId = body(doPost("/api/notification/template", tpl).andExpect(status().isOk())).path("id").path("id").asText();
        ObjectNode nr = JacksonUtil.newObjectNode();
        nr.put("name", "Rule alarms " + tag);
        nr.put("enabled", true);
        nr.put("triggerType", "ALARM");
        nr.set("templateId", JacksonUtil.newObjectNode().put("entityType", "NOTIFICATION_TEMPLATE").put("id", templateId));
        ObjectNode trigger = nr.putObject("triggerConfig");
        trigger.put("triggerType", "ALARM");
        trigger.putArray("alarmTypes").add(type);
        trigger.putArray("notifyOn").add("CREATED").add("CLEARED");
        ObjectNode recipients = nr.putObject("recipientsConfig");
        recipients.put("triggerType", "ALARM");
        recipients.putObject("escalationTable").putArray("0").add(target);
        doPost("/api/notification/rule", nr).andExpect(status().isOk());

        String tok = "alarm-notify-device-" + tag;
        Device dev = device("Notify sensor", tok, null);
        saveRule(thresholdRule(dev.getId(), type));
        ObjectNode sub = JacksonUtil.newObjectNode().put("type", "NOTIFICATIONS").put("cmdId", 40).put("limit", 10);
        TvtWsClient bell = TvtWsClient.openAuthenticated(wsPort, token, sub);
        clients.add(bell);
        assertThat(bell.awaitCmd(40, 10_000)).isNotNull();

        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":70}");
            assertThat(alarmOfType(dev.getId(), type).path("severity").asText()).isEqualTo("CRITICAL");
        });
        JsonNode created = bell.await(f -> TvtWsClient.id(f) == 40
                && f.path("update").path("subject").asText().equals("Alarm " + type + ": created"), 15_000);
        assertThat(created).as("bell notification").isNotNull();
        assertThat(created.path("update").path("text").asText()).containsIgnoringCase("critical").contains(dev.getName());
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(mails(tenantAdminUser.getEmail(), "Alarm " + type + ": created")).hasSize(1));

        deviceTelemetry(tok, "{\"temperature\":10}");
        assertThat(bell.await(f -> TvtWsClient.id(f) == 40
                && f.path("update").path("subject").asText().equals("Alarm " + type + ": cleared"), 30_000)).isNotNull();
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(mails(tenantAdminUser.getEmail(), "Alarm " + type + ": cleared")).hasSize(1));
    }

    /** Cross-tenant and customer probes (403 and 404 both count as refused). */
    @Test
    public void otherTenantsAndCustomersCannotReachAlarmRules() throws Exception {
        String tok = "alarm-isolation-device-" + tag;
        Device dev = device("Isolated sensor", tok, null);
        String type = "Private rule " + tag;
        ObjectNode saved = (ObjectNode) saveRule(thresholdRule(dev.getId(), type));
        String id = saved.path("id").path("id").asText();

        for (String who : new String[]{"tenant B admin", "customer user"}) {
            if (who.startsWith("tenant B")) {
                loginDifferentTenant();
            } else {
                loginCustomerUser();
            }
            refused(doGet("/api/alarm/rule/" + id), who + " get");
            refused(doGet("/api/alarm/rules/DEVICE/" + dev.getId().getId() + "?pageSize=10&page=0"), who + " list by entity");
            refused(doGet("/api/alarm/rule/" + id + "/debug"), who + " debug");
            refused(doDelete("/api/alarm/rule/" + id), who + " delete");
            ObjectNode hijack = saved.deepCopy();
            hijack.put("name", "Hijacked " + tag);
            refused(doPost("/api/alarm/rule", hijack), who + " update");
            refused(doPost("/api/alarm/rule", thresholdRule(dev.getId(), "Planted " + tag)), who + " create on A's device");
            if (who.startsWith("tenant B")) {
                assertThat(doGet("/api/alarm/rules?pageSize=100&page=0", JsonNode.class).toString()).doesNotContain(id);
                assertThat(doGet("/api/alarm/rules/names?pageSize=100&page=0", JsonNode.class).toString()).doesNotContain(type);
                // an alarm rule cannot be read or changed through the calculated-field API either
                refused(doGet("/api/calculatedField/" + id), who + " get as calculated field");
            } else {
                refused(doGet("/api/alarm/rules?pageSize=100&page=0"), who + " list");
            }
        }

        loginTenantAdmin();
        assertThat(doGet("/api/alarm/rule/" + id, JsonNode.class).path("name").asText()).isEqualTo(type);
        // and tenant A can still delete its own rule; an alarm rule id is not served as a plain calculated field by the
        // alarm-rule endpoints only (a SIMPLE field id answers 404 at /api/alarm/rule/{id})
        doDelete("/api/alarm/rule/" + id).andExpect(status().isOk());
        doGet("/api/alarm/rule/" + id).andExpect(status().isNotFound());
    }

}
