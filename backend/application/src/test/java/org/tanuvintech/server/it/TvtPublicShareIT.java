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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.tanuvintech.server.publicshare.PublicAccessGuard;
import org.tanuvintech.server.ws.TvtWsLimits;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.Device;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Public dashboard share (F5; ARCHITECTURE.md §9; designed, LEDGER unk_edb4f1ce): a dashboard and its device are
 * assigned to the tenant's public customer and viewed with an anonymous public session, which must be read-only,
 * rate-limited on its own, and unable to reach anything that is not public or belongs to another tenant.
 */
@TestPropertySource(properties = {
        "tvt.public.rate-per-ip=15:60",
        "tvt.public.rate-per-tenant=1000:60",
        "tvt.public.login-rate-per-ip=4:60",
        "tvt.ws.max-sessions-per-public-customer=2"
})
public class TvtPublicShareIT extends TvtIntegrationTestBase {

    private static final Set<Integer> DENIED = Set.of(403, 404);
    private static final String KEY = "pubTemp";

    @Autowired
    private PublicAccessGuard publicGuard;
    @Autowired
    private TvtWsLimits wsLimits;

    private Dashboard publicDashboard;
    private Dashboard privateDashboard;
    private Device publicDevice;
    private Device privateDevice;
    private String publicId;
    private String adminToken;
    private String alarmId;
    private final List<TvtWsClient> clients = new ArrayList<>();

    @Before
    public void setUpShare() throws Exception {
        publicGuard.reset();
        wsLimits.reset();
        loginTenantAdmin();
        adminToken = token;
        String tag = String.valueOf(System.nanoTime());

        publicDevice = doPost("/api/device", device("PUBLIC-DEVICE-" + tag), Device.class);
        privateDevice = doPost("/api/device", device("PRIVATE-DEVICE-" + tag), Device.class);
        for (Device d : List.of(publicDevice, privateDevice)) {
            send(HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + d.getId().getId() + "/timeseries/ANY",
                    JacksonUtil.newObjectNode().put(KEY, 17), adminToken, null).andExpect(status().isOk());
            send(HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + d.getId().getId() + "/attributes/SERVER_SCOPE",
                    JacksonUtil.newObjectNode().put("setpoint", 5), adminToken, null).andExpect(status().isOk());
        }
        ObjectNode alarm = JacksonUtil.newObjectNode();
        alarm.set("originator", JacksonUtil.valueToTree(publicDevice.getId()));
        alarm.put("type", "PUBLIC-ALARM-" + tag).put("severity", "MINOR");
        alarmId = doPost("/api/alarm", alarm, JsonNode.class).get("id").get("id").asText();

        Dashboard pub = new Dashboard();
        pub.setTitle("PUBLIC-DASH-" + tag);
        publicDashboard = doPost("/api/dashboard", pub, Dashboard.class);
        Dashboard priv = new Dashboard();
        priv.setTitle("PRIVATE-DASH-" + tag);
        privateDashboard = doPost("/api/dashboard", priv, Dashboard.class);

        JsonNode shared = doPost("/api/customer/public/dashboard/" + publicDashboard.getId().getId(), JsonNode.class);
        publicId = publicCustomerId(shared);
        doPost("/api/customer/public/device/" + publicDevice.getId().getId(), Device.class);
    }

    @After
    public void closeClients() throws Exception {
        for (TvtWsClient c : clients) {
            c.closeBlocking();
        }
        clients.clear();
        wsLimits.reset();
    }

    private static Device device(String name) {
        Device d = new Device();
        d.setName(name);
        d.setType("default");
        return d;
    }

    private static String publicCustomerId(JsonNode dashboard) {
        for (JsonNode c : dashboard.path("assignedCustomers")) {
            if (c.path("public").asBoolean()) {
                return c.path("customerId").path("id").asText();
            }
        }
        throw new AssertionError("dashboard has no public customer: " + dashboard);
    }

