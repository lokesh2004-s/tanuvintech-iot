// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.config.ThingsboardSecurityConfiguration;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M10 ledger closure: behaviour tests for the IN endpoints and entities that earlier milestones only probed for tenant
 * isolation (docs/LEDGER.md, "closed (M10)"). Request shapes follow the CE 4.3 reference (R) or the observed request
 * bodies in docs/openapi.yaml (O).
 */
@TestPropertySource(properties = "transport.http.enabled=true")
public class TvtLedgerClosureIT extends TvtIntegrationTestBase {

    private String tag;

    @Before
    public void asTenantAdmin() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 8);
        loginTenantAdmin();
    }

    /** Dashboard lists, L123 VISIT, L116 home dashboard info. */
    @Test
    public void dashboardListVisitsAndHomeDashboard() throws Exception {
        String id = ok(HttpMethod.POST, "/api/dashboard", JacksonUtil.newObjectNode().put("title", "dash-" + tag)).path("id").path("id").asText();
        assertThat(titles(ok(HttpMethod.GET, "/api/tenant/dashboards?pageSize=50&page=0&textSearch=dash-" + tag, null))).containsExactly("dash-" + tag);

        JsonNode visited = ok(HttpMethod.GET, "/api/user/dashboards/" + id + "/VISIT", null);
        assertThat(visited.path("last").path(0).path("id").asText()).isEqualTo(id);
        assertThat(ok(HttpMethod.GET, "/api/user/dashboards/" + id + "/STAR", null).path("starred").path(0).path("id").asText()).isEqualTo(id);
        assertThat(ok(HttpMethod.GET, "/api/user/dashboards", null).path("last").path(0).path("title").asText()).isEqualTo("dash-" + tag);
        assertThat(code(HttpMethod.GET, "/api/user/dashboards/" + id + "/NOT_AN_ACTION", null)).isEqualTo(400);

        ObjectNode home = JacksonUtil.newObjectNode().put("hideDashboardToolbar", true);
        home.set("dashboardId", JacksonUtil.newObjectNode().put("id", id).put("entityType", "DASHBOARD"));
        ok(HttpMethod.POST, "/api/tenant/dashboard/home/info", home);
        JsonNode saved = ok(HttpMethod.GET, "/api/tenant/dashboard/home/info", null);
        assertThat(saved.path("dashboardId").path("id").asText()).isEqualTo(id);
        assertThat(saved.path("hideDashboardToolbar").asBoolean()).isTrue();
        assertThat(ok(HttpMethod.GET, "/api/dashboard/home", null).path("id").path("id").asText()).isEqualTo(id);

        // A customer user sees only dashboards assigned to the customer, and no tenant home settings.
        loginCustomerUser();
        assertThat(ok(HttpMethod.GET, "/api/customer/" + customerId.getId() + "/dashboards?pageSize=50&page=0", null).path("totalElements").asInt()).isZero();
        assertThat(code(HttpMethod.GET, "/api/tenant/dashboard/home/info", null)).isEqualTo(403);
        loginTenantAdmin();
        ok(HttpMethod.POST, "/api/customer/" + customerId.getId() + "/dashboard/" + id, null);
        loginCustomerUser();
        assertThat(titles(ok(HttpMethod.GET, "/api/customer/" + customerId.getId() + "/dashboards?pageSize=50&page=0", null))).containsExactly("dash-" + tag);
    }

    /** L098 POST /api/events/{entityType}/{id}, L197 events: lifecycle and debug events, filter, clear. */
    @Test
    public void eventsAreListedFilteredAndCleared() throws Exception {
        String root = rootRuleChainId();
        ObjectNode md = ruleChainMetadata(root);
        ObjectNode save = (ObjectNode) md.withArray("nodes").get(indexOf(md, NODE + "telemetry.TbMsgTimeseriesNode"));
        save.set("debugSettings", JacksonUtil.newObjectNode().put("failuresEnabled", true).put("allEnabled", true)
                .put("allEnabledUntil", System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(10)));
        String nodeId = save.path("id").path("id").asText();
        ok(HttpMethod.POST, "/api/ruleChain/metadata", md);

        Device d = new Device();
        d.setName("events-" + tag);
        d.setType("default");
        String deviceToken = "events-token-" + tag + "-0001";
        d = doPost("/api/device?accessToken=" + deviceToken, d, Device.class);
        String deviceId = d.getUuidId().toString();
        await().atMost(30, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            deviceTelemetry(deviceToken, "{\"temperature\":21}");
            JsonNode in = events("RULE_NODE", nodeId, JacksonUtil.newObjectNode().put("eventType", "DEBUG_RULE_NODE").put("msgDirectionType", "IN"));
            assertThat(in.path("totalElements").asInt()).isPositive();
            assertThat(in.path("data").path(0).path("body").path("type").asText()).isEqualTo("IN");
            assertThat(in.toString()).contains(deviceId);
        });
        // The rule node records its start and updates: the "Lifecycle event" filter of the Events tab.
        assertThat(events("RULE_NODE", nodeId, JacksonUtil.newObjectNode().put("eventType", "LC_EVENT")).path("totalElements").asInt()).isPositive();
        assertThat(events("RULE_NODE", nodeId, JacksonUtil.newObjectNode().put("eventType", "ERROR")).path("totalElements").asInt()).isZero();

        ObjectNode filter = JacksonUtil.newObjectNode().put("eventType", "DEBUG_RULE_NODE");
        ObjectNode off = ruleChainMetadata(root);
        ((ObjectNode) off.withArray("nodes").get(indexOf(off, NODE + "telemetry.TbMsgTimeseriesNode"))).set("debugSettings",
                JacksonUtil.newObjectNode().put("failuresEnabled", false).put("allEnabled", false).put("allEnabledUntil", 0));
        ok(HttpMethod.POST, "/api/ruleChain/metadata", off);
        await().atMost(15, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).untilAsserted(() -> {
            send(HttpMethod.POST, "/api/events/RULE_NODE/" + nodeId + "/clear", filter, token, null).andExpect(status().isOk());
            assertThat(events("RULE_NODE", nodeId, filter).path("totalElements").asInt()).isZero();
        });
    }

    private JsonNode events(String type, String id, ObjectNode filter) throws Exception {
        return ok(HttpMethod.POST, "/api/events/" + type + "/" + id + "?tenantId=" + tenantId.getId() + "&pageSize=20&page=0&sortProperty=createdTime&sortOrder=DESC", filter);
    }

    /** L125-L127, L200 user settings; L115 system parameters. */
    @Test
    public void userSettingsArePerUserAndReachTheSystemParameters() throws Exception {
        ObjectNode general = JacksonUtil.newObjectNode();
        general.putArray("openedMenuSections").add("entities-" + tag);
        send(HttpMethod.PUT, "/api/user/settings", general, token, null).andExpect(status().isOk());
        assertThat(ok(HttpMethod.GET, "/api/user/settings", null).path("openedMenuSections").path(0).asText()).isEqualTo("entities-" + tag);
        JsonNode params = ok(HttpMethod.GET, "/api/system/params", null);
        assertThat(params.path("userSettings").path("openedMenuSections").path(0).asText()).isEqualTo("entities-" + tag);
        assertThat(params.path("tbelEnabled").asBoolean()).isTrue();
        assertThat(params.path("userTokenAccessEnabled").asBoolean()).isFalse();
        assertThat(params.path("maxDatapointsLimit").asLong()).isPositive();
        assertThat(params.toString().toLowerCase()).as("no upstream product name").doesNotContain("thingsboard");

        send(HttpMethod.PUT, "/api/user/settings/GETTING_STARTED", JacksonUtil.newObjectNode().put("lastSelectedIndex", 2), token, null).andExpect(status().isOk());
        assertThat(ok(HttpMethod.GET, "/api/user/settings/GETTING_STARTED", null).path("lastSelectedIndex").asInt()).isEqualTo(2);
        ObjectNode links = JacksonUtil.newObjectNode();
        links.putArray("links").add("devices").add("alarms");
        send(HttpMethod.PUT, "/api/user/settings/QUICK_LINKS", links, token, null).andExpect(status().isOk());
        assertThat(ok(HttpMethod.GET, "/api/user/settings/QUICK_LINKS", null).path("links")).hasSize(2);
        assertThat(code(HttpMethod.GET, "/api/user/settings/VISITED_DASHBOARDS", null)).as("reserved type").isEqualTo(400);
        assertThat(code(HttpMethod.GET, "/api/user/settings/NOT_A_TYPE", null)).isEqualTo(400);

        loginCustomerUser();
        assertThat(ok(HttpMethod.GET, "/api/user/settings", null).toString()).doesNotContain(tag);
        assertThat(ok(HttpMethod.GET, "/api/user/settings/QUICK_LINKS", null).path("links").size()).isZero();
        assertThat(ok(HttpMethod.GET, "/api/system/params", null).path("tbelEnabled").asBoolean()).isFalse();
    }

    /** L142-L144, L186 entity views: create, list, types, only the chosen keys are visible, validation, delete. */
    @Test
    public void entityViewsExposeOnlyTheChosenKeys() throws Exception {
        Device d = new Device();
        d.setName("ev-dev-" + tag);
        d.setType("default");
        d = doPost("/api/device", d, Device.class);
        String device = "/api/plugins/telemetry/DEVICE/" + d.getUuidId();
        ok(HttpMethod.POST, device + "/timeseries/ANY", JacksonUtil.newObjectNode().put("temperature", 21.5).put("secret", 7));
        ok(HttpMethod.POST, device + "/attributes/SERVER_SCOPE", JacksonUtil.newObjectNode().put("location", "Chennai").put("internal", "x"));

        ObjectNode view = JacksonUtil.newObjectNode().put("name", "view-" + tag).put("type", "type-" + tag);
        view.set("entityId", JacksonUtil.valueToTree(d.getId()));
        ObjectNode keys = view.putObject("keys");
        keys.putArray("timeseries").add("temperature");
        ObjectNode attributes = keys.putObject("attributes");
        attributes.putArray("cs");
        attributes.putArray("sh");
        attributes.putArray("ss").add("location");
        String id = ok(HttpMethod.POST, "/api/entityView", view).path("id").path("id").asText();
        assertThat(ok(HttpMethod.GET, "/api/entityView/" + id, null).path("name").asText()).isEqualTo("view-" + tag);
        assertThat(ok(HttpMethod.GET, "/api/entityView/types", null).toString()).contains("type-" + tag);
        assertThat(ok(HttpMethod.GET, "/api/entityViews?entityViewIds=" + id, null)).hasSize(1);
        assertThat(ok(HttpMethod.GET, "/api/tenant/entityViewInfos?pageSize=10&page=0&textSearch=view-" + tag, null).path("totalElements").asInt()).isEqualTo(1);

        String viewData = "/api/plugins/telemetry/ENTITY_VIEW/" + id;
        JsonNode ts = ok(HttpMethod.GET, viewData + "/values/timeseries?keys=temperature,secret", null);
        assertThat(ts.path("temperature").path(0).path("value").asText()).isEqualTo("21.5");
        assertThat(ts.path("secret").path(0).path("value").asText("")).as("key outside the view: " + ts).isIn("", "null");
        await().atMost(15, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(ok(HttpMethod.GET, viewData + "/values/attributes/SERVER_SCOPE", null).toString()).contains("Chennai").doesNotContain("internal"));

        assertThat(code(HttpMethod.POST, "/api/entityView", JacksonUtil.newObjectNode().put("name", ""))).isEqualTo(400);
        assertThat(code(HttpMethod.POST, "/api/entityView", view.deepCopy())).as("duplicate name").isEqualTo(400);
        loginDifferentTenant();
        assertThat(code(HttpMethod.GET, "/api/entityView/" + id, null)).isIn(403, 404);
        loginTenantAdmin();
        send(HttpMethod.DELETE, "/api/entityView/" + id, null, token, null).andExpect(status().isOk());
        assertThat(code(HttpMethod.GET, "/api/entityView/" + id, null)).isEqualTo(404);
    }

    /** L145, L146, L199 images: upload, preview, public link, export and import, validation, delete. */
    @Test
    public void imagesUploadPreviewExportAndImport() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "png", png);
        JsonNode info = upload("/api/image", 200, new MockMultipartFile("file", "img-" + tag + ".png", "image/png", png.toByteArray()), text("title", "img-" + tag));
        String link = "/api/images/tenant/" + info.path("resourceKey").asText();
        assertThat(info.path("link").asText()).isEqualTo(link);
        assertThat(ok(HttpMethod.GET, "/api/images?pageSize=10&page=0&textSearch=img-" + tag, null).path("totalElements").asInt()).isEqualTo(1);
        var image = send(HttpMethod.GET, link, null, token, null).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(image.getContentType()).startsWith("image/png");
        assertThat(image.getContentAsByteArray()).isEqualTo(png.toByteArray());
        assertThat(send(HttpMethod.GET, link + "/preview", null, token, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).isNotEmpty();

        // The public link works without a session, and only while the image is public.
        String publicLink = "/api/images/public/" + info.path("publicResourceKey").asText();
        send(HttpMethod.PUT, link + "/public/true", null, token, null).andExpect(status().isOk());
        send(HttpMethod.GET, publicLink, null, null, null).andExpect(status().isOk());
        send(HttpMethod.PUT, link + "/public/false", null, token, null).andExpect(status().isOk());
        assertThat(send(HttpMethod.GET, publicLink, null, null, null).andReturn().getResponse().getStatus()).isEqualTo(404);

        JsonNode exported = ok(HttpMethod.GET, link + "/export", null);
        assertThat(exported.path("data").asText()).isNotEmpty();
        loginDifferentTenant();
        assertThat(code(HttpMethod.GET, link, null)).as("another tenant has no such image").isEqualTo(404);
        JsonNode imported = ok(HttpMethod.PUT, "/api/image/import", exported);
        assertThat(imported.path("title").asText()).isEqualTo("img-" + tag);
        send(HttpMethod.DELETE, "/api/images/tenant/" + imported.path("resourceKey").asText(), null, token, null).andExpect(status().isOk());
        loginCustomerUser();
        upload("/api/image", 403, new MockMultipartFile("file", "x.png", "image/png", png.toByteArray()));
        loginTenantAdmin();
        send(HttpMethod.DELETE, link, null, token, null).andExpect(status().isOk());
        assertThat(code(HttpMethod.GET, link, null)).isEqualTo(404);
    }

    /** L159, L199 resources: a script and a general file are uploaded, listed, downloaded and deleted. */
    @Test
    public void resourcesUploadListAndDownload() throws Exception {
        byte[] js = ("export const answer = 42; // " + tag).getBytes(StandardCharsets.UTF_8);
        for (String type : List.of("JS_MODULE", "GENERAL")) {
            MockMultipartFile file = new MockMultipartFile("file", "res-" + tag + ".js", "application/javascript", js);
            MockMultipartFile title = text("title", "res-" + type + "-" + tag);
            JsonNode info = "JS_MODULE".equals(type)
                    ? upload("/api/resource/upload", 200, file, title, text("resourceType", type), text("resourceSubType", "EXTENSION"))
                    : upload("/api/resource/upload", 200, file, title, text("resourceType", type));
            String id = info.path("id").path("id").asText();
            assertThat(ok(HttpMethod.GET, "/api/resource?pageSize=10&page=0&resourceType=" + type + "&textSearch=res-" + type + "-" + tag, null).path("totalElements").asInt()).isEqualTo(1);
            assertThat(send(HttpMethod.GET, "/api/resource/" + id + "/download", null, token, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).isEqualTo(js);
            loginDifferentTenant();
            assertThat(code(HttpMethod.GET, "/api/resource/" + id + "/download", null)).isIn(403, 404);
            loginTenantAdmin();
            send(HttpMethod.DELETE, "/api/resource/" + id, null, token, null).andExpect(status().isOk());
            assertThat(code(HttpMethod.GET, "/api/resource/info/" + id, null)).isEqualTo(404);
        }
    }

    /** L154 notification settings, L161, L162, L178 tenants and tenant profiles, L163 help URL: system administrator. */
    @Test
    public void systemAdministratorManagesTenantsAndProfiles() throws Exception {
        assertThat(code(HttpMethod.POST, "/api/tenant", JacksonUtil.newObjectNode().put("title", "not-allowed-" + tag))).isEqualTo(403);
        assertThat(code(HttpMethod.POST, "/api/tenantProfile", JacksonUtil.newObjectNode().put("name", "not-allowed-" + tag))).isEqualTo(403);
        assertThat(code(HttpMethod.GET, "/api/notification/settings", null)).isEqualTo(200);
        // Help pages come from this server's own UI, not from the upstream repository (M10).
        assertThat(send(HttpMethod.GET, "/api/uiSettings/helpBaseUrl", null, token, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .isEqualTo("/assets");

        loginSysAdmin();
        assertThat(code(HttpMethod.GET, "/api/notification/settings", null)).isEqualTo(200);
        JsonNode def = ok(HttpMethod.GET, "/api/tenantProfileInfo/default", null);
        ObjectNode profile = (ObjectNode) ok(HttpMethod.GET, "/api/tenantProfile/" + def.path("id").path("id").asText(), null);
        assertThat(profile.path("default").asBoolean()).isTrue();
        profile.remove(List.of("id", "createdTime", "version"));
        profile.put("default", false).put("name", "profile-" + tag);
        JsonNode savedProfile = ok(HttpMethod.POST, "/api/tenantProfile", profile);
        String profileId = savedProfile.path("id").path("id").asText();
        assertThat(code(HttpMethod.POST, "/api/tenantProfile", profile.deepCopy())).as("duplicate name").isEqualTo(400);

        ObjectNode tenant = JacksonUtil.newObjectNode().put("title", "tenant-" + tag).put("email", "tenant-" + tag + "@example.com");
        tenant.set("tenantProfileId", savedProfile.path("id"));
        String id = ok(HttpMethod.POST, "/api/tenant", tenant).path("id").path("id").asText();
        assertThat(ok(HttpMethod.GET, "/api/tenant/info/" + id, null).path("tenantProfileName").asText()).isEqualTo("profile-" + tag);
        assertThat(ok(HttpMethod.GET, "/api/tenants?pageSize=10&page=0&textSearch=tenant-" + tag, null).path("totalElements").asInt()).isEqualTo(1);
        assertThat(code(HttpMethod.POST, "/api/tenant", JacksonUtil.newObjectNode().put("title", ""))).isEqualTo(400);
        assertThat(code(HttpMethod.DELETE, "/api/tenantProfile/" + profileId, null)).as("profile in use").isEqualTo(400);
        send(HttpMethod.DELETE, "/api/tenant/" + id, null, token, null).andExpect(status().isOk());
        assertThat(code(HttpMethod.GET, "/api/tenant/" + id, null)).isEqualTo(404);
        send(HttpMethod.DELETE, "/api/tenantProfile/" + profileId, null, token, null).andExpect(status().isOk());
    }

    /** L164, L165 a tenant's own widgets bundle and widget type. */
    @Test
    public void tenantWidgetsBundleAndType() throws Exception {
        String bundleId = ok(HttpMethod.POST, "/api/widgetsBundle", JacksonUtil.newObjectNode().put("title", "bundle-" + tag)).path("id").path("id").asText();
        ObjectNode type = JacksonUtil.newObjectNode().put("name", "widget-" + tag).put("description", "M10");
        type.putObject("descriptor").put("type", "latest").put("sizeX", 4).put("sizeY", 3).put("templateHtml", "<b>hi</b>").put("templateCss", "")
                .put("controllerScript", "self.onInit = function() {};").put("settingsSchema", "{}").put("dataKeySettingsSchema", "{}").put("defaultConfig", "{}");
        JsonNode saved = ok(HttpMethod.POST, "/api/widgetType", type);
        String typeId = saved.path("id").path("id").asText();
        assertThat(saved.path("fqn").asText()).isNotEmpty();
        send(HttpMethod.POST, "/api/widgetsBundle/" + bundleId + "/widgetTypes", JacksonUtil.newArrayNode().add(typeId), token, null).andExpect(status().isOk());
        assertThat(ok(HttpMethod.GET, "/api/widgetTypes?widgetsBundleId=" + bundleId, null).path(0).path("name").asText()).isEqualTo("widget-" + tag);
        assertThat(ok(HttpMethod.GET, "/api/widgetType/" + typeId, null).path("descriptor").path("templateHtml").asText()).isEqualTo("<b>hi</b>");
        assertThat(code(HttpMethod.POST, "/api/widgetType", JacksonUtil.newObjectNode().put("name", ""))).isEqualTo(400);
        assertThat(code(HttpMethod.POST, "/api/widgetsBundle", JacksonUtil.newObjectNode().put("title", ""))).isEqualTo(400);
        loginDifferentTenant();
        assertThat(code(HttpMethod.GET, "/api/widgetType/" + typeId, null)).isIn(403, 404);
        assertThat(code(HttpMethod.DELETE, "/api/widgetsBundle/" + bundleId, null)).isIn(403, 404);
        loginTenantAdmin();
        send(HttpMethod.DELETE, "/api/widgetType/" + typeId, null, token, null).andExpect(status().isOk());
        send(HttpMethod.DELETE, "/api/widgetsBundle/" + bundleId, null, token, null).andExpect(status().isOk());
        assertThat(code(HttpMethod.GET, "/api/widgetType/" + typeId, null)).isEqualTo(404);
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private JsonNode ok(HttpMethod method, String url, Object body) throws Exception {
        return body(send(method, url, body, token, null).andExpect(status().isOk()));
    }

    private int code(HttpMethod method, String url, Object body) throws Exception {
        return send(method, url, body, token, null).andReturn().getResponse().getStatus();
    }

    private static List<String> titles(JsonNode page) {
        return page.path("data").findValuesAsText("title").stream().filter(t -> t.startsWith("dash-")).distinct().toList();
    }

    private static MockMultipartFile text(String name, String value) {
        return new MockMultipartFile(name, "", "text/plain", value.getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode upload(String url, int expected, MockMultipartFile... parts) throws Exception {
        MockMultipartHttpServletRequestBuilder rb = multipart(HttpMethod.POST, url);
        for (MockMultipartFile part : parts) {
            rb.file(part);
        }
        rb.header(ThingsboardSecurityConfiguration.AUTHORIZATION_HEADER, BEARER + token);
        return body(mockMvc.perform(rb).andExpect(status().is(expected)));
    }
}
