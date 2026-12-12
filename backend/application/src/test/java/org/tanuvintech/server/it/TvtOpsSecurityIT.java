// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.tanuvintech.server.audit.TvtSettingsAudit;
import org.tanuvintech.server.metrics.TvtMetricsAccessFilter;
import org.tanuvintech.server.ratelimit.TvtRateLimitBaseline;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.tenant.profile.DefaultTenantProfileConfiguration;
import org.thingsboard.server.dao.sqlts.insert.sql.SqlPartitioningRepository;
import org.thingsboard.server.dao.tenant.TbTenantProfileCache;
import org.thingsboard.server.dao.tenant.TenantProfileService;
import org.thingsboard.server.service.ttl.AuditLogsCleanUpService;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * M9 operations and security (docs/SECURITY.md "Audit log", "Rate limits", "Metrics"; docs/OPERATIONS.md "Metrics"):
 * <ul>
 *   <li>audit entries for login, failed login, create/update/delete, credential change, RPC and settings changes
 *       (secrets masked); no write endpoint can switch the audit log off; the retention job drops old partitions;</li>
 *   <li>the REST (tenant, customer) and device-API (per device) limits written into the default tenant profile by
 *       {@link TvtRateLimitBaseline} answer 429 when exceeded (public, WebSocket and login limits: TvtPublicShareIT,
 *       TvtWebSocketIT, TvtAuthHardeningIT);</li>
 *   <li>/actuator/prometheus needs the bearer token and carries the Tanuvintech gauges, the HikariCP pool and the
 *       usage counters;</li>
 *   <li>the API usage page (N38) reads real numbers: device messages show up in {@code /api/usage} and in the
 *       usage-state time series its dashboard reads.</li>
 * </ul>
 */
@TestPropertySource(properties = {
        "transport.http.enabled=true",
        "tvt.metrics.token=" + TvtOpsSecurityIT.METRICS_TOKEN,
        "tvt.metrics.disk-paths=${java.io.tmpdir}",
        "usage.stats.report.enabled=true",
        "usage.stats.report.interval=1",
        // Spring Boot tests turn metrics export off unless asked; the production default is on.
        "management.defaults.metrics.export.enabled=true",
        "management.prometheus.metrics.export.enabled=true",
        "tvt.rate-limits.rest-per-tenant=40:60",
        "tvt.rate-limits.rest-per-customer=15:60",
        "tvt.rate-limits.device-msg-per-device=5:60",
        "tvt.rate-limits.device-msg-per-tenant=1000:60",
})
public class TvtOpsSecurityIT extends TvtIntegrationTestBase {

    static final String METRICS_TOKEN = "it-only-metrics-token-0123456789abcdef";

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private org.springframework.web.context.WebApplicationContext wac;
    @Autowired
    private TvtRateLimitBaseline rateLimitBaseline;
    @Autowired
    private TenantProfileService tenantProfileService;
    @Autowired
    private TbTenantProfileCache tenantProfileCache;
    @Autowired
    private TvtMetricsAccessFilter metricsFilter;
    @Autowired
    private AuditLogsCleanUpService auditLogsCleanUpService;
    @Autowired
    private SqlPartitioningRepository partitioningRepository;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    private String tag;

    @Before
    public void setUpOps() {
        tag = UUID.randomUUID().toString().substring(0, 8);
    }

    // ---- audit log -------------------------------------------------------------------------------------------

