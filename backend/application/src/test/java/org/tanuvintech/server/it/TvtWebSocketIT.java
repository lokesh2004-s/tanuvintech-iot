// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.tanuvintech.server.ws.TvtWsLimits;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.notification.NotificationDeliveryMethod;
import org.thingsboard.server.common.data.notification.NotificationRequest;
import org.thingsboard.server.common.data.notification.NotificationRequestConfig;
import org.thingsboard.server.common.data.notification.NotificationType;
import org.thingsboard.server.common.data.notification.targets.NotificationTarget;
import org.thingsboard.server.common.data.notification.template.NotificationTemplate;
import org.thingsboard.server.controller.plugin.TbWebSocketHandler;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tanuvintech.server.it.TvtWsClient.err;
import static org.tanuvintech.server.it.TvtWsClient.historyCmd;
import static org.tanuvintech.server.it.TvtWsClient.latestCmd;
import static org.tanuvintech.server.it.TvtWsClient.singleEntity;
import static org.tanuvintech.server.it.TvtWsClient.tsCmd;

/**
 * /api/ws against docs/WEBSOCKET.md: auth frame, cmdId routing, tsCmd/historyCmd, unsubscribe, error codes, the
 * per-session / per-user / per-page limits, token expiry (error 2 + close 4401), server pings and reconnect replay.
 * The limits are set low here so they can be reached; production defaults are in thingsboard.yml (tvt.ws.*).
 */
@TestPropertySource(properties = {
        "tvt.ws.max-subscriptions-per-session=5",
        "tvt.ws.max-sessions-per-user=3",
        "tvt.ws.max-entities-per-page=50",
        "server.ws.ping_timeout=3000"
})
public class TvtWebSocketIT extends TvtIntegrationTestBase {

    private static final long WAIT = 10_000;

    @Autowired
    private TvtWsLimits wsLimits;
    @Autowired
    private TbWebSocketHandler wsHandler;

    private final List<TvtWsClient> clients = new ArrayList<>();
    private Device device;

    @Before
    public void setUpWs() throws Exception {
        loginTenantAdmin();
        wsLimits.reset();
        Device d = new Device();
        d.setName("WS-IT-" + System.nanoTime());
        d.setType("default");
        device = doPost("/api/device", d, Device.class);
    }

    @After
    public void closeClients() throws Exception {
        for (TvtWsClient c : clients) {
            c.closeBlocking();
        }
        clients.clear();
        wsLimits.reset();
    }

    private TvtWsClient connect(ObjectNode... cmds) throws Exception {
        TvtWsClient c = TvtWsClient.openAuthenticated(wsPort, token, cmds);
        clients.add(c);
        return c;
    }

    private void postTelemetry(DeviceId id, String json) throws Exception {
        send(HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + id.getId() + "/timeseries/ANY", json, token, null)
                .andExpect(status().isOk());
    }

    @Test
    public void firstFrameMustAuthenticate() throws Exception {
        TvtWsClient c = TvtWsClient.open(wsPort, "/api/ws");
        clients.add(c);
        c.cmds(latestCmd(1, singleEntity(device.getId()), "temp"));
        assertThat(c.awaitClose(WAIT)).isEqualTo(1008);
        assertThat(c.closeReason()).contains("Auth cmd is missing");
    }

    @Test
    public void badTokenClosesWith1008() throws Exception {
        TvtWsClient c = TvtWsClient.open(wsPort, "/api/ws");
        clients.add(c);
        c.auth("not-a-jwt");
        assertThat(c.awaitClose(WAIT)).isEqualTo(1008);
    }

    @Test
    public void tokenInUrlIsRefused() throws Exception {
        TvtWsClient c = TvtWsClient.open(wsPort, "/api/ws?token=" + token);
        clients.add(c);
        assertThat(c.awaitClose(WAIT)).isEqualTo(1008);
    }

    @Test
    public void routesUpdatesByCmdIdForTsLatestAndHistory() throws Exception {
        postTelemetry(device.getId(), "{\"temp\":20,\"hum\":50}");
        TvtWsClient c = connect(tsCmd(7, singleEntity(device.getId()), "temp"),
                latestCmd(9, singleEntity(device.getId()), "hum"));
        JsonNode first7 = c.awaitCmd(7, WAIT);
        JsonNode first9 = c.awaitCmd(9, WAIT);
        assertThat(first7).as("initial tsCmd reply").isNotNull();
        assertThat(err(first7)).isZero();
        assertThat(first9).as("initial latestCmd reply").isNotNull();
        assertThat(first9.toString()).contains("\"hum\"");

        postTelemetry(device.getId(), "{\"temp\":21.5,\"hum\":55}");
        JsonNode upd7 = c.await(f -> TvtWsClient.id(f) == 7 && f.toString().contains("21.5"), WAIT);
        JsonNode upd9 = c.await(f -> TvtWsClient.id(f) == 9 && f.toString().contains("55"), WAIT);
        assertThat(upd7).as("tsCmd update routed to cmdId 7").isNotNull();
        assertThat(upd7.toString()).doesNotContain("\"hum\"");
        assertThat(upd9).as("latest update routed to cmdId 9").isNotNull();

        c.cmds(historyCmd(11, singleEntity(device.getId()), "temp"));
        JsonNode hist = c.awaitCmd(11, WAIT);
        assertThat(hist).isNotNull();
        assertThat(hist.toString()).contains("21.5").contains("\"20");
    }

