// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.security.model.JwtPair;
import org.thingsboard.server.dao.notification.NotificationSettingsService;
import org.thingsboard.server.service.security.auth.jwt.RefreshTokenRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Regression tests for docs/VERIFICATION.md V4, V8, V10 and V11. The refresh grace period keeps its default (10 s). */
@TestPropertySource(properties = {
        "server.ws.auth_timeout_ms=1500",
        "server.rest.server_side_rpc.min_timeout=500"
})
public class TvtVerificationFixesIT extends TvtIntegrationTestBase {

    /** The real service: CE's test profile replaces the default one with a stub that creates nothing. */
    @Autowired
    @Qualifier("defaultNotificationSettingsService")
    private NotificationSettingsService notificationSettings;

    private int refreshStatus(String refreshToken) throws Exception {
        return send(HttpMethod.POST, "/api/auth/token", new RefreshTokenRequest(refreshToken), null, null)
                .andReturn().getResponse().getStatus();
    }

    private JwtPair loginPair() throws Exception {
        return JacksonUtil.treeToValue(body(loginFrom(null, TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD).andExpect(status().isOk())), JwtPair.class);
    }

    /** V4: within the grace period a used refresh token is refused, but the session goes on. */
    @Test
    public void replayedRefreshTokenIsRefusedWithinTheGracePeriod() throws Exception {
        JwtPair first = loginPair();
        JwtPair second = JacksonUtil.treeToValue(body(send(HttpMethod.POST, "/api/auth/token",
                new RefreshTokenRequest(first.getRefreshToken()), null, null).andExpect(status().isOk())), JwtPair.class);

        JsonNode refused = body(send(HttpMethod.POST, "/api/auth/token", new RefreshTokenRequest(first.getRefreshToken()), null, null)
                .andExpect(status().isUnauthorized()));
        assertThat(refused.get("message").asText()).contains("already used");
        assertThat(refused.has("token")).isFalse();

        send(HttpMethod.GET, "/api/auth/user", null, second.getToken(), null).andExpect(status().isOk());
        assertThat(refreshStatus(second.getRefreshToken())).as("the session was not revoked").isEqualTo(200);
    }

    /** V4: two tabs that send the same refresh token at the same moment get one new pair between them. */
    @Test
    public void simultaneousRefreshesIssueOnePair() throws Exception {
        JwtPair pair = loginPair();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                calls.add(() -> refreshStatus(pair.getRefreshToken()));
            }
            List<Integer> answers = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(calls)) {
                answers.add(f.get());
            }
            assertThat(answers).containsExactlyInAnyOrder(200, 401, 401, 401);
        } finally {
            pool.shutdownNow();
        }
    }

    /** V8: the system information names this product. */
    @Test
    public void systemInfoDoesNotNameTheUpstreamProduct() throws Exception {
        loginTenantAdmin();
        JsonNode info = doGet("/api/system/info", JsonNode.class);
        assertThat(info.path("name").asText()).isEqualTo("Tanuvintech Server");
        assertThat(info.toString().toLowerCase()).doesNotContain("thingsboard");
    }

    /** V8: Edge is out of scope (D-list), so a new tenant gets no Edge notification rules, templates or texts. */
    @Test
    public void newTenantsGetNoEdgeNotificationRules() throws Exception {
        notificationSettings.createDefaultNotificationConfigs(tenantId);
        notificationSettings.updateDefaultNotificationConfigs(tenantId);
        loginTenantAdmin();
        for (String kind : List.of("rules", "templates")) {
            JsonNode page = doGet("/api/notification/" + kind + "?pageSize=100&page=0", JsonNode.class);
            assertThat(page.path("data").size()).as(kind).isPositive();
            assertThat(page.toString()).as(kind).doesNotContain("EDGE_CONNECTION").doesNotContain("EDGE_COMMUNICATION_FAILURE")
                    .doesNotContain("TB and Edge");
        }
    }

    /** V10: the status codes of docs/DEVICE_API.md section 5 for an offline device (no reply: TvtDeviceApiIT). */
    @Test
    public void twoWayRpcToAnOfflineDevice() throws Exception {
        loginTenantAdmin();
        Device d = new Device();
        d.setName("offline-" + System.nanoTime());
        d.setType("default");
        d = doPost("/api/device", d, Device.class);
        ObjectNode rpc = JacksonUtil.newObjectNode().put("method", "getState").put("timeout", 500);
        rpc.putObject("params");
        assertThat(send(HttpMethod.POST, "/api/rpc/twoway/" + d.getUuidId(), rpc, token, null).andReturn().getResponse().getStatus())
                .as("/api/rpc").isEqualTo(504);
        assertThat(send(HttpMethod.POST, "/api/plugins/rpc/twoway/" + d.getUuidId(), rpc, token, null).andReturn().getResponse().getStatus())
                .as("/api/plugins/rpc (older path)").isEqualTo(409);
    }

    /** V11: a socket that never signs in is closed, also when nothing else happens on the server. */
    @Test
    public void silentWebSocketIsClosedAfterTheAuthTimeout() throws Exception {
        loginTenantAdmin();
        TvtWsClient silent = TvtWsClient.open(wsPort, "/api/ws");
        TvtWsClient signedIn = TvtWsClient.openAuthenticated(wsPort, token);
        try {
            assertThat(silent.awaitClose(8_000)).isEqualTo(1008);
            assertThat(silent.closeReason()).contains("Authentication timeout");
            assertThat(signedIn.awaitClose(2_000)).as("a signed-in session stays open").isEqualTo(-1);
        } finally {
            silent.closeBlocking();
            signedIn.closeBlocking();
        }
    }

}