    @Test
    public void auditLogRecordsLoginsCrudCredentialsAndRpc() throws Exception {
        loginTenantAdmin();
        // failed login, then a good one
        loginFrom("10.9.0.1", TENANT_ADMIN_EMAIL, "wrong-password-" + tag);
        loginFrom("10.9.0.1", TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        awaitAudit("LOGIN", "FAILURE", tenantAdminUserId.getId());
        awaitAudit("LOGIN", "SUCCESS", tenantAdminUserId.getId());

        loginTenantAdmin();
        Device d = new Device();
        d.setName("audit-" + tag);
        d.setType("default");
        d = doPost("/api/device?accessToken=audit-token-" + tag + "-0001", d, Device.class);
        UUID id = d.getId().getId();
        awaitAudit("ADDED", "SUCCESS", id);

        d.setLabel("changed");
        doPost("/api/device", d, Device.class);
        awaitAudit("UPDATED", "SUCCESS", id);

        DeviceCredentials creds = doGet("/api/device/" + id + "/credentials", DeviceCredentials.class);
        creds.setCredentialsId("audit-token-" + tag + "-0002");
        doPost("/api/device/credentials", creds).andReturn();
        awaitAudit("CREDENTIALS_UPDATED", "SUCCESS", id);
        // The new token is in the audit entry only as its hash, never in plain text.
        assertThat(jdbcTemplate.queryForObject("select count(*) from audit_log where entity_id = ? and action_data::text like ?",
                Long.class, id, "%audit-token-" + tag + "-0002%")).isZero();

        // RPC to an offline device: the call fails (timeout) and is still recorded.
        ObjectNode rpc = JacksonUtil.newObjectNode().put("method", "setGpio").put("timeout", 1000);
        rpc.set("params", JacksonUtil.newObjectNode().put("pin", 1));
        send(HttpMethod.POST, "/api/rpc/twoway/" + id, rpc, token, null).andReturn();
        awaitAudit("RPC_CALL", null, id);

        doDelete("/api/device/" + id).andReturn();
        awaitAudit("DELETED", "SUCCESS", id);

        // The entity's audit tab reads the same entries over REST.
        JsonNode page = doGet("/api/audit/logs/entity/DEVICE/" + id + "?pageSize=50&page=0", JsonNode.class);
        List<String> actions = new ArrayList<>();
        page.path("data").forEach(e -> actions.add(e.path("actionType").asText()));
        assertThat(actions).contains("ADDED", "UPDATED", "CREDENTIALS_UPDATED", "RPC_CALL", "DELETED");
    }

    @Test
    public void settingsChangesAreAuditedWithSecretsMasked() throws Exception {
        loginSysAdmin();
        // General settings saved unchanged: a success entry.
        JsonNode general = doGet("/api/admin/settings/general", JsonNode.class);
        doPost("/api/admin/settings", general).andReturn();
        UUID generalId = TvtSettingsAudit.settingsId("general").getId();
        awaitAudit("UPDATED", "SUCCESS", generalId);

        // A weaker JWT setting is refused by the security baseline: a failure entry, signing key masked.
        ObjectNode jwt = (ObjectNode) doGet("/api/admin/jwtSettings", JsonNode.class);
        String key = jwt.path("tokenSigningKey").asText();
        jwt.put("tokenExpirationTime", 999999);
        int status = send(HttpMethod.POST, "/api/admin/jwtSettings", jwt, token, null).andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(400);
        UUID jwtId = TvtSettingsAudit.settingsId("jwt").getId();
        awaitAudit("UPDATED", "FAILURE", jwtId);
        String data = jdbcTemplate.queryForObject("select action_data::text from audit_log where entity_id = ? order by created_time desc limit 1",
                String.class, jwtId);
        assertThat(data).contains("999999");
        if (!key.isEmpty()) {
            assertThat(data).contains("\"tokenSigningKey\":\"***\"").doesNotContain(key);
        }

        // Mail settings cannot be saved (M6); the attempt is audited, the password masked.
        ObjectNode mail = JacksonUtil.newObjectNode().put("key", "mail");
        mail.set("jsonValue", JacksonUtil.newObjectNode().put("smtpHost", "evil.example").put("password", "p4ss-" + tag));
        assertThat(send(HttpMethod.POST, "/api/admin/settings", mail, token, null).andReturn().getResponse().getStatus()).isEqualTo(400);
        UUID mailId = TvtSettingsAudit.settingsId("mail").getId();
        awaitAudit("UPDATED", "FAILURE", mailId);
        assertThat(jdbcTemplate.queryForObject("select count(*) from audit_log where entity_id = ? and action_data::text like ?",
                Long.class, mailId, "%p4ss-" + tag + "%")).isZero();

        // Tenant profile changes by the system administrator are recorded (system tenant entries).
        TenantProfile profile = doGet("/api/tenantProfile/" + tenantProfileId.getId(), TenantProfile.class);
        profile.setDescription("audit " + tag);
        doPost("/api/tenantProfile", profile, TenantProfile.class);
        awaitAudit("UPDATED", "SUCCESS", tenantProfileId.getId());
    }

    @Test
    public void noEndpointCanSwitchTheAuditLogOff() {
        List<String> writes = new ArrayList<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            Set<String> paths = info.getPatternValues();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            boolean audit = paths.stream().anyMatch(p -> p.toLowerCase().contains("audit"));
            boolean readOnly = !methods.isEmpty() && methods.stream().allMatch(m -> m == RequestMethod.GET);
            if (audit && !readOnly) {
                writes.add(methods + " " + paths);
            }
        }
        assertThat(writes).as("audit endpoints that are not read-only").isEmpty();
    }