    @Test
    public void unknownCommandIsBadRequest() throws Exception {
        TvtWsClient c = connect();
        c.send("{\"cmds\":[{\"type\":\"NO_SUCH_CMD\",\"cmdId\":3}]}");
        JsonNode e = c.await(f -> f.has("errorCode"), WAIT);
        assertThat(err(e)).isEqualTo(1);
    }

    @Test
    public void subscriptionLimitAndUnsubscribeFreesSlot() throws Exception {
        TvtWsClient c = connect();
        for (int i = 1; i <= 5; i++) {
            c.cmds(latestCmd(i, singleEntity(device.getId()), "temp"));
            assertThat(err(c.awaitCmd(i, WAIT))).as("subscription " + i).isZero();
        }
        c.cmds(latestCmd(6, singleEntity(device.getId()), "temp"));
        JsonNode refused = c.awaitCmd(6, WAIT);
        assertThat(err(refused)).isEqualTo(4);
        assertThat(refused.path("errorMsg").asText()).contains("subscriptions per session");

        // re-sending an existing cmdId (the UI updates a widget's query this way) does not take a new slot
        // (CE sends no fresh page for an unchanged query, so: no error for cmdId 3, and a new cmdId is still refused)
        c.cmds(latestCmd(3, singleEntity(device.getId()), "hum"));
        assertThat(c.await(f -> TvtWsClient.id(f) == 3 && err(f) != 0, 3000)).as("re-sent cmdId refused").isNull();
        c.cmds(latestCmd(7, singleEntity(device.getId()), "temp"));
        assertThat(err(c.awaitCmd(7, WAIT))).as("still at the limit").isEqualTo(4);

        c.cmds(TvtWsClient.entityDataUnsubscribe(1));
        c.cmds(latestCmd(6, singleEntity(device.getId()), "temp"));
        assertThat(err(c.awaitCmd(6, WAIT))).as("slot freed by unsubscribe").isZero();
    }

    @Test
    public void pageSizeAboveCapIsRefused() throws Exception {
        TvtWsClient c = connect(latestCmd(2, TvtWsClient.entityType("DEVICE"), 51, "temp"));
        JsonNode e = c.awaitCmd(2, WAIT);
        assertThat(err(e)).isEqualTo(4);
        assertThat(e.path("errorMsg").asText()).contains("entities per page");
    }

    @Test
    public void sessionsPerUserLimit() throws Exception {
        List<TvtWsClient> open = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            TvtWsClient c = connect(latestCmd(1, singleEntity(device.getId()), "temp"));
            assertThat(err(c.awaitCmd(1, WAIT))).isZero();
            open.add(c);
        }
        TvtWsClient fourth = connect(latestCmd(1, singleEntity(device.getId()), "temp"));
        JsonNode refused = fourth.await(f -> f.has("errorCode"), WAIT);
        assertThat(err(refused)).isEqualTo(4);
        assertThat(refused.path("errorMsg").asText()).contains("limit reached");
        assertThat(fourth.awaitClose(WAIT)).isEqualTo(1008);

        open.get(0).closeBlocking();
        long deadline = System.currentTimeMillis() + WAIT;
        while (wsLimits.getMaxSessionsPerUser() > 0 && System.currentTimeMillis() < deadline) {
            TvtWsClient retry = connect(latestCmd(1, singleEntity(device.getId()), "temp"));
            JsonNode r = retry.awaitCmd(1, WAIT);
            if (r != null && err(r) == 0) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("closing a session did not free its slot");
    }

    @Test
    public void expiredTokenGetsError2AndClose4401() throws Exception {
        TvtWsClient c = connect(latestCmd(1, singleEntity(device.getId()), "temp"));
        assertThat(err(c.awaitCmd(1, WAIT))).isZero();
        expireAllSessionTokens();
        c.cmds(latestCmd(2, singleEntity(device.getId()), "hum"));
        JsonNode e = c.awaitCmd(2, WAIT);
        assertThat(err(e)).isEqualTo(2);
        assertThat(c.awaitClose(WAIT)).isEqualTo(TbWebSocketHandler.TVT_CLOSE_TOKEN_EXPIRED);
    }

