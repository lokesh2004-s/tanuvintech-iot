// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttMessageListener;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.tanuvintech.common.security.DeviceAccessTokens;
import org.tanuvintech.server.transport.IngestGate;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.DeviceProfileProvisionType;
import org.thingsboard.server.common.data.device.profile.AllowCreateNewDevicesDeviceProfileProvisionConfiguration;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.queue.common.TbProtoQueueMsg;
import org.thingsboard.server.queue.memory.InMemoryStorage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * M4 Device API (docs/DEVICE_API.md, ARCHITECTURE.md §6) on the CE MQTT and HTTP transports of the fork, with the M3
 * hashed access tokens: telemetry, attributes (with request/response and shared-attribute push), server-side RPC,
 * authentication with good, bad, hash-as-token and revoked tokens, error answers, and back-pressure.
 * <p>
 * LEDGER rows: L235–L240 (Device API), F2 (L228) up to storage, unk_f1ac963e (ingest → storage).
 */
@TestPropertySource(properties = {
        "transport.http.enabled=true",
        "transport.mqtt.enabled=true",
        "tvt.ingest.queue-capacity=500",
        "tvt.ingest.resume-ratio=0.8",
        "tvt.ingest.retry-after-seconds=3",
        "tvt.ingest.resume-check-ms=20",
})
public class TvtDeviceApiIT extends TvtIntegrationTestBase {

    private static final int MQTT_PORT = TestSocketUtils.findAvailableTcpPort();
    private static final String BACKLOG_TOPIC = "tvt.it.backlog";
    private static final long WAIT_S = 20;