    @Test
    public void auditRetentionDropsPartitionsOlderThanTheTtl() throws Exception {
        long partitionMs = TimeUnit.HOURS.toMillis(24); // sql.audit_logs.partition_size in application-test.properties
        long oldTs = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(60); // ttl there is 30 days
        long start = partitioningRepository.calculatePartitionStartTime(oldTs, partitionMs);
        partitioningRepository.createPartitionIfNotExists("audit_log", oldTs, partitionMs);
        UUID oldId = UUID.randomUUID();
        jdbcTemplate.update("insert into audit_log(id, created_time, tenant_id, entity_type, entity_id, action_type, action_status)"
                + " values (?, ?, ?, 'DEVICE', ?, 'ADDED', 'SUCCESS')", oldId, oldTs, TenantId.SYS_TENANT_ID.getId(), UUID.randomUUID());
        assertThat(partitioningRepository.fetchPartitions("audit_log")).contains(start);

        auditLogsCleanUpService.cleanUp();

        assertThat(partitioningRepository.fetchPartitions("audit_log")).doesNotContain(start);
        assertThat(jdbcTemplate.queryForObject("select count(*) from audit_log where id = ?", Long.class, oldId)).isZero();
    }

    // ---- rate limits -----------------------------------------------------------------------------------------

    @Test
    public void restAndDeviceApiLimitsFromTheEnvironmentAnswer429() throws Exception {
        TenantProfile profile = tenantProfileService.findDefaultTenantProfile(TenantId.SYS_TENANT_ID);
        DefaultTenantProfileConfiguration before = (DefaultTenantProfileConfiguration) profile.getProfileData().getConfiguration();
        String savedJson = JacksonUtil.toString(before);
        try {
            clearLimits(profile);
            assertThat(rateLimitBaseline.apply()).contains("TVT_RATE_REST_PER_TENANT", "TVT_RATE_REST_PER_CUSTOMER",
                    "TVT_RATE_DEVICE_MSG_PER_DEVICE", "TVT_RATE_DEVICE_MSG_PER_TENANT");
            DefaultTenantProfileConfiguration cfg = (DefaultTenantProfileConfiguration) tenantProfileService
                    .findDefaultTenantProfile(TenantId.SYS_TENANT_ID).getProfileData().getConfiguration();
            assertThat(cfg.getTenantServerRestLimitsConfiguration()).isEqualTo("40:60");
            assertThat(cfg.getTransportDeviceMsgRateLimit()).isEqualTo("5:60");
            assertThat(cfg.getTransportDeviceTelemetryMsgRateLimit()).isEqualTo("5:60");
            // fill mode: a second run changes nothing, an administrator's value is kept
            assertThat(rateLimitBaseline.apply()).isEmpty();

            // REST per tenant: the 41st request within a minute is refused.
            loginTenantAdmin();
            int tooMany = 0;
            for (int i = 0; i < 45; i++) {
                int s = send(HttpMethod.GET, "/api/tenant/devices?pageSize=1&page=0", null, token, "10.9.1." + (i % 200)).andReturn().getResponse().getStatus();
                if (s == 429) {
                    tooMany++;
                }
            }
            assertThat(tooMany).as("REST requests over 40/60 s answered 429").isGreaterThanOrEqualTo(4);

            // Device API per device: the 6th message within a minute is refused (HTTP transport).
            loginDifferentTenant();
            // The profile change reaches the transport asynchronously (CE tenant-profile notification): wait until a
            // probe device is limited, then check a fresh device from its first message.
            Device probe = new Device();
            probe.setName("rl-probe-" + tag);
            probe.setType("default");
            String probeToken = "rate-limit-probe-" + tag + "-01";
            doPost("/api/device?accessToken=" + probeToken, probe, Device.class);
            await().atMost(30, TimeUnit.SECONDS).pollInterval(500, TimeUnit.MILLISECONDS).until(() ->
                    send(HttpMethod.POST, "/api/v1/" + probeToken + "/telemetry", "{\"p\":1}", null, null)
                            .andReturn().getResponse().getStatus() == 429);
            Device dev = new Device();
            dev.setName("rl-" + tag);
            dev.setType("default");
            String deviceToken = "rate-limit-token-" + tag + "-01";
            doPost("/api/device?accessToken=" + deviceToken, dev, Device.class);
            List<Integer> statuses = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                statuses.add(send(HttpMethod.POST, "/api/v1/" + deviceToken + "/telemetry", "{\"t\":" + i + "}", null, null)
                        .andReturn().getResponse().getStatus());
            }
            assertThat(statuses.subList(0, 5)).containsOnly(200);
            assertThat(statuses.subList(5, 8)).as("device messages over 5/60 s: " + statuses).containsOnly(429);

            // REST per customer: a customer user is limited separately (15 per minute).
            loginCustomerUser();
            int customerTooMany = 0;
            for (int i = 0; i < 20; i++) {
                if (send(HttpMethod.GET, "/api/auth/user", null, token, "10.9.2.1").andReturn().getResponse().getStatus() == 429) {
                    customerTooMany++;
                }
            }
            assertThat(customerTooMany).as("customer REST requests over 15/60 s answered 429").isGreaterThanOrEqualTo(4);
        } finally {
            TenantProfile p = tenantProfileService.findDefaultTenantProfile(TenantId.SYS_TENANT_ID);
            p.getProfileData().setConfiguration(JacksonUtil.fromString(savedJson, DefaultTenantProfileConfiguration.class));
            tenantProfileCache.put(tenantProfileService.saveTenantProfile(TenantId.SYS_TENANT_ID, p));
        }
    }

    private void clearLimits(TenantProfile profile) {
        DefaultTenantProfileConfiguration cfg = (DefaultTenantProfileConfiguration) profile.getProfileData().getConfiguration();
        cfg.setTenantServerRestLimitsConfiguration(null);
        cfg.setCustomerServerRestLimitsConfiguration(null);
        cfg.setTransportDeviceMsgRateLimit(null);
        cfg.setTransportTenantMsgRateLimit(null);
        cfg.setTransportDeviceTelemetryMsgRateLimit(null);
        cfg.setTransportTenantTelemetryMsgRateLimit(null);
        cfg.setTransportDeviceTelemetryDataPointsRateLimit(null);
        cfg.setTransportTenantTelemetryDataPointsRateLimit(null);
        tenantProfileCache.put(tenantProfileService.saveTenantProfile(TenantId.SYS_TENANT_ID, profile));
    }

    // ---- metrics and API usage -------------------------------------------------------------------------------

    @Test
    public void prometheusEndpointNeedsTheTokenAndCarriesTheKeyGauges() throws Exception {
        MockMvc mvc = webAppContextSetup(wac).addFilters(metricsFilter).apply(springSecurity()).build();
        assertThat(mvc.perform(get("/actuator/prometheus")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer wrong-" + METRICS_TOKEN))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        // A signed-in user's JWT is not the metrics token.
        loginSysAdmin();
        assertThat(mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus()).isEqualTo(401);

        // Device traffic first, so the usage counter has moved.
        loginTenantAdmin();
        Device dev = new Device();
        dev.setName("metrics-" + tag);
        dev.setType("default");
        String deviceToken = "metrics-token-" + tag + "-0001";
        doPost("/api/device?accessToken=" + deviceToken, dev, Device.class);
        for (int i = 0; i < 3; i++) {
            deviceTelemetry(deviceToken, "{\"temperature\":" + (20 + i) + "}");
        }

        MvcResult r = mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer " + METRICS_TOKEN)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String body = r.getResponse().getContentAsString();
        assertThat(body).contains("tvt_ingest_queue_depth", "tvt_ingest_queue_capacity", "tvt_ingest_gate_closed",
                "tvt_ingest_http_rejected_total", "tvt_ws_sessions", "tvt_ws_subscriptions", "tvt_db_size_bytes",
                "tvt_db_telemetry_size_bytes", "disk_free_bytes", "hikaricp_connections_active", "jvm_memory_used_bytes");
        double transportMsgs = sample(body, "tvt_usage_total{key=\"transport_msg_count\"");
        assertThat(transportMsgs).as("tvt_usage_total transport_msg_count").isGreaterThanOrEqualTo(3);
        assertThat(sample(body, "tvt_db_size_bytes")).isGreaterThan(1_000_000);
    }

    @Test
    public void apiUsagePageShowsRealNumbers() throws Exception {
        loginTenantAdmin();
        Device dev = new Device();
        dev.setName("usage-" + tag);
        dev.setType("default");
        String deviceToken = "usage-token-" + tag + "-00001";
        doPost("/api/device?accessToken=" + deviceToken, dev, Device.class);
        for (int i = 0; i < 4; i++) {
            deviceTelemetry(deviceToken, "{\"a\":" + i + ",\"b\":" + i + "}");
        }
        // /api/usage (Home usage card, M8) and the usage-state time series the N38 dashboard subscribes to.
        await().atMost(30, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            JsonNode usage = doGet("/api/usage", JsonNode.class);
            assertThat(usage.path("transportMessages").asLong()).isGreaterThanOrEqualTo(4);
            assertThat(usage.path("devices").asLong()).isGreaterThanOrEqualTo(1);
        });
        ObjectNode query = (ObjectNode) JacksonUtil.toJsonNode("{\"entityFilter\":{\"type\":\"apiUsageState\"},"
                + "\"pageLink\":{\"pageSize\":1,\"page\":0},"
                + "\"latestValues\":[{\"type\":\"TIME_SERIES\",\"key\":\"transportMsgCount\"},"
                + "{\"type\":\"TIME_SERIES\",\"key\":\"transportDataPointsCount\"},"
                + "{\"type\":\"TIME_SERIES\",\"key\":\"storageDataPointsCount\"}]}");
        await().atMost(30, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            JsonNode page = body(send(HttpMethod.POST, "/api/entitiesQuery/find", query, token, null));
            JsonNode ts = page.path("data").path(0).path("latest").path("TIME_SERIES");
            assertThat(ts.path("transportMsgCount").path("value").asLong()).isGreaterThanOrEqualTo(4);
            assertThat(ts.path("transportDataPointsCount").path("value").asLong()).isGreaterThanOrEqualTo(8);
            assertThat(ts.path("storageDataPointsCount").path("value").asLong()).isGreaterThanOrEqualTo(8);
        });
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private void awaitAudit(String action, String status, UUID entityId) {
        await().atMost(15, TimeUnit.SECONDS).pollInterval(200, TimeUnit.MILLISECONDS).untilAsserted(() ->
                assertThat(jdbcTemplate.queryForObject("select count(*) from audit_log where entity_id = ? and action_type = ?"
                                + (status == null ? "" : " and action_status = '" + status + "'"),
                        Long.class, entityId, action)).as(action + " " + status + " for " + entityId).isPositive());
    }

    /** The value of the first sample line starting with {@code prefix} in a Prometheus text exposition. */
    private static double sample(String body, String prefix) {
        for (String line : body.split("\n")) {
            if (line.startsWith(prefix)) {
                return Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1));
            }
        }
        throw new AssertionError("No sample " + prefix);
    }
}
