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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M6 notifications (FLOWS.md F3, LEDGER L006, L103, L150–L157, L195, L229; unk_9f008e6a): in-app (the bell, over
 * /api/ws) and email only; recipients are platform users; the mail server comes from TVT_MAIL_* only. Email goes to a
 * Mailpit SMTP catcher in a throw-away container.
 * <p>
 * {@link #f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears()} is F3 at integration level: device telemetry over
 * a threshold → TBEL rule chain → alarm → notification rule → bell notification + email; a normal reading clears the
 * alarm. The browser version is tests/e2e/specs/f3-alarm-notification.spec.ts.
 */
@TestPropertySource(properties = {"transport.http.enabled=true"})
public class TvtNotificationsIT extends TvtIntegrationTestBase {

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
    public void setUpNotifications() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 8);
        mailpit("DELETE", "/api/v1/messages");
        loginTenantAdmin();
    }

    @After
    public void closeWs() throws Exception {
        for (TvtWsClient c : clients) {
            c.closeBlocking();
        }
        clients.clear();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private JsonNode mailpit(String method, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        String b = http.send(req, HttpResponse.BodyHandlers.ofString()).body();
        return b == null || b.isBlank() || !b.trim().startsWith("{") ? JacksonUtil.newObjectNode() : JacksonUtil.toJsonNode(b);
    }

    /** Messages in the catcher sent to {@code to} whose subject contains {@code subjectPart}. */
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

    private String tenantAdminTarget() throws Exception {
        ObjectNode t = JacksonUtil.newObjectNode();
        t.put("name", "Tenant admins " + tag);
        ObjectNode cfg = t.putObject("configuration");
        cfg.put("type", "PLATFORM_USERS");
        cfg.putObject("usersFilter").put("type", "TENANT_ADMINISTRATORS");
        return body(doPost("/api/notification/target", t).andExpect(status().isOk())).path("id").path("id").asText();
    }

    private String template(String type, String subject, String body, boolean email) throws Exception {
        ObjectNode t = JacksonUtil.newObjectNode();
        t.put("name", "Template " + subject + " " + tag);
        t.put("notificationType", type);
        ObjectNode methods = t.putObject("configuration").putObject("deliveryMethodsTemplates");
        methods.putObject("WEB").put("method", "WEB").put("enabled", true).put("subject", subject).put("body", body);
        if (email) {
            methods.putObject("EMAIL").put("method", "EMAIL").put("enabled", true).put("subject", subject).put("body", "<p>" + body + "</p>");
        }
        return body(doPost("/api/notification/template", t).andExpect(status().isOk())).path("id").path("id").asText();
    }

    private TvtWsClient bell() throws Exception {
        ObjectNode sub = JacksonUtil.newObjectNode().put("type", "NOTIFICATIONS").put("cmdId", 40).put("limit", 10);
        ObjectNode count = JacksonUtil.newObjectNode().put("type", "NOTIFICATIONS_COUNT").put("cmdId", 41);
        TvtWsClient c = TvtWsClient.openAuthenticated(wsPort, token, sub, count);
        clients.add(c);
        assertThat(c.awaitCmd(40, 10_000)).isNotNull();
        return c;
    }

    // ---- tests ------------------------------------------------------------------------------------------------

    @Test
    public void deliveryMethodsAreInAppAndEmailOnly() throws Exception {
        JsonNode methods = doGet("/api/notification/deliveryMethods", JsonNode.class);
        List<String> names = new ArrayList<>();
        methods.forEach(m -> names.add(m.asText()));
        assertThat(names).containsExactly("WEB", "EMAIL");
    }

    @Test
    public void outOfScopeTemplatesAndRecipientsAreRefused() throws Exception {
        ObjectNode sms = JacksonUtil.newObjectNode();
        sms.put("name", "sms " + tag);
        sms.put("notificationType", "GENERAL");
        sms.putObject("configuration").putObject("deliveryMethodsTemplates")
                .putObject("SMS").put("method", "SMS").put("enabled", true).put("body", "hello");
        assertThat(getErrorMessage(doPost("/api/notification/template", sms).andExpect(status().isBadRequest())))
                .contains("SMS is not available");

        ObjectNode slack = JacksonUtil.newObjectNode();
        slack.put("name", "slack " + tag);
        ObjectNode cfg = slack.putObject("configuration");
        cfg.put("type", "SLACK");
        cfg.put("conversationType", "PUBLIC_CHANNEL");
        cfg.putObject("conversation").put("id", "C0123").put("name", "alerts").put("type", "PUBLIC_CHANNEL");
        doPost("/api/notification/target", slack).andExpect(status().isBadRequest());
        assertThat(doGet("/api/notification/targets?pageSize=50&page=0", JsonNode.class).toString()).doesNotContain("slack " + tag);
    }

    @Test
    public void mailServerIsSetByTheEnvironmentOnly() throws Exception {
        loginSysAdmin();
        JsonNode mail = doGet("/api/admin/settings/mail", JsonNode.class);
        assertThat(mail.path("jsonValue").path("smtpHost").asText()).isEqualTo(MAILPIT.getHost());
        assertThat(mail.path("jsonValue").path("mailFrom").asText()).isEqualTo(MAIL_FROM);
        assertThat(mail.path("jsonValue").path("tvtManagedByEnvironment").asBoolean()).isTrue();
        assertThat(mail.path("jsonValue").has("password")).isFalse();

        ObjectNode change = (ObjectNode) mail.deepCopy();
        ((ObjectNode) change.path("jsonValue")).put("smtpHost", "evil.example.test");
        assertThat(getErrorMessage(doPost("/api/admin/settings", change).andExpect(status().isBadRequest())))
                .contains("TVT_MAIL_");
        assertThat(doGet("/api/admin/settings/mail", JsonNode.class).path("jsonValue").path("smtpHost").asText()).isEqualTo(MAILPIT.getHost());

        // "Send test mail" uses the environment server whatever the browser sends
        doPost("/api/admin/settings/testMail", change).andExpect(status().isOk());
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> assertThat(mails(SYS_ADMIN_EMAIL, "")).isNotEmpty());
    }

    @Test
    public void manualRequestReachesTheBellAndTheMailboxAndCanBeMarkedRead() throws Exception {
        String target = tenantAdminTarget();
        String subject = "Maintenance " + tag;
        String templateId = template("GENERAL", subject, "Planned maintenance tonight", true);
        TvtWsClient c = bell();

        ObjectNode req = JacksonUtil.newObjectNode();
        req.putArray("targets").add(target);
        req.set("templateId", JacksonUtil.newObjectNode().put("entityType", "NOTIFICATION_TEMPLATE").put("id", templateId));
        req.putObject("additionalConfig").put("sendingDelayInSec", 0);
        JsonNode preview = body(doPost("/api/notification/request/preview", req).andExpect(status().isOk()));
        assertThat(preview.path("processedTemplates").has("WEB")).isTrue();
        assertThat(preview.path("processedTemplates").has("EMAIL")).isTrue();
        assertThat(preview.path("totalRecipientsCount").asInt()).isGreaterThanOrEqualTo(1);
        doPost("/api/notification/request", req).andExpect(status().isOk());

        JsonNode pushed = c.await(f -> TvtWsClient.id(f) == 40 && f.path("update").path("subject").asText().equals(subject), 15_000);
        assertThat(pushed).as("pushed to the bell").isNotNull();
        String notificationId = pushed.path("update").path("id").path("id").asText();
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(mails(tenantAdminUser.getEmail(), subject)).hasSize(1));

        // REST inbox and mark-as-read (the Notification center page)
        JsonNode unread = doGet("/api/notifications?pageSize=20&page=0&unreadOnly=true", JsonNode.class);
        assertThat(unread.toString()).contains(notificationId);
        int before = doGet("/api/notifications/unread/count?deliveryMethod=WEB", Integer.class);
        send(org.springframework.http.HttpMethod.PUT, "/api/notification/" + notificationId + "/read", null, token, null).andExpect(status().isOk());
        assertThat(doGet("/api/notifications/unread/count?deliveryMethod=WEB", Integer.class)).isEqualTo(before - 1);
        assertThat(c.await(f -> TvtWsClient.id(f) == 41 && f.path("totalUnreadCount").asInt(-1) == before - 1, 10_000))
                .as("bell count follows").isNotNull();

        // user notification settings and the request list are served
        doGet("/api/notification/settings/user").andExpect(status().isOk());
        assertThat(doGet("/api/notification/requests?pageSize=20&page=0", JsonNode.class).toString()).contains(subject);
    }

    @Test
    public void f3TelemetryRaisesAlarmBellNotificationAndEmailThenClears() throws Exception {
        String alarmType = "High Temperature " + tag;
        String target = tenantAdminTarget();
        String templateId = template("ALARM", "Alarm ${alarmType}: ${action}",
                "Severity ${alarmSeverity} on ${alarmOriginatorName}", true);
        ObjectNode rule = JacksonUtil.newObjectNode();
        rule.put("name", "F3 alarm rule " + tag);
        rule.put("enabled", true);
        rule.put("triggerType", "ALARM");
        rule.set("templateId", JacksonUtil.newObjectNode().put("entityType", "NOTIFICATION_TEMPLATE").put("id", templateId));
        ObjectNode trigger = rule.putObject("triggerConfig");
        trigger.put("triggerType", "ALARM");
        trigger.putArray("alarmTypes").add(alarmType);
        ArrayNode notifyOn = trigger.putArray("notifyOn");
        notifyOn.add("CREATED").add("CLEARED");
        ObjectNode recipients = rule.putObject("recipientsConfig");
        recipients.put("triggerType", "ALARM");
        recipients.putObject("escalationTable").putArray("0").add(target);
        doPost("/api/notification/rule", rule).andExpect(status().isOk());

        installThresholdAlarmChain("temperature", 30, alarmType, "CRITICAL");
        String tok = "f3-notifications-" + tag; // M3 token policy: at least 20 characters
        Device d = new Device();
        d.setName("F3 sensor " + tag);
        d.setType("default");
        Device device = doPost("/api/device?accessToken=" + tok, d, Device.class);
        TvtWsClient c = bell();

        await().atMost(WAIT_S, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(tok, "{\"temperature\":36.6}");
            assertThat(alarmsOf(device.getId())).hasSize(1);
        });
        JsonNode created = c.await(f -> TvtWsClient.id(f) == 40
                && f.path("update").path("subject").asText().equals("Alarm " + alarmType + ": created"), 15_000);
        assertThat(created).as("bell notification for the new alarm").isNotNull();
        assertThat(created.path("update").path("text").asText()).containsIgnoringCase("critical").contains(device.getName()); // CE renders the severity in lower case
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(mails(tenantAdminUser.getEmail(), "Alarm " + alarmType + ": created")).hasSize(1));

        deviceTelemetry(tok, "{\"temperature\":22}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(alarmsOf(device.getId()).get(0).path("status").asText()).isEqualTo("CLEARED_UNACK"));
        assertThat(c.await(f -> TvtWsClient.id(f) == 40
                && f.path("update").path("subject").asText().equals("Alarm " + alarmType + ": cleared"), 15_000))
                .as("bell notification for the clear").isNotNull();
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(mails(tenantAdminUser.getEmail(), "Alarm " + alarmType + ": cleared")).hasSize(1));

        // mark as read over the WebSocket (the bell's "mark as read")
        String createdId = created.path("update").path("id").path("id").asText();
        ObjectNode mark = JacksonUtil.newObjectNode().put("type", "MARK_NOTIFICATIONS_AS_READ").put("cmdId", 42);
        mark.putArray("notifications").add(createdId);
        c.cmds(mark);
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(doGet("/api/notifications?pageSize=50&page=0&unreadOnly=true", JsonNode.class).toString()).doesNotContain(createdId));
    }

}
