// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.After;
import org.junit.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.ResultActions;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tanuvintech.server.it.TvtWsClient.singleEntity;

/**
 * M6 cross-tenant probes for alarms and notifications (ARCHITECTURE.md §9 "Tenant isolation"; SECURITY.md). Tenant A
 * owns a device, an alarm with a comment, and notification targets, templates, rules, a request and an in-app
 * notification. Tenant B's admin, tenant B's customer user and another customer of tenant A probe every alarm and
 * notification endpoint by id and every list; nothing of A's may be read or changed. CE answers id probes with 403
 * (tvt_m2_cross_tenant_403_vs_404), so 403 and 404 both count as refused.
 */
public class TvtAlarmNotificationIsolationIT extends TvtIntegrationTestBase {

    private final List<TvtWsClient> clients = new ArrayList<>();

    @After
    public void closeWs() throws Exception {
        for (TvtWsClient c : clients) {
            c.closeBlocking();
        }
        clients.clear();
    }

    private record Victim(Device device, String alarmId, String commentId, String targetId, String templateId,
                          String ruleId, String requestId, String notificationId) {
    }

    private static String id(JsonNode n) {
        return n.path("id").path("id").asText();
    }

    private Victim victim() throws Exception {
        loginTenantAdmin();
        Device d = new Device();
        d.setName("victim-device");
        d.setType("default");
        Device device = doPost("/api/device", d, Device.class);

        ObjectNode a = JacksonUtil.newObjectNode();
        a.set("originator", JacksonUtil.newObjectNode().put("entityType", "DEVICE").put("id", device.getId().getId().toString()));
        a.put("type", "Victim alarm");
        a.put("severity", "CRITICAL");
        String alarmId = id(body(doPost("/api/alarm", a).andExpect(status().isOk())));
        ObjectNode c = JacksonUtil.newObjectNode();
        c.set("comment", JacksonUtil.newObjectNode().put("text", "victim comment"));
        String commentId = id(body(doPost("/api/alarm/" + alarmId + "/comment", c).andExpect(status().isOk())));

        ObjectNode t = JacksonUtil.newObjectNode();
        t.put("name", "victim target");
        t.putObject("configuration").put("type", "PLATFORM_USERS").putObject("usersFilter").put("type", "TENANT_ADMINISTRATORS");
        String targetId = id(body(doPost("/api/notification/target", t).andExpect(status().isOk())));

        ObjectNode tpl = JacksonUtil.newObjectNode();
        tpl.put("name", "victim template");
        tpl.put("notificationType", "GENERAL");
        tpl.putObject("configuration").putObject("deliveryMethodsTemplates").putObject("WEB")
                .put("method", "WEB").put("enabled", true).put("subject", "victim subject").put("body", "victim body");
        String templateId = id(body(doPost("/api/notification/template", tpl).andExpect(status().isOk())));

        ObjectNode alarmTpl = tpl.deepCopy();
        alarmTpl.put("name", "victim alarm template");
        alarmTpl.put("notificationType", "ALARM");
        String alarmTemplateId = id(body(doPost("/api/notification/template", alarmTpl).andExpect(status().isOk())));
        ObjectNode rule = JacksonUtil.newObjectNode();
        rule.put("name", "victim rule");
        rule.put("enabled", true);
        rule.put("triggerType", "ALARM");
        rule.set("templateId", JacksonUtil.newObjectNode().put("entityType", "NOTIFICATION_TEMPLATE").put("id", alarmTemplateId));
        rule.putObject("triggerConfig").put("triggerType", "ALARM").putArray("notifyOn").add("CREATED");
        rule.putObject("recipientsConfig").put("triggerType", "ALARM").putObject("escalationTable").putArray("0").add(targetId);
        String ruleId = id(body(doPost("/api/notification/rule", rule).andExpect(status().isOk())));

        ObjectNode req = JacksonUtil.newObjectNode();
        req.putArray("targets").add(targetId);
        req.set("templateId", JacksonUtil.newObjectNode().put("entityType", "NOTIFICATION_TEMPLATE").put("id", templateId));
        req.putObject("additionalConfig").put("sendingDelayInSec", 0);
        String requestId = id(body(doPost("/api/notification/request", req).andExpect(status().isOk())));

        String notificationId = null;
        for (int i = 0; i < 50 && notificationId == null; i++) {
            for (JsonNode n : doGet("/api/notifications?pageSize=50&page=0", JsonNode.class).path("data")) {
                if ("victim subject".equals(n.path("subject").asText())) {
                    notificationId = id(n);
                }
            }
            if (notificationId == null) {
                Thread.sleep(200);
            }
        }
        assertThat(notificationId).as("victim's in-app notification").isNotNull();
        return new Victim(device, alarmId, commentId, targetId, templateId, ruleId, requestId, notificationId);
    }