    private String publicLogin(String publicId, String fromIp) throws Exception {
        JsonNode r = body(send(HttpMethod.POST, "/api/auth/login/public",
                JacksonUtil.newObjectNode().put("publicId", publicId), null, fromIp).andExpect(status().isOk()));
        return r.get("token").asText();
    }

    private MockHttpServletResponse call(HttpMethod m, String url, Object body, String bearer, String ip) throws Exception {
        return send(m, url, body, bearer, ip).andReturn().getResponse();
    }

    @Test
    public void anonymousViewerReadsThePublicDashboardAndDevice() throws Exception {
        String pt = publicLogin(publicId, "10.1.0.1");
        assertThat(call(HttpMethod.GET, "/api/dashboard/" + publicDashboard.getId().getId(), null, pt, "10.1.0.1").getStatus()).isEqualTo(200);
        MockHttpServletResponse ts = call(HttpMethod.GET, "/api/plugins/telemetry/DEVICE/" + publicDevice.getId().getId()
                + "/values/timeseries?keys=" + KEY, null, pt, "10.1.0.1");
        assertThat(ts.getStatus()).isEqualTo(200);
        assertThat(ts.getContentAsString()).contains("17");

        ObjectNode q = JacksonUtil.newObjectNode();
        q.set("entityFilter", TvtWsClient.entityType("DEVICE"));
        q.putObject("pageLink").put("page", 0).put("pageSize", 100);
        q.putArray("entityFields").addObject().put("type", "ENTITY_FIELD").put("key", "name");
        MockHttpServletResponse found = call(HttpMethod.POST, "/api/entitiesQuery/find", q, pt, "10.1.0.1");
        assertThat(found.getStatus()).isEqualTo(200);
        assertThat(found.getContentAsString()).contains(publicDevice.getName()).doesNotContain(privateDevice.getName());
    }

    @Test
    public void publicSessionIsReadOnly() throws Exception {
        String pt = publicLogin(publicId, "10.1.0.2");
        String d = publicDevice.getId().getId().toString();
        List<String> failures = new ArrayList<>();
        record W(String name, HttpMethod m, String url, Object body) {
        }
        ObjectNode renamed = (ObjectNode) JacksonUtil.valueToTree(publicDashboard);
        renamed.put("title", "PWNED");
        ObjectNode renamedDevice = (ObjectNode) JacksonUtil.valueToTree(publicDevice);
        renamedDevice.put("name", "PWNED-DEVICE");
        List<W> writes = List.of(
                new W("telemetry", HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + d + "/timeseries/ANY", JacksonUtil.newObjectNode().put(KEY, 99)),
                new W("server attributes", HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + d + "/attributes/SERVER_SCOPE", JacksonUtil.newObjectNode().put("setpoint", 99)),
                new W("shared attributes", HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + d + "/SHARED_SCOPE", JacksonUtil.newObjectNode().put("setpoint", 99)),
                new W("delete attributes", HttpMethod.DELETE, "/api/plugins/telemetry/DEVICE/" + d + "/SERVER_SCOPE?keys=setpoint", null),
                new W("one-way RPC", HttpMethod.POST, "/api/rpc/oneway/" + d, JacksonUtil.newObjectNode().put("method", "reboot").set("params", JacksonUtil.newObjectNode())),
                new W("two-way RPC", HttpMethod.POST, "/api/plugins/rpc/twoway/" + d, JacksonUtil.newObjectNode().put("method", "reboot").set("params", JacksonUtil.newObjectNode())),
                new W("alarm ack", HttpMethod.POST, "/api/alarm/" + alarmId + "/ack", null),
                new W("alarm clear", HttpMethod.POST, "/api/alarm/" + alarmId + "/clear", null),
                new W("save dashboard", HttpMethod.POST, "/api/dashboard", renamed),
                new W("save device", HttpMethod.POST, "/api/device", renamedDevice),
                new W("delete device", HttpMethod.DELETE, "/api/device/" + d, null),
                new W("user settings", HttpMethod.PUT, "/api/user/settings", JacksonUtil.newObjectNode().put("x", 1))
        );
        for (W w : writes) {
            MockHttpServletResponse r = call(w.m(), w.url(), w.body(), pt, "10.1.0.2");
            if (r.getStatus() != 403) {
                failures.add(w.name() + " -> " + r.getStatus() + " " + r.getContentAsString());
            } else if (!r.getContentAsString().contains("read-only")) {
                failures.add(w.name() + " -> 403 without the read-only message: " + r.getContentAsString());
            }
        }
        assertThat(failures).as("public writes").isEmpty();

        // nothing changed
        assertThat(doGet("/api/dashboard/" + publicDashboard.getId().getId(), Dashboard.class).getTitle()).isEqualTo(publicDashboard.getTitle());
        assertThat(doGet("/api/device/" + d, Device.class).getName()).isEqualTo(publicDevice.getName());
        String ts = call(HttpMethod.GET, "/api/plugins/telemetry/DEVICE/" + d + "/values/timeseries?keys=" + KEY, null, adminToken, null).getContentAsString();
        assertThat(ts).contains("17").doesNotContain("99");
        JsonNode alarm = doGet("/api/alarm/info/" + alarmId, JsonNode.class);
        assertThat(alarm.path("acknowledged").asBoolean()).isFalse();
        assertThat(alarm.path("cleared").asBoolean()).isFalse();
    }

