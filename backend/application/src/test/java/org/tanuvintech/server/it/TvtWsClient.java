// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.java_websocket.WebSocket;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.framing.Framedata;
import org.java_websocket.handshake.ServerHandshake;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.id.EntityId;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * WebSocket client for the /api/ws suites. Unlike the CE test client it keeps every frame (so replies for several
 * cmdIds can be awaited in any order), records the close code and reason, and can stop answering server pings.
 */
public class TvtWsClient extends WebSocketClient {

    private final List<JsonNode> frames = new ArrayList<>();
    private final Set<Integer> consumed = new HashSet<>();
    private final CountDownLatch closed = new CountDownLatch(1);
    private volatile int closeCode = -1;
    private volatile String closeReason;
    private final AtomicInteger pings = new AtomicInteger();
    private volatile boolean answerPings = true;

    private TvtWsClient(URI uri) {
        super(uri);
    }

    public static TvtWsClient open(int port, String pathAndQuery) throws Exception {
        TvtWsClient c = new TvtWsClient(new URI("ws://localhost:" + port + pathAndQuery));
        c.setConnectionLostTimeout(0);
        if (!c.connectBlocking(10, TimeUnit.SECONDS)) {
            throw new AssertionError("WebSocket connect failed");
        }
        return c;
    }

    /** Opens /api/ws and sends the auth frame with the given commands. */
    public static TvtWsClient openAuthenticated(int port, String token, ObjectNode... cmds) throws Exception {
        TvtWsClient c = open(port, "/api/ws");
        c.auth(token, cmds);
        return c;
    }

    @Override
    public void onOpen(ServerHandshake handshake) {
    }

    @Override
    public void onMessage(String s) {
        synchronized (frames) {
            frames.add(JacksonUtil.toJsonNode(s));
            frames.notifyAll();
        }
    }

    @Override
    public void onClose(int code, String reason, boolean remote) {
        closeCode = code;
        closeReason = reason;
        closed.countDown();
        synchronized (frames) {
            frames.notifyAll();
        }
    }

    @Override
    public void onError(Exception e) {
    }

    @Override
    public void onWebsocketPing(WebSocket conn, Framedata f) {
        pings.incrementAndGet();
        if (answerPings) {
            super.onWebsocketPing(conn, f);
        }
    }

    public void setAnswerPings(boolean answerPings) {
        this.answerPings = answerPings;
    }

    public int pings() {
        return pings.get();
    }

    public String closeReason() {
        return closeReason;
    }

    public void auth(String token, ObjectNode... cmds) {
        ObjectNode w = JacksonUtil.newObjectNode();
        w.putObject("authCmd").put("cmdId", 0).put("token", token);
        ArrayNode arr = w.putArray("cmds");
        for (ObjectNode c : cmds) {
            arr.add(c);
        }
        send(JacksonUtil.toString(w));
    }

    public void cmds(ObjectNode... cmds) {
        ObjectNode w = JacksonUtil.newObjectNode();
        ArrayNode arr = w.putArray("cmds");
        for (ObjectNode c : cmds) {
            arr.add(c);
        }
        send(JacksonUtil.toString(w));
    }