    private void refused(ResultActions r, String what) throws Exception {
        int s = r.andReturn().getResponse().getStatus();
        assertThat(s).as(what + " answered " + s).isIn(403, 404);
    }

    private void probeAll(Victim v, String who) throws Exception {
        String al = "/api/alarm/" + v.alarmId();
        refused(doGet(al), who + " GET alarm");
        refused(doGet("/api/alarm/info/" + v.alarmId()), who + " GET alarm info");
        refused(doPost(al + "/ack"), who + " ack");
        refused(doPost(al + "/clear"), who + " clear");
        refused(doDelete(al), who + " delete alarm");
        refused(doPost(al + "/assign/" + savedDifferentTenantUserIdOrRandom()), who + " assign");
        refused(doGet(al + "/comment?pageSize=10&page=0"), who + " list comments");
        ObjectNode c = JacksonUtil.newObjectNode();
        c.set("comment", JacksonUtil.newObjectNode().put("text", "intruder"));
        refused(doPost(al + "/comment", c), who + " add comment");
        refused(doDelete(al + "/comment/" + v.commentId()), who + " delete comment");
        refused(doGet("/api/v2/alarm/DEVICE/" + v.device().getId().getId() + "?pageSize=10&page=0"), who + " alarms of device");
        ObjectNode forged = JacksonUtil.newObjectNode();
        forged.set("originator", JacksonUtil.newObjectNode().put("entityType", "DEVICE").put("id", v.device().getId().getId().toString()));
        forged.put("type", "Forged");
        forged.put("severity", "MINOR");
        refused(doPost("/api/alarm", forged), who + " create alarm on foreign device");
        assertThat(doGet("/api/v2/alarms?pageSize=100&page=0", JsonNode.class).toString()).as(who + " alarm list").doesNotContain(v.alarmId());
        doGet("/api/alarm/highestSeverity/DEVICE/" + v.device().getId().getId()).andExpect(r -> {
            int s = r.getResponse().getStatus();
            assertThat(s == 403 || s == 404 || r.getResponse().getContentAsString().isEmpty())
                    .as(who + " highest severity of a foreign device").isTrue();
        });

        if (!who.contains("customer")) { // notification management is for tenant administrators
            refused(doGet("/api/notification/target/" + v.targetId()), who + " GET target");
            refused(doDelete("/api/notification/target/" + v.targetId()), who + " DELETE target");
            refused(doGet("/api/notification/template/" + v.templateId()), who + " GET template");
            refused(doDelete("/api/notification/template/" + v.templateId()), who + " DELETE template");
            refused(doGet("/api/notification/rule/" + v.ruleId()), who + " GET rule");
            refused(doDelete("/api/notification/rule/" + v.ruleId()), who + " DELETE rule");
            refused(doGet("/api/notification/request/" + v.requestId()), who + " GET request");
            refused(doDelete("/api/notification/request/" + v.requestId()), who + " DELETE request");
            for (String list : new String[]{"/api/notification/targets", "/api/notification/templates", "/api/notification/rules",
                    "/api/notification/requests"}) {
                assertThat(doGet(list + "?pageSize=100&page=0", JsonNode.class).toString()).as(who + " " + list)
                        .doesNotContain(v.targetId()).doesNotContain(v.templateId()).doesNotContain(v.ruleId()).doesNotContain(v.requestId());
            }
            ObjectNode reuse = JacksonUtil.newObjectNode();
            reuse.putArray("targets").add(v.targetId());
            reuse.set("templateId", JacksonUtil.newObjectNode().put("entityType", "NOTIFICATION_TEMPLATE").put("id", v.templateId()));
            reuse.putObject("additionalConfig").put("sendingDelayInSec", 0);
            int s = doPost("/api/notification/request", reuse).andReturn().getResponse().getStatus();
            assertThat(s).as(who + " request with foreign target and template").isIn(400, 403, 404);
        }
        assertThat(doGet("/api/notifications?pageSize=100&page=0", JsonNode.class).toString()).as(who + " inbox")
                .doesNotContain(v.notificationId()).doesNotContain("victim subject");
        send(HttpMethod.PUT, "/api/notification/" + v.notificationId() + "/read", null, token, null);
        send(HttpMethod.DELETE, "/api/notification/" + v.notificationId(), null, token, null);

        // ALARM_DATA / ALARM_COUNT on the foreign device over the WebSocket: error 3, no data
        ObjectNode count = JacksonUtil.newObjectNode().put("type", "ALARM_COUNT").put("cmdId", 5);
        count.putObject("query").set("entityFilter", singleEntity(v.device().getId()));
        TvtWsClient ws = TvtWsClient.openAuthenticated(wsPort, token, count, TvtWsClient.alarmData(6, singleEntity(v.device().getId())));
        clients.add(ws);
        JsonNode cnt = ws.awaitCmd(5, 10_000);
        JsonNode data = ws.awaitCmd(6, 10_000);
        assertThat(cnt).as(who + " ALARM_COUNT reply").isNotNull();
        assertThat(TvtWsClient.err(cnt)).as(who + " ALARM_COUNT error").isEqualTo(3);
        assertThat(data).isNotNull();
        assertThat(TvtWsClient.err(data)).as(who + " ALARM_DATA error").isEqualTo(3);
        assertThat(ws.all().toString()).doesNotContain(v.alarmId()).doesNotContain("Victim alarm");
    }