    @DynamicPropertySource
    static void mqttPort(DynamicPropertyRegistry registry) {
        registry.add("transport.mqtt.bind_port", () -> MQTT_PORT);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private IngestGate gate;
    @Autowired
    private InMemoryStorage storage;

    private String tag;
    private final List<MqttAsyncClient> clients = new ArrayList<>();
    private ExecutorService pool;

    @Before
    public void setUpDeviceApi() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 8);
        pool = Executors.newFixedThreadPool(4);
        loginTenantAdmin();
    }

    @After
    public void tearDownDeviceApi() throws Exception {
        drainBacklog();
        for (MqttAsyncClient c : clients) {
            try {
                if (c.isConnected()) {
                    c.disconnectForcibly(1000);
                }
                c.close();
            } catch (MqttException ignored) {
            }
        }
        pool.shutdownNow();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private Device device(String name, String accessToken) throws Exception {
        Device d = new Device();
        d.setName(name + "-" + tag);
        d.setType("default");
        return doPost("/api/device?accessToken=" + accessToken, d, Device.class);
    }

    private String newToken(String what) {
        return what + "-token-" + tag + "-" + UUID.randomUUID().toString().substring(0, 6);
    }

    private MqttAsyncClient mqtt(String username) throws MqttException {
        MqttAsyncClient c = new MqttAsyncClient("tcp://localhost:" + MQTT_PORT, "tvt-it-" + UUID.randomUUID(), new MemoryPersistence());
        clients.add(c);
        MqttConnectOptions o = new MqttConnectOptions();
        o.setCleanSession(true);
        o.setAutomaticReconnect(false);
        o.setKeepAliveInterval(60);
        // no fallback to MQTT 3.1 after a refused CONNACK (3.1 limits client ids to 23 characters)
        o.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
        if (username != null) {
            o.setUserName(username);
        }
        c.connect(o).waitForCompletion(TimeUnit.SECONDS.toMillis(WAIT_S));
        return c;
    }

    private void publish(MqttAsyncClient c, String topic, String json) throws MqttException {
        c.publish(topic, json.getBytes(StandardCharsets.UTF_8), 1, false).waitForCompletion(TimeUnit.SECONDS.toMillis(WAIT_S));
    }

    private BlockingQueue<String[]> subscribe(MqttAsyncClient c, String filter) throws MqttException {
        BlockingQueue<String[]> q = new LinkedBlockingQueue<>();
        IMqttMessageListener l = (topic, m) -> q.add(new String[]{topic, new String(m.getPayload(), StandardCharsets.UTF_8)});
        c.subscribe(filter, 1, l).waitForCompletion(TimeUnit.SECONDS.toMillis(WAIT_S));
        return q;
    }

    private JsonNode timeseries(Device d, String keys) throws Exception {
        return body(send(HttpMethod.GET, "/api/plugins/telemetry/DEVICE/" + d.getUuidId() + "/values/timeseries?keys=" + keys, null, token, null));
    }

    private void saveShared(Device d, String json) throws Exception {
        assertThat(send(HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + d.getUuidId() + "/attributes/SHARED_SCOPE", json, token, null)
                .andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    private JsonNode clientAttributes(Device d) throws Exception {
        return body(send(HttpMethod.GET, "/api/plugins/telemetry/DEVICE/" + d.getUuidId() + "/values/attributes/CLIENT_SCOPE", null, token, null));
    }

    private String latest(JsonNode ts, String key) {
        JsonNode arr = ts.get(key);
        return arr == null || arr.isEmpty() ? null : arr.get(0).get("value").asText();
    }

    private String attr(JsonNode attrs, String key) {
        for (JsonNode a : attrs) {
            if (key.equals(a.get("key").asText())) {
                return a.get("value").asText();
            }
        }
        return null;
    }

    private int http(HttpMethod m, String url, String body) throws Exception {
        return send(m, url, body, null, null).andReturn().getResponse().getStatus();
    }

    private void fillBacklog(int n) {
        for (int i = 0; i < n; i++) {
            storage.put(BACKLOG_TOPIC, new TbProtoQueueMsg<>(UUID.randomUUID(), TransportProtos.ToCoreMsg.getDefaultInstance()));
        }
    }

    private void drainBacklog() throws InterruptedException {
        while (!storage.get(BACKLOG_TOPIC).isEmpty()) {
            // drop the filler messages
        }
    }

    private int replaceToken(Device d, String newToken) throws Exception {
        DeviceCredentials c = doGet("/api/device/" + d.getUuidId() + "/credentials", DeviceCredentials.class);
        c.setCredentialsId(newToken);
        return send(HttpMethod.POST, "/api/device/credentials", c, token, null).andReturn().getResponse().getStatus();
    }

    private static int connectReasonCode(Throwable t) {
        return t instanceof MqttException me ? me.getReasonCode() : -1;
    }

    // ---- MQTT -------------------------------------------------------------------------------------------------

    /** L235, L236: MQTT CONNECT with the access token as user name (stored hashed), telemetry in all three shapes. */
    @Test
    public void mqttTelemetryWithHashedToken() throws Exception {
        String tok = newToken("mqtt");
        Device d = device("mqtt-ts", tok);
        assertThat(jdbcTemplate.queryForObject("SELECT credentials_id FROM device_credentials WHERE device_id = ?", String.class, d.getUuidId()))
                .isEqualTo(DeviceAccessTokens.hash(tok));

        MqttAsyncClient c = mqtt(tok);
        assertThat(c.isConnected()).isTrue();
        // plain key-value object (server time)
        publish(c, "v1/devices/me/telemetry", "{\"temperature\":21.5,\"humidity\":40,\"door\":\"open\",\"on\":true}");
        // with a device timestamp
        long ts = System.currentTimeMillis() - 60_000;
        publish(c, "v1/devices/me/telemetry", "{\"ts\":" + ts + ",\"values\":{\"pressure\":1013.2}}");
        // array of timestamped objects
        publish(c, "v1/devices/me/telemetry", "[{\"ts\":" + (ts - 1000) + ",\"values\":{\"rssi\":-70}},{\"ts\":" + ts + ",\"values\":{\"rssi\":-65}}]");

        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> {
            JsonNode t = timeseries(d, "temperature,humidity,door,on,pressure,rssi");
            assertThat(latest(t, "temperature")).isEqualTo("21.5");
            assertThat(latest(t, "humidity")).isEqualTo("40");
            assertThat(latest(t, "door")).isEqualTo("open");
            assertThat(latest(t, "on")).isEqualTo("true");
            assertThat(latest(t, "pressure")).isEqualTo("1013.2");
            assertThat(t.get("pressure").get(0).get("ts").asLong()).isEqualTo(ts);
            assertThat(latest(t, "rssi")).isEqualTo("-65");
        });
        Integer rows = jdbcTemplate.queryForObject("SELECT count(*) FROM ts_kv WHERE entity_id = ?", Integer.class, d.getUuidId());
        assertThat(rows).isEqualTo(7);
    }

    /** L237: client attributes up, attribute request/response, shared-attribute updates pushed to the device. */
    @Test
    public void mqttAttributesRequestResponseAndSharedUpdates() throws Exception {
        String tok = newToken("attr");
        Device d = device("mqtt-attr", tok);
        MqttAsyncClient c = mqtt(tok);

        publish(c, "v1/devices/me/attributes", "{\"firmware\":\"1.0.3\",\"model\":\"TVT-1\"}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> assertThat(attr(clientAttributes(d), "firmware")).isEqualTo("1.0.3"));

        saveShared(d, "{\"targetTemp\":22}");

        BlockingQueue<String[]> responses = subscribe(c, "v1/devices/me/attributes/response/+");
        publish(c, "v1/devices/me/attributes/request/7", "{\"clientKeys\":\"firmware,model\",\"sharedKeys\":\"targetTemp\"}");
        String[] resp = responses.poll(WAIT_S, TimeUnit.SECONDS);
        assertThat(resp).as("attribute response").isNotNull();
        assertThat(resp[0]).isEqualTo("v1/devices/me/attributes/response/7");
        JsonNode r = JacksonUtil.toJsonNode(resp[1]);
        assertThat(r.get("client").get("firmware").asText()).isEqualTo("1.0.3");
        assertThat(r.get("client").get("model").asText()).isEqualTo("TVT-1");
        assertThat(r.get("shared").get("targetTemp").asInt()).isEqualTo(22);

        BlockingQueue<String[]> updates = subscribe(c, "v1/devices/me/attributes");
        // The SUBACK does not wait for the device actor (CE, LEDGER tvt_m10_attribute_subscribe_gap), so a change saved
        // right after it can be missed: change the value until one change is pushed.
        String[] upd = null;
        int value = 23;
        for (int i = 0; i < WAIT_S && upd == null; i++) {
            saveShared(d, "{\"targetTemp\":" + ++value + "}");
            upd = updates.poll(1, TimeUnit.SECONDS);
        }
        assertThat(upd).as("shared attribute update").isNotNull();
        assertThat(JacksonUtil.toJsonNode(upd[1]).get("targetTemp").asInt()).isBetween(24, value);
        // once the subscription is active, every change arrives
        updates.clear();
        saveShared(d, "{\"targetTemp\":99}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).until(() -> {
            String[] u = updates.poll();
            return u != null && JacksonUtil.toJsonNode(u[1]).get("targetTemp").asInt() == 99;
        });
    }

    /** L238: server-side RPC to an MQTT device (two-way and one-way). */
    @Test
    public void mqttServerSideRpc() throws Exception {
        String tok = newToken("rpc");
        Device d = device("mqtt-rpc", tok);
        MqttAsyncClient c = mqtt(tok);
        BlockingQueue<String[]> oneway = new LinkedBlockingQueue<>();
        c.subscribe("v1/devices/me/rpc/request/+", 1, (topic, m) -> {
            JsonNode req = JacksonUtil.toJsonNode(new String(m.getPayload(), StandardCharsets.UTF_8));
            String id = topic.substring(topic.lastIndexOf('/') + 1);
            if ("getState".equals(req.get("method").asText())) {
                String reply = "{\"state\":\"ok\",\"echo\":" + req.get("params").get("n").asInt() + "}";
                c.publish("v1/devices/me/rpc/response/" + id, reply.getBytes(StandardCharsets.UTF_8), 1, false);
            } else {
                oneway.add(new String[]{topic, req.toString()});
            }
        }).waitForCompletion(TimeUnit.SECONDS.toMillis(WAIT_S));

        ResultActions twoway = send(HttpMethod.POST, "/api/rpc/twoway/" + d.getUuidId(),
                "{\"method\":\"getState\",\"params\":{\"n\":42},\"timeout\":10000}", token, null);
        MvcResult res = twoway.andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        JsonNode reply = JacksonUtil.toJsonNode(res.getResponse().getContentAsString());
        assertThat(reply.get("state").asText()).isEqualTo("ok");
        assertThat(reply.get("echo").asInt()).isEqualTo(42);

        assertThat(send(HttpMethod.POST, "/api/rpc/oneway/" + d.getUuidId(),
                "{\"method\":\"setLed\",\"params\":{\"on\":true}}", token, null).andReturn().getResponse().getStatus()).isEqualTo(200);
        String[] got = oneway.poll(WAIT_S, TimeUnit.SECONDS);
        assertThat(got).as("one-way RPC delivered").isNotNull();
        assertThat(JacksonUtil.toJsonNode(got[1]).get("params").get("on").asBoolean()).isTrue();

        // connected, but it never replies (docs/DEVICE_API.md section 5)
        String unanswered = "{\"method\":\"ignored\",\"params\":{},\"timeout\":500}";
        assertThat(send(HttpMethod.POST, "/api/rpc/twoway/" + d.getUuidId(), unanswered, token, null)
                .andReturn().getResponse().getStatus()).as("/api/rpc, no reply").isEqualTo(504);
        assertThat(send(HttpMethod.POST, "/api/plugins/rpc/twoway/" + d.getUuidId(), unanswered, token, null)
                .andReturn().getResponse().getStatus()).as("/api/plugins/rpc, no reply").isEqualTo(408);
    }

    /** L235: bad, missing, hash-as-token and revoked tokens are refused; revoking closes open sessions. */
    @Test
    public void mqttAuthenticationGoodBadAndRevokedTokens() throws Exception {
        String tok = newToken("auth");
        Device d = device("mqtt-auth", tok);

        assertThatThrownBy(() -> mqtt("no-such-token-" + tag)).satisfies(t -> assertThat(connectReasonCode(t)).as("not authorized").isEqualTo(5));
        // CE treats a CONNECT without user name as client-id (MQTT basic) credentials: identifier rejected
        assertThatThrownBy(() -> mqtt(null)).satisfies(t -> assertThat(connectReasonCode(t)).as("identifier rejected").isEqualTo(2));
        assertThatThrownBy(() -> mqtt(DeviceAccessTokens.hash(tok))).as("the stored hash is not a token")
                .satisfies(t -> assertThat(connectReasonCode(t)).isEqualTo(5));

        MqttAsyncClient open = mqtt(tok);
        publish(open, "v1/devices/me/telemetry", "{\"beforeRevoke\":1}");

        String next = newToken("auth2");
        assertThat(replaceToken(d, next)).isEqualTo(200);
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> assertThat(open.isConnected()).as("session closed on revoke").isFalse());

        assertThatThrownBy(() -> mqtt(tok)).as("revoked token").satisfies(t -> assertThat(connectReasonCode(t)).isEqualTo(5));
        MqttAsyncClient fresh = mqtt(next);
        publish(fresh, "v1/devices/me/telemetry", "{\"afterRevoke\":2}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> assertThat(latest(timeseries(d, "afterRevoke"), "afterRevoke")).isEqualTo("2"));

        // a deleted device's token stops working too
        doDelete("/api/device/" + d.getUuidId()).andReturn();
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> assertThat(fresh.isConnected()).isFalse());
        assertThatThrownBy(() -> mqtt(next)).satisfies(t -> assertThat(connectReasonCode(t)).isEqualTo(5));
    }

    // ---- HTTP -------------------------------------------------------------------------------------------------

    /** L239, L240: HTTP telemetry and attributes with the hashed token; attribute read; error answers. */
    @Test
    public void httpTelemetryAttributesAndErrors() throws Exception {
        String tok = newToken("http");
        Device d = device("http-ts", tok);

        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/telemetry", "{\"temperature\":19.25,\"co2\":612}")).isEqualTo(200);
        long ts = System.currentTimeMillis() - 5_000;
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/telemetry", "[{\"ts\":" + ts + ",\"values\":{\"co2\":600}}]")).isEqualTo(200);
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/attributes", "{\"firmware\":\"2.1.0\"}")).isEqualTo(200);
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> {
            JsonNode t = timeseries(d, "temperature,co2");
            assertThat(latest(t, "temperature")).isEqualTo("19.25");
            assertThat(latest(t, "co2")).isEqualTo("612");
            assertThat(attr(clientAttributes(d), "firmware")).isEqualTo("2.1.0");
        });
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM ts_kv WHERE entity_id = ?", Integer.class, d.getUuidId())).isEqualTo(3);

        saveShared(d, "{\"interval\":10}");
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> {
            MvcResult r = send(HttpMethod.GET, "/api/v1/" + tok + "/attributes?clientKeys=firmware&sharedKeys=interval", null, null, null).andReturn();
            assertThat(r.getResponse().getStatus()).isEqualTo(200);
            JsonNode a = JacksonUtil.toJsonNode(r.getResponse().getContentAsString());
            assertThat(a.get("client").get("firmware").asText()).isEqualTo("2.1.0");
            assertThat(a.get("shared").get("interval").asInt()).isEqualTo(10);
        });

        // errors
        assertThat(http(HttpMethod.POST, "/api/v1/no-such-token-" + tag + "/telemetry", "{\"x\":1}")).isEqualTo(401);
        assertThat(http(HttpMethod.POST, "/api/v1/" + DeviceAccessTokens.hash(tok) + "/telemetry", "{\"x\":1}")).as("hash as token").isEqualTo(401);
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/telemetry", "{\"x\":")).as("malformed JSON").isEqualTo(400);
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/telemetry", "42")).as("not an object").isEqualTo(400);
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/attributes", "[1,2]")).as("attributes must be an object").isEqualTo(400);
    }

    /** L239: a revoked (replaced) or deleted device's token gets 401 at once (cache evicted). */
    @Test
    public void httpRevokedTokenIsRefused() throws Exception {
        String tok = newToken("hrev");
        Device d = device("http-rev", tok);
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/telemetry", "{\"a\":1}")).isEqualTo(200);
        String next = newToken("hrev2");
        assertThat(replaceToken(d, next)).isEqualTo(200);
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/telemetry", "{\"a\":2}")).isEqualTo(401);
        assertThat(http(HttpMethod.POST, "/api/v1/" + next + "/telemetry", "{\"a\":3}")).isEqualTo(200);
        doDelete("/api/device/" + d.getUuidId()).andReturn();
        assertThat(http(HttpMethod.POST, "/api/v1/" + next + "/telemetry", "{\"a\":4}")).isEqualTo(401);
    }

    /** RPC over HTTP (long poll + reply), as the CE transport provides it. */
    @Test
    public void httpServerSideRpcByLongPoll() throws Exception {
        String tok = newToken("hrpc");
        Device d = device("http-rpc", tok);
        Future<MvcResult> poll = pool.submit(() -> send(HttpMethod.GET, "/api/v1/" + tok + "/rpc?timeout=14000", null, null, null).andReturn());
        Thread.sleep(1500); // let the long poll register its session
        Future<MvcResult> rpc = pool.submit(() -> send(HttpMethod.POST, "/api/rpc/twoway/" + d.getUuidId(),
                "{\"method\":\"readMeter\",\"params\":{},\"timeout\":10000}", token, null).andReturn());

        MvcResult polled = poll.get(WAIT_S, TimeUnit.SECONDS);
        assertThat(polled.getResponse().getStatus()).isEqualTo(200);
        JsonNode req = JacksonUtil.toJsonNode(polled.getResponse().getContentAsString());
        assertThat(req.get("method").asText()).isEqualTo("readMeter");
        int id = req.get("id").asInt();
        assertThat(http(HttpMethod.POST, "/api/v1/" + tok + "/rpc/" + id, "{\"kwh\":123.4}")).isEqualTo(200);

        MvcResult done = rpc.get(WAIT_S, TimeUnit.SECONDS);
        assertThat(done.getResponse().getStatus()).isEqualTo(200);
        assertThat(JacksonUtil.toJsonNode(done.getResponse().getContentAsString()).get("kwh").asDouble()).isEqualTo(123.4);
    }

    // ---- provisioning ---------------------------------------------------------------------------------------

    /** D8, L252: provisioning by profile key/secret over the device transports returns a working plaintext token. */
    @Test
    public void provisioningOverHttpAndMqtt() throws Exception {
        DeviceProfile profile = createDeviceProfile("prov-" + tag);
        profile.setProvisionType(DeviceProfileProvisionType.ALLOW_CREATE_NEW_DEVICES);
        profile.setProvisionDeviceKey("pk-" + tag);
        profile.getProfileData().setProvisionConfiguration(new AllowCreateNewDevicesDeviceProfileProvisionConfiguration("ps-" + tag));
        doPost("/api/deviceProfile", profile, DeviceProfile.class);
        String req = "{\"deviceName\":\"%s\",\"provisionDeviceKey\":\"pk-" + tag + "\",\"provisionDeviceSecret\":\"%s\"}";

        // HTTP
        MvcResult r = send(HttpMethod.POST, "/api/v1/provision", String.format(req, "prov-http-" + tag, "ps-" + tag), null, null).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode j = JacksonUtil.toJsonNode(r.getResponse().getContentAsString());
        assertThat(j.get("status").asText()).isEqualTo("SUCCESS");
        assertThat(j.get("credentialsType").asText()).isEqualTo("ACCESS_TOKEN");
        String httpToken = j.get("credentialsValue").asText();
        assertThat(httpToken).doesNotStartWith("h1$").hasSize(DeviceAccessTokens.GENERATED_LENGTH);
        assertThat(http(HttpMethod.POST, "/api/v1/" + httpToken + "/telemetry", "{\"provisioned\":1}")).isEqualTo(200);
        MvcResult wrong = send(HttpMethod.POST, "/api/v1/provision", String.format(req, "prov-bad-" + tag, "wrong-secret"), null, null).andReturn();
        assertThat(JacksonUtil.toJsonNode(wrong.getResponse().getContentAsString()).get("status").asText()).isEqualTo("NOT_FOUND");

        // MQTT: user name "provision", request on /provision/request, answer on /provision/response
        MqttAsyncClient p = mqtt("provision");
        BlockingQueue<String[]> resp = subscribe(p, "/provision/response");
        publish(p, "/provision/request", String.format(req, "prov-mqtt-" + tag, "ps-" + tag));
        String[] got = resp.poll(WAIT_S, TimeUnit.SECONDS);
        assertThat(got).as("provision response").isNotNull();
        JsonNode m = JacksonUtil.toJsonNode(got[1]);
        assertThat(m.get("status").asText()).isEqualTo("SUCCESS");
        String mqttToken = m.get("credentialsValue").asText();
        MqttAsyncClient dev = mqtt(mqttToken);
        publish(dev, "v1/devices/me/telemetry", "{\"provisioned\":2}");
        Device created = doGet("/api/tenant/devices?deviceName=prov-mqtt-" + tag, Device.class);
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> assertThat(latest(timeseries(created, "provisioned"), "provisioned")).isEqualTo("2"));
        assertThat(jdbcTemplate.queryForObject("SELECT credentials_id FROM device_credentials WHERE device_id = ?", String.class, created.getUuidId()))
                .isEqualTo(DeviceAccessTokens.hash(mqttToken));
    }

    // ---- back-pressure ----------------------------------------------------------------------------------------

    /** §6: queue full → HTTP 429 + Retry-After, MQTT reads paused (no PUBACK, nothing lost); resumes with hysteresis. */
    @Test
    public void backPressurePausesMqttAndAnswers429() throws Exception {
        String httpTok = newToken("bp-http");
        Device hd = device("bp-http", httpTok);
        String mqttTok = newToken("bp-mqtt");
        Device md = device("bp-mqtt", mqttTok);
        MqttAsyncClient c = mqtt(mqttTok);
        publish(c, "v1/devices/me/telemetry", "{\"seq\":0}");
        long pausesBefore = gate.getMqttPauses();
        long rejectedBefore = gate.getHttpRejected();

        fillBacklog(gate.getCapacity());
        assertThat(gate.isFull()).isTrue();

        // HTTP: 429 with Retry-After, before the token is even looked up
        MvcResult r = send(HttpMethod.POST, "/api/v1/" + httpTok + "/telemetry", "{\"seq\":1}", null, null).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(429);
        assertThat(r.getResponse().getHeader("Retry-After")).isEqualTo("3");
        assertThat(r.getResponse().getContentAsString()).contains("INGEST_QUEUE_FULL");
        assertThat(http(HttpMethod.POST, "/api/v1/no-such-token/telemetry", "{\"seq\":1}")).isEqualTo(429);
        assertThat(gate.getHttpRejected()).isEqualTo(rejectedBefore + 2);
        // reads still work
        assertThat(http(HttpMethod.GET, "/api/v1/" + httpTok + "/attributes", null)).isEqualTo(200);

        // MQTT: the PUBLISH is read, held, and not acknowledged; the socket stops reading
        long future = System.currentTimeMillis() + 10_000;
        IMqttDeliveryToken held = c.publish("v1/devices/me/telemetry", ("{\"ts\":" + future + ",\"values\":{\"seq\":1}}").getBytes(StandardCharsets.UTF_8), 1, false);
        IMqttDeliveryToken held2 = c.publish("v1/devices/me/telemetry", ("{\"ts\":" + (future + 1) + ",\"values\":{\"seq\":2}}").getBytes(StandardCharsets.UTF_8), 1, false);
        await().atMost(WAIT_S, TimeUnit.SECONDS).until(() -> gate.getMqttPauses() > pausesBefore);
        Thread.sleep(1500);
        assertThat(held.isComplete()).as("no PUBACK while full").isFalse();
        assertThat(held2.isComplete()).isFalse();
        assertThat(c.isConnected()).isTrue();

        // (the hysteresis between the resume mark and capacity is covered by IngestGateTest)

        // drained: MQTT resumes by itself and the held messages are acknowledged and stored; HTTP accepted again
        drainBacklog();
        held.waitForCompletion(TimeUnit.SECONDS.toMillis(WAIT_S));
        held2.waitForCompletion(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertThat(http(HttpMethod.POST, "/api/v1/" + httpTok + "/telemetry", "{\"seq\":3}")).isEqualTo(200);
        await().atMost(WAIT_S, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(latest(timeseries(md, "seq"), "seq")).isEqualTo("2");
            assertThat(latest(timeseries(hd, "seq"), "seq")).isEqualTo("3");
        });
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM ts_kv WHERE entity_id = ?", Integer.class, md.getUuidId()))
                .as("nothing lost over MQTT").isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM ts_kv WHERE entity_id = ?", Integer.class, hd.getUuidId()))
                .as("the rejected HTTP uploads were not stored").isEqualTo(1);
    }

}