    /** Simulates the access token passing its exp claim without waiting for it (the harness token lives for hours). */
    @SuppressWarnings("unchecked")
    private void expireAllSessionTokens() throws Exception {
        Field mapField = TbWebSocketHandler.class.getDeclaredField("internalSessionMap");
        mapField.setAccessible(true);
        Map<String, Object> sessions = (Map<String, Object>) mapField.get(wsHandler);
        assertThat(sessions).isNotEmpty();
        for (Object md : sessions.values()) {
            Field exp = md.getClass().getDeclaredField("tokenExpiresAt");
            exp.setAccessible(true);
            exp.setLong(md, 0L);
        }
    }

    @Test
    public void serverPingsAndDropsSilentClients() throws Exception {
        TvtWsClient answering = connect(latestCmd(1, singleEntity(device.getId()), "temp"));
        TvtWsClient silent = connect(latestCmd(1, singleEntity(device.getId()), "temp"));
        silent.setAnswerPings(false);
        assertThat(err(answering.awaitCmd(1, WAIT))).isZero();
        assertThat(err(silent.awaitCmd(1, WAIT))).isZero();

        // ping_timeout=3000: a ping every 1 s, closed with 4500 after 3 s without a pong
        assertThat(silent.awaitClose(8_000)).isEqualTo(4500);
        assertThat(silent.pings()).isGreaterThanOrEqualTo(1);
        assertThat(answering.pings()).isGreaterThanOrEqualTo(2);
        assertThat(answering.isOpen()).as("a client that answers pings stays connected").isTrue();
    }

    @Test
    public void reconnectReplaysSubscriptionsWithSameCmdIds() throws Exception {
        TvtWsClient first = connect(tsCmd(5, singleEntity(device.getId()), "temp"));
        assertThat(err(first.awaitCmd(5, WAIT))).isZero();
        first.closeBlocking();

        TvtWsClient second = connect(tsCmd(5, singleEntity(device.getId()), "temp"));
        assertThat(err(second.awaitCmd(5, WAIT))).isZero();
        postTelemetry(device.getId(), "{\"temp\":33.25}");
        assertThat(second.await(f -> TvtWsClient.id(f) == 5 && f.toString().contains("33.25"), WAIT))
                .as("updates resume on the replayed cmdId").isNotNull();
    }

    @Test
    public void notificationsCountAndMarkAsRead() throws Exception {
        ObjectNode sub = JacksonUtil.newObjectNode().put("type", "NOTIFICATIONS").put("cmdId", 20).put("limit", 10);
        ObjectNode count = JacksonUtil.newObjectNode().put("type", "NOTIFICATIONS_COUNT").put("cmdId", 21);
        TvtWsClient c = connect(sub, count);
        JsonNode initial = c.awaitCmd(20, WAIT);
        assertThat(initial).isNotNull();
        int unreadBefore = initial.path("totalUnreadCount").asInt();
        assertThat(c.awaitCmd(21, WAIT)).isNotNull();

        NotificationTarget target = createNotificationTarget(tenantAdminUserId);
        NotificationTemplate template = createNotificationTemplate(NotificationType.GENERAL, "WS IT", "ws-it-" + System.nanoTime(),
                NotificationDeliveryMethod.WEB);
        NotificationRequest request = NotificationRequest.builder()
                .targets(List.of(target.getUuidId()))
                .templateId(template.getId())
                .additionalConfig(new NotificationRequestConfig())
                .build();
        doPost("/api/notification/request", request, NotificationRequest.class);

        JsonNode arrived = c.await(f -> TvtWsClient.id(f) == 20 && f.path("update").has("id")
                && f.path("totalUnreadCount").asInt() == unreadBefore + 1, WAIT);
        assertThat(arrived).as("new notification pushed").isNotNull();
        assertThat(c.await(f -> TvtWsClient.id(f) == 21 && f.path("totalUnreadCount").asInt() == unreadBefore + 1, WAIT))
                .as("unread count pushed").isNotNull();
        String notificationId = arrived.path("update").path("id").path("id").asText();

        ObjectNode mark = JacksonUtil.newObjectNode().put("type", "MARK_NOTIFICATIONS_AS_READ").put("cmdId", 22);
        mark.putArray("notifications").add(notificationId);
        c.cmds(mark);
        assertThat(c.await(f -> TvtWsClient.id(f) == 21 && f.path("totalUnreadCount").asInt() == unreadBefore, WAIT))
                .as("count drops after mark-as-read").isNotNull();
    }

}