    private String savedDifferentTenantUserIdOrRandom() {
        return savedDifferentTenantUser != null ? savedDifferentTenantUser.getId().getId().toString() : java.util.UUID.randomUUID().toString();
    }

    private void assertVictimUntouched(Victim v) throws Exception {
        loginTenantAdmin();
        JsonNode alarm = doGet("/api/alarm/info/" + v.alarmId(), JsonNode.class);
        assertThat(alarm.path("status").asText()).isEqualTo("ACTIVE_UNACK");
        assertThat(alarm.path("assigneeId").isMissingNode() || alarm.path("assigneeId").isNull()).isTrue();
        String comments = doGet("/api/alarm/" + v.alarmId() + "/comment?pageSize=50&page=0", JsonNode.class).toString();
        assertThat(comments).contains("victim comment").doesNotContain("intruder");
        doGet("/api/notification/target/" + v.targetId()).andExpect(status().isOk());
        doGet("/api/notification/template/" + v.templateId()).andExpect(status().isOk());
        doGet("/api/notification/rule/" + v.ruleId()).andExpect(status().isOk());
        doGet("/api/notification/request/" + v.requestId()).andExpect(status().isOk());
        JsonNode inbox = doGet("/api/notifications?pageSize=50&page=0&unreadOnly=true", JsonNode.class);
        assertThat(inbox.toString()).as("still unread, not deleted").contains(v.notificationId());
        assertThat(doGet("/api/v2/alarm/DEVICE/" + v.device().getId().getId() + "?pageSize=10&page=0", JsonNode.class)
                .path("data").toString()).doesNotContain("Forged");
    }

    @Test
    public void otherTenantAdminIsRefused() throws Exception {
        Victim v = victim();
        loginDifferentTenant();
        probeAll(v, "tenant B admin");
        assertVictimUntouched(v);
    }

    @Test
    public void otherTenantCustomerUserIsRefused() throws Exception {
        Victim v = victim();
        loginDifferentTenantCustomer();
        probeAll(v, "tenant B customer");
        assertVictimUntouched(v);
    }

    @Test
    public void otherCustomerOfTheSameTenantIsRefused() throws Exception {
        Victim v = victim();
        loginDifferentCustomer();
        probeAll(v, "tenant A other customer");
        // notification management endpoints are tenant-admin only
        refused(doGet("/api/notification/target/" + v.targetId()), "customer GET target");
        refused(doGet("/api/notification/rule/" + v.ruleId()), "customer GET rule");
        assertVictimUntouched(v);
    }

}