    @Test
    public void publicSessionCannotReachPrivateOrOtherTenantEntities() throws Exception {
        String pt = publicLogin(publicId, "10.1.0.3");
        assertThat(call(HttpMethod.GET, "/api/dashboard/" + privateDashboard.getId().getId(), null, pt, "10.1.0.3").getStatus()).isIn(DENIED);
        assertThat(call(HttpMethod.GET, "/api/device/" + privateDevice.getId().getId(), null, pt, "10.1.0.3").getStatus()).isIn(DENIED);
        MockHttpServletResponse ts = call(HttpMethod.GET, "/api/plugins/telemetry/DEVICE/" + privateDevice.getId().getId()
                + "/values/timeseries?keys=" + KEY, null, pt, "10.1.0.3");
        assertThat(ts.getStatus()).isIn(DENIED);
        assertThat(ts.getContentAsString()).doesNotContain("17");
        assertThat(call(HttpMethod.GET, "/api/tenant/devices?pageSize=10&page=0", null, pt, "10.1.0.3").getStatus()).isIn(DENIED);
        assertThat(call(HttpMethod.GET, "/api/users?pageSize=10&page=0", null, pt, "10.1.0.3").getStatus()).isIn(DENIED);

        // another tenant's public dashboard
        loginDifferentTenant();
        Dashboard other = new Dashboard();
        other.setTitle("OTHER-TENANT-PUBLIC");
        other = doPost("/api/dashboard", other, Dashboard.class);
        JsonNode otherShared = doPost("/api/customer/public/dashboard/" + other.getId().getId(), JsonNode.class);
        String otherPublicId = publicCustomerId(otherShared);
        assertThat(otherPublicId).isNotEqualTo(publicId);
        assertThat(call(HttpMethod.GET, "/api/dashboard/" + other.getId().getId(), null, pt, "10.1.0.3").getStatus()).isIn(DENIED);

        String otherPt = publicLogin(otherPublicId, "10.1.0.4");
        assertThat(call(HttpMethod.GET, "/api/dashboard/" + publicDashboard.getId().getId(), null, otherPt, "10.1.0.4").getStatus()).isIn(DENIED);
        assertThat(call(HttpMethod.GET, "/api/device/" + publicDevice.getId().getId(), null, otherPt, "10.1.0.4").getStatus()).isIn(DENIED);

        // a non-public customer id is not a public id
        assertThat(call(HttpMethod.POST, "/api/auth/login/public", JacksonUtil.newObjectNode().put("publicId", customerId.getId().toString()),
                null, "10.1.0.5").getStatus()).isEqualTo(401);
    }

