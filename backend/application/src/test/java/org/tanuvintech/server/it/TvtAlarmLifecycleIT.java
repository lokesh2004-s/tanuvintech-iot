// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.context.TestPropertySource;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.id.EntityId;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tanuvintech.server.it.TvtWsClient.singleEntity;

/**
 * M6 alarms (FLOWS.md F3, LEDGER L005, L129, L130, L138, L191): the full lifecycle over REST (create, update severity,
 * acknowledge, comment, clear, delete), raise and clear from a rule chain on device telemetry, the ALARM_COUNT
 * WebSocket count, and customer scoping inside one tenant. Cross-tenant probes are in TvtAlarmNotificationIsolationIT.
 * <p>
 * The alarm engine is CE 4.3 (R). The rule-chain path is the same AlarmService the 4.3 alarm-rule calculated fields
 * (M7 screens) use, so alarms raised either way share one lifecycle.
 */
@TestPropertySource(properties = {"transport.http.enabled=true"})
public class TvtAlarmLifecycleIT extends TvtIntegrationTestBase {

    private static final long WAIT_S = 20;
    private final List<TvtWsClient> clients = new ArrayList<>();
    private String tag;

    @Before
    public void setUpAlarms() throws Exception {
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

    private Device device(String name, String accessToken) throws Exception {
        Device d = new Device();
        d.setName(name + "-" + tag);
        d.setType("default");
        return accessToken == null ? doPost("/api/device", d, Device.class)
                : doPost("/api/device?accessToken=" + accessToken, d, Device.class);
    }

    private JsonNode createAlarm(EntityId originator, String type, String severity) throws Exception {
        ObjectNode a = JacksonUtil.newObjectNode();
        a.set("originator", JacksonUtil.newObjectNode().put("entityType", originator.getEntityType().name()).put("id", originator.getId().toString()));
        a.put("type", type);
        a.put("severity", severity);
        return body(doPost("/api/alarm", a).andExpect(status().isOk()));
    }

    private static String id(JsonNode entity) {
        return entity.path("id").path("id").asText();
    }

    @Test
    public void restLifecycleWithSeverityUpdateAckCommentsClearAndDelete() throws Exception {
        Device d = device("alarm-rest", null);
        JsonNode created = createAlarm(d.getId(), "Door open", "MAJOR");
        String alarmId = id(created);
        assertThat(created.path("status").asText()).isEqualTo("ACTIVE_UNACK");
        assertThat(created.path("severity").asText()).isEqualTo("MAJOR");

        // update severity: same alarm, new severity
        ObjectNode update = (ObjectNode) created.deepCopy();
        update.put("severity", "CRITICAL");
        JsonNode updated = body(doPost("/api/alarm", update).andExpect(status().isOk()));
        assertThat(id(updated)).isEqualTo(alarmId);
        assertThat(updated.path("severity").asText()).isEqualTo("CRITICAL");
        assertThat(alarmsOf(d.getId())).hasSize(1);

        // acknowledge
        JsonNode acked = body(doPost("/api/alarm/" + alarmId + "/ack").andExpect(status().isOk()));
        assertThat(acked.path("status").asText()).isEqualTo("ACTIVE_ACK");
        assertThat(acked.path("ackTs").asLong()).isPositive();

        // comments: add, edit, list, delete
        ObjectNode comment = JacksonUtil.newObjectNode();
        comment.set("comment", JacksonUtil.newObjectNode().put("text", "Technician on the way"));
        JsonNode saved = body(doPost("/api/alarm/" + alarmId + "/comment", comment).andExpect(status().isOk()));
        String commentId = id(saved);
        ObjectNode edit = (ObjectNode) saved.deepCopy();
        edit.set("comment", JacksonUtil.newObjectNode().put("text", "Technician arrived"));
        JsonNode edited = body(doPost("/api/alarm/" + alarmId + "/comment", edit).andExpect(status().isOk()));
        assertThat(edited.path("comment").path("text").asText()).isEqualTo("Technician arrived");
        assertThat(edited.path("comment").path("edited").asBoolean()).isTrue();
        JsonNode comments = doGet("/api/alarm/" + alarmId + "/comment?pageSize=20&page=0&sortProperty=createdTime&sortOrder=ASC", JsonNode.class);
        String all = comments.toString();
        assertThat(all).contains("Technician arrived");
        assertThat(comments.path("data").findValuesAsText("type")).as("ack and severity change leave system comments").contains("SYSTEM", "OTHER");
        doDelete("/api/alarm/" + alarmId + "/comment/" + commentId).andExpect(status().isOk());
        assertThat(doGet("/api/alarm/" + alarmId + "/comment?pageSize=20&page=0", JsonNode.class).toString())
                .doesNotContain("Technician arrived\"");

        // clear
        JsonNode cleared = body(doPost("/api/alarm/" + alarmId + "/clear").andExpect(status().isOk()));
        assertThat(cleared.path("status").asText()).isEqualTo("CLEARED_ACK");
        JsonNode info = doGet("/api/alarm/info/" + alarmId, JsonNode.class);
        assertThat(info.path("originatorName").asText()).isEqualTo(d.getName());

        // the list screen query (Alarms page: GET /api/v2/alarms)
        JsonNode active = doGet("/api/v2/alarms?pageSize=20&page=0&statusList=ACTIVE", JsonNode.class);
        assertThat(active.toString()).doesNotContain(alarmId);
        JsonNode clearedList = doGet("/api/v2/alarms?pageSize=20&page=0&statusList=CLEARED", JsonNode.class);
        assertThat(clearedList.toString()).contains(alarmId);

        // delete
        doDelete("/api/alarm/" + alarmId).andExpect(status().isOk());
        doGet("/api/alarm/" + alarmId).andExpect(status().isNotFound());
        assertThat(alarmsOf(d.getId())).isEmpty();
    }

    @Test
    public void ruleChainRaisesAndClearsAlarmFromDeviceTelemetry() throws Exception {
        installThresholdAlarmChain("temperature", 30, "High Temperature", "CRITICAL");
        String tok = "alarm-chain-" + tag;
        Device d = device("alarm-chain", tok);

        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":35.5}");
            JsonNode alarms = alarmsOf(d.getId());
            assertThat(alarms).hasSize(1);
            assertThat(alarms.get(0).path("type").asText()).isEqualTo("High Temperature");
            assertThat(alarms.get(0).path("severity").asText()).isEqualTo("CRITICAL");
            assertThat(alarms.get(0).path("status").asText()).isEqualTo("ACTIVE_UNACK");
        });
        // a second high reading updates the same alarm (no duplicate)
        deviceTelemetry(tok, "{\"temperature\":37}");
        // a message without the key changes nothing
        deviceTelemetry(tok, "{\"humidity\":40}");

        deviceTelemetry(tok, "{\"temperature\":21}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> {
            JsonNode alarms = alarmsOf(d.getId());
            assertThat(alarms).hasSize(1);
            assertThat(alarms.get(0).path("status").asText()).isEqualTo("CLEARED_UNACK");
            assertThat(alarms.get(0).path("details").path("data").toString()).as("alarm details hold the message")
                    .contains("temperature");
        });

        // above the threshold again: a new alarm
        deviceTelemetry(tok, "{\"temperature\":40}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> {
            JsonNode alarms = alarmsOf(d.getId());
            assertThat(alarms).hasSize(2);
            assertThat(alarms.get(0).path("status").asText()).isEqualTo("ACTIVE_UNACK");
        });
    }

    @Test
    public void alarmCountIsPushedOverWebSocket() throws Exception {
        Device d = device("alarm-count", null);
        ObjectNode count = JacksonUtil.newObjectNode().put("type", "ALARM_COUNT").put("cmdId", 31);
        ObjectNode q = count.putObject("query");
        q.set("entityFilter", singleEntity(d.getId()));
        q.putArray("statusList").add("ACTIVE");
        q.putArray("keyFilters");
        TvtWsClient c = TvtWsClient.openAuthenticated(wsPort, token, count);
        clients.add(c);
        assertThat(c.await(f -> TvtWsClient.id(f) == 31 && f.path("count").asInt(-1) == 0, 10_000)).as("initial count").isNotNull();

        String alarmId = id(createAlarm(d.getId(), "Overload", "WARNING"));
        assertThat(c.await(f -> TvtWsClient.id(f) == 31 && f.path("count").asInt() == 1, 10_000)).as("count after create").isNotNull();
        createAlarm(d.getId(), "Vibration", "MINOR");
        assertThat(c.await(f -> TvtWsClient.id(f) == 31 && f.path("count").asInt() == 2, 10_000)).as("two active").isNotNull();
        doPost("/api/alarm/" + alarmId + "/clear").andExpect(status().isOk());
        assertThat(c.await(f -> TvtWsClient.id(f) == 31 && f.path("count").asInt() == 1, 10_000)).as("count after clear").isNotNull();
    }

    @Test
    public void alarmsQueryFindServesTheAlarmWidgets() throws Exception {
        Device d = device("alarm-query", null);
        String alarmId = id(createAlarm(d.getId(), "Pressure", "MINOR"));
        ObjectNode q = JacksonUtil.newObjectNode();
        q.set("entityFilter", singleEntity(d.getId()));
        ObjectNode pl = q.putObject("pageLink").put("page", 0).put("pageSize", 10).put("searchPropagatedAlarms", false);
        pl.putArray("statusList").add("ACTIVE");
        pl.putObject("sortOrder").put("direction", "DESC").putObject("key").put("type", "ALARM_FIELD").put("key", "createdTime");
        q.putArray("alarmFields").addObject().put("type", "ALARM_FIELD").put("key", "type");
        q.putArray("entityFields").addObject().put("type", "ENTITY_FIELD").put("key", "name");
        q.putArray("latestValues");
        q.putArray("keyFilters");
        JsonNode page = body(doPost("/api/alarmsQuery/find", q).andExpect(status().isOk()));
        assertThat(page.path("totalElements").asInt()).isEqualTo(1);
        assertThat(page.path("data").get(0).path("id").path("id").asText()).isEqualTo(alarmId);
        assertThat(page.path("data").get(0).path("originatorName").asText()).isEqualTo(d.getName());
    }

    @Test
    public void customerUsersSeeOnlyTheirCustomersAlarms() throws Exception {
        Device mine = device("cust-dev", null);
        Device other = device("other-dev", null);
        doPost("/api/customer/" + customerId.getId() + "/device/" + mine.getId().getId()).andExpect(status().isOk());
        String myAlarm = id(createAlarm(mine.getId(), "Leak", "MAJOR"));
        String otherAlarm = id(createAlarm(other.getId(), "Leak", "MAJOR"));

        loginCustomerUser();
        JsonNode list = doGet("/api/v2/alarms?pageSize=50&page=0", JsonNode.class);
        assertThat(list.toString()).contains(myAlarm).doesNotContain(otherAlarm);
        doGet("/api/alarm/info/" + myAlarm).andExpect(status().isOk());
        doPost("/api/alarm/" + myAlarm + "/ack").andExpect(status().isOk());
        doGet("/api/alarm/info/" + otherAlarm).andExpect(status().isForbidden());
        doPost("/api/alarm/" + otherAlarm + "/ack").andExpect(status().isForbidden());
        doPost("/api/alarm/" + otherAlarm + "/clear").andExpect(status().isForbidden());
        doGet("/api/v2/alarm/DEVICE/" + other.getId().getId() + "?pageSize=10&page=0").andExpect(status().isForbidden());

        // a customer of the same tenant that does not own the device sees nothing
        loginDifferentCustomer();
        assertThat(doGet("/api/v2/alarms?pageSize=50&page=0", JsonNode.class).toString()).doesNotContain(myAlarm).doesNotContain(otherAlarm);
        doGet("/api/alarm/info/" + myAlarm).andExpect(status().isForbidden());
        ObjectNode comment = JacksonUtil.newObjectNode();
        comment.set("comment", JacksonUtil.newObjectNode().put("text", "probe"));
        doPost("/api/alarm/" + myAlarm + "/comment", comment).andExpect(status().isForbidden());

        loginTenantAdmin();
        JsonNode mineNow = doGet("/api/alarm/info/" + myAlarm, JsonNode.class);
        assertThat(mineNow.path("status").asText()).as("only the owning customer's ack applied").isEqualTo("ACTIVE_ACK");
        assertThat(doGet("/api/alarm/info/" + otherAlarm, JsonNode.class).path("status").asText()).isEqualTo("ACTIVE_UNACK");
    }

}