    /** Waits for the first not-yet-consumed frame matching the predicate; null on timeout or close. */
    public JsonNode await(Predicate<JsonNode> p, long ms) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        synchronized (frames) {
            while (true) {
                for (int i = 0; i < frames.size(); i++) {
                    if (!consumed.contains(i) && p.test(frames.get(i))) {
                        consumed.add(i);
                        return frames.get(i);
                    }
                }
                long left = deadline - System.currentTimeMillis();
                if (left <= 0 || (closed.getCount() == 0)) {
                    return null;
                }
                frames.wait(left);
            }
        }
    }

    public JsonNode awaitCmd(int cmdId, long ms) throws InterruptedException {
        return await(f -> id(f) == cmdId, ms);
    }

    /** All frames received so far (for "nothing leaked" assertions). */
    public List<JsonNode> all() {
        synchronized (frames) {
            return new ArrayList<>(frames);
        }
    }

    /** Close code, or -1 if the connection is still open after the wait. */
    public int awaitClose(long ms) throws InterruptedException {
        closed.await(ms, TimeUnit.MILLISECONDS);
        return closeCode;
    }

    public static int id(JsonNode f) {
        return f.has("cmdId") ? f.get("cmdId").asInt() : f.path("subscriptionId").asInt(-1);
    }

    public static int err(JsonNode f) {
        return f == null ? -1 : f.path("errorCode").asInt(0);
    }

    // ---- command builders (JSON exactly as the UI sends it) ----

    public static ObjectNode singleEntity(EntityId id) {
        ObjectNode f = JacksonUtil.newObjectNode().put("type", "singleEntity");
        f.putObject("singleEntity").put("entityType", id.getEntityType().name()).put("id", id.getId().toString());
        return f;
    }

    public static ObjectNode entityList(String entityType, UUID... ids) {
        ObjectNode f = JacksonUtil.newObjectNode().put("type", "entityList").put("entityType", entityType);
        ArrayNode list = f.putArray("entityList");
        for (UUID id : ids) {
            list.add(id.toString());
        }
        return f;
    }

    public static ObjectNode entityType(String entityType) {
        return JacksonUtil.newObjectNode().put("type", "entityType").put("entityType", entityType);
    }

    public static ObjectNode query(ObjectNode filter, int pageSize) {
        ObjectNode q = JacksonUtil.newObjectNode();
        q.set("entityFilter", filter);
        q.putObject("pageLink").put("page", 0).put("pageSize", pageSize);
        q.putArray("entityFields").addObject().put("type", "ENTITY_FIELD").put("key", "name");
        q.putArray("latestValues");
        q.putArray("keyFilters");
        return q;
    }

    public static ObjectNode latestCmd(int cmdId, ObjectNode filter, int pageSize, String... tsKeys) {
        ObjectNode c = JacksonUtil.newObjectNode().put("type", "ENTITY_DATA").put("cmdId", cmdId);
        c.set("query", query(filter, pageSize));
        ArrayNode keys = c.putObject("latestCmd").putArray("keys");
        for (String k : tsKeys) {
            keys.addObject().put("type", "TIME_SERIES").put("key", k);
        }
        return c;
    }

    public static ObjectNode latestCmd(int cmdId, ObjectNode filter, String... tsKeys) {
        return latestCmd(cmdId, filter, 10, tsKeys);
    }

    public static ObjectNode tsCmd(int cmdId, ObjectNode filter, String key) {
        long now = System.currentTimeMillis();
        ObjectNode c = JacksonUtil.newObjectNode().put("type", "ENTITY_DATA").put("cmdId", cmdId);
        c.set("query", query(filter, 10));
        ObjectNode ts = c.putObject("tsCmd");
        ts.putArray("keys").add(key);
        ts.put("startTs", now - 60_000).put("timeWindow", 3_600_000).put("interval", 1000).put("limit", 1000).put("agg", "NONE");
        return c;
    }

    public static ObjectNode historyCmd(int cmdId, ObjectNode filter, String key) {
        long now = System.currentTimeMillis();
        ObjectNode c = JacksonUtil.newObjectNode().put("type", "ENTITY_DATA").put("cmdId", cmdId);
        c.set("query", query(filter, 10));
        ObjectNode h = c.putObject("historyCmd");
        h.putArray("keys").add(key);
        h.put("startTs", now - 3_600_000).put("endTs", now + 60_000).put("interval", 1000).put("limit", 1000).put("agg", "NONE");
        return c;
    }

    public static ObjectNode entityDataUnsubscribe(int cmdId) {
        return JacksonUtil.newObjectNode().put("type", "ENTITY_DATA_UNSUBSCRIBE").put("cmdId", cmdId);
    }

    public static ObjectNode v1Timeseries(int cmdId, EntityId id) {
        return JacksonUtil.newObjectNode().put("type", "TIMESERIES").put("cmdId", cmdId)
                .put("entityType", id.getEntityType().name()).put("entityId", id.getId().toString())
                .put("scope", "LATEST_TELEMETRY");
    }

    public static ObjectNode v1Attributes(int cmdId, EntityId id) {
        return JacksonUtil.newObjectNode().put("type", "ATTRIBUTES").put("cmdId", cmdId)
                .put("entityType", id.getEntityType().name()).put("entityId", id.getId().toString())
                .put("scope", "SERVER_SCOPE");
    }

    public static ObjectNode alarmData(int cmdId, ObjectNode filter) {
        ObjectNode c = JacksonUtil.newObjectNode().put("type", "ALARM_DATA").put("cmdId", cmdId);
        ObjectNode q = c.putObject("query");
        q.set("entityFilter", filter);
        ObjectNode pl = q.putObject("pageLink").put("page", 0).put("pageSize", 10).put("timeWindow", 86_400_000L)
                .put("searchPropagatedAlarms", false);
        pl.putObject("sortOrder").put("direction", "DESC").putObject("key").put("type", "ALARM_FIELD").put("key", "createdTime");
        q.putArray("alarmFields").addObject().put("type", "ALARM_FIELD").put("key", "type");
        q.putArray("entityFields");
        q.putArray("latestValues");
        q.putArray("keyFilters");
        return c;
    }

    public static ObjectNode entityCount(int cmdId, ObjectNode filter) {
        ObjectNode c = JacksonUtil.newObjectNode().put("type", "ENTITY_COUNT").put("cmdId", cmdId);
        c.putObject("query").set("entityFilter", filter);
        ((ObjectNode) c.get("query")).putArray("keyFilters");
        return c;
    }

}