    @Test
    public void publicRequestsHaveTheirOwnRateLimit() throws Exception {
        String pt = publicLogin(publicId, "10.2.0.1");
        String url = "/api/dashboard/" + publicDashboard.getId().getId();
        int ok = 0;
        MockHttpServletResponse limited = null;
        for (int i = 0; i < 30 && limited == null; i++) {
            MockHttpServletResponse r = call(HttpMethod.GET, url, null, pt, "10.2.0.1");
            if (r.getStatus() == 429) {
                limited = r;
            } else {
                assertThat(r.getStatus()).isEqualTo(200);
                ok++;
            }
        }
        assertThat(limited).as("429 after the per-address budget").isNotNull();
        assertThat(ok).isEqualTo(15);
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
        assertThat(limited.getContentAsString()).contains("\"errorCode\":33");

        // another address keeps its own budget; signed-in users are not affected
        assertThat(call(HttpMethod.GET, url, null, pt, "10.2.0.2").getStatus()).isEqualTo(200);
        for (int i = 0; i < 20; i++) {
            assertThat(call(HttpMethod.GET, url, null, adminToken, "10.2.0.1").getStatus()).isEqualTo(200);
        }
    }

    @Test
    public void publicLoginHasItsOwnRateLimit() throws Exception {
        for (int i = 0; i < 4; i++) {
            publicLogin(publicId, "10.3.0.1");
        }
        MockHttpServletResponse r = call(HttpMethod.POST, "/api/auth/login/public", JacksonUtil.newObjectNode().put("publicId", publicId),
                null, "10.3.0.1");
        assertThat(r.getStatus()).isEqualTo(429);
        publicLogin(publicId, "10.3.0.2");
    }

    @Test
    public void publicWebSocketIsScopedAndLimited() throws Exception {
        String pt = publicLogin(publicId, "10.4.0.1");
        TvtWsClient ws = TvtWsClient.openAuthenticated(wsPort, pt,
                TvtWsClient.latestCmd(1, TvtWsClient.singleEntity(publicDevice.getId()), KEY),
                TvtWsClient.latestCmd(2, TvtWsClient.singleEntity(privateDevice.getId()), KEY));
        clients.add(ws);
        JsonNode okReply = ws.awaitCmd(1, 10_000);
        assertThat(TvtWsClient.err(okReply)).isZero();
        assertThat(okReply.toString()).contains("17");
        assertThat(TvtWsClient.err(ws.awaitCmd(2, 10_000))).isEqualTo(3);

        // all anonymous viewers of the tenant share one public-customer session budget (2 here)
        TvtWsClient second = TvtWsClient.openAuthenticated(wsPort, publicLogin(publicId, "10.4.0.2"),
                TvtWsClient.latestCmd(1, TvtWsClient.singleEntity(publicDevice.getId()), KEY));
        clients.add(second);
        assertThat(TvtWsClient.err(second.awaitCmd(1, 10_000))).isZero();
        TvtWsClient third = TvtWsClient.openAuthenticated(wsPort, publicLogin(publicId, "10.4.0.3"));
        clients.add(third);
        assertThat(TvtWsClient.err(third.await(f -> f.has("errorCode"), 10_000))).isEqualTo(4);
        assertThat(third.awaitClose(10_000)).isEqualTo(1008);

        // a signed-in user's sessions are counted separately
        TvtWsClient admin = TvtWsClient.openAuthenticated(wsPort, adminToken,
                TvtWsClient.latestCmd(1, TvtWsClient.singleEntity(privateDevice.getId()), KEY));
        clients.add(admin);
        assertThat(TvtWsClient.err(admin.awaitCmd(1, 10_000))).isZero();
    }

}
