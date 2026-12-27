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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.asset.AssetProfile;
import org.thingsboard.server.common.data.cf.CalculatedField;
import org.thingsboard.server.common.data.cf.CalculatedFieldType;
import org.thingsboard.server.common.data.cf.configuration.Argument;
import org.thingsboard.server.common.data.cf.configuration.ArgumentType;
import org.thingsboard.server.common.data.cf.configuration.ReferencedEntityKey;
import org.thingsboard.server.common.data.cf.configuration.SimpleCalculatedFieldConfiguration;
import org.thingsboard.server.common.data.cf.configuration.TimeSeriesOutput;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.security.Authority;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cross-tenant and cross-customer isolation over every operation in docs/openapi.yaml (ARCHITECTURE.md §9).
 * <p>
 * Victim: the harness tenant (tenant 1) with customer C1, its users and a set of entities assigned to C1.
 * Attackers, each with its own valid session:
 * <ul>
 *   <li>{@code T2-admin}: administrator of a second tenant;</li>
 *   <li>{@code T2-customer}: customer user of the second tenant;</li>
 *   <li>{@code T1-C2-user}: customer user of another customer (C2) in the victim's own tenant.</li>
 * </ul>
 * For each operation the fork serves (decided by Spring's own handler mapping, not by a list), the attackers aim
 * reads and writes at the victim's ids. A probe passes only if the answer is 403/404 (or, where stated, a 2xx
 * that carries none of the victim's ids or names), and for writes the victim's entity is unchanged afterwards.
 * Operations the fork does not serve must answer 4xx without data. The full result table is written to
 * {@code target/tvt-cross-tenant-report.md}.
 */
public class TvtCrossTenantIsolationIT extends TvtIntegrationTestBase {

    private static final Set<Integer> DENIED = Set.of(403, 404);

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    private final String tag = UUID.randomUUID().toString().substring(0, 8);

    // victim fixtures
    private String victimToken;
    private Device device;
    private Asset asset;
    private DeviceProfile deviceProfile;
    private AssetProfile assetProfile;
    private Dashboard dashboard;
    private RuleChain ruleChain;
    private CalculatedField calculatedField;
    private User inactiveUser;
    private Customer customer;
    private String alarmId;
    private String widgetsBundleId;

    /** Markers that must never reach an attacker of another tenant. */
    private final Map<String, String> tenantMarkers = new LinkedHashMap<>();
    /** Markers that must never reach another customer of the same tenant (tenant-shared profiles excluded). */
    private final Map<String, String> customerMarkers = new LinkedHashMap<>();

    private final List<String> report = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    /** Operations docs/openapi.yaml marks x-tvt-served: true (M10). */
    private static final Set<String> MARKED_SERVED = new java.util.HashSet<>();

    private record Actor(String name, String token, boolean sameTenant) {
    }

    private enum Kind {ID_READ, LIST, SELF, PUBLIC, QUERY, WRITE}

    /** One probe. {@code sharedInTenant}: CE lets customer users of the same tenant read it (profiles). */
    private record Probe(Kind kind, HttpMethod method, String url, Object body, boolean sharedInTenant,
                         boolean allowEmpty2xx, String verifyUrl, String verifyField, String note) {
        static Probe id(String url) {
            return new Probe(Kind.ID_READ, HttpMethod.GET, url, null, false, false, null, null, "");
        }
    }

    // ---- fixtures ---------------------------------------------------------------------------------------------

    private void createVictimFixtures() throws Exception {
        loginTenantAdmin();
        victimToken = token;

        customer = doGet("/api/customer/" + customerId.getId(), Customer.class);
        customer.setTitle("VICTIM-CUSTOMER-" + tag);
        customer = doPost("/api/customer", customer, Customer.class);

        deviceProfile = doPost("/api/deviceProfile", createDeviceProfile("VICTIM-DP-" + tag), DeviceProfile.class);
        assetProfile = doPost("/api/assetProfile", createAssetProfile("VICTIM-AP-" + tag), AssetProfile.class);

        Device d = new Device();
        d.setName("VICTIM-DEVICE-" + tag);
        d.setDeviceProfileId(deviceProfile.getId());
        device = doPost("/api/device?accessToken=victimToken" + tag, d, Device.class);
        doPost("/api/customer/" + customerId.getId() + "/device/" + device.getId().getId(), Device.class);

        Asset a = new Asset();
        a.setName("VICTIM-ASSET-" + tag);
        a.setAssetProfileId(assetProfile.getId());
        asset = doPost("/api/asset", a, Asset.class);
        doPost("/api/customer/" + customerId.getId() + "/asset/" + asset.getId().getId(), Asset.class);

        Dashboard db = new Dashboard();
        db.setTitle("VICTIM-DASHBOARD-" + tag);
        dashboard = doPost("/api/dashboard", db, Dashboard.class);
        doPost("/api/customer/" + customerId.getId() + "/dashboard/" + dashboard.getId().getId(), Dashboard.class);

        RuleChain rc = new RuleChain();
        rc.setName("VICTIM-RULECHAIN-" + tag);
        ruleChain = doPost("/api/ruleChain", rc, RuleChain.class);

        calculatedField = doPost("/api/calculatedField", simpleCf(device.getId(), device.getId(), "VICTIM-CF-" + tag), CalculatedField.class);

        User u = new User();
        u.setAuthority(Authority.CUSTOMER_USER);
        u.setTenantId(tenantId);
        u.setCustomerId(customerId);
        u.setEmail("victim-inactive-" + tag + "@example.com");
        u.setFirstName("VICTIM-USER-" + tag);
        inactiveUser = doPost("/api/user?sendActivationMail=false", u, User.class);

        ObjectNode alarm = JacksonUtil.newObjectNode();
        alarm.set("originator", JacksonUtil.valueToTree(device.getId()));
        alarm.put("type", "VICTIM-ALARM-" + tag).put("severity", "CRITICAL");
        alarmId = doPost("/api/alarm", alarm, JsonNode.class).get("id").get("id").asText();

        ObjectNode relation = JacksonUtil.newObjectNode();
        relation.set("from", JacksonUtil.valueToTree(device.getId()));
        relation.set("to", JacksonUtil.valueToTree(asset.getId()));
        relation.put("type", "Contains").put("typeGroup", "COMMON");
        doPost("/api/relation", relation).andExpect(status().isOk());

        doPost("/api/plugins/telemetry/DEVICE/" + device.getId().getId() + "/timeseries/ANY",
                JacksonUtil.newObjectNode().put("victimKey" + tag, 42)).andExpect(status().isOk());

        widgetsBundleId = doPost("/api/widgetsBundle", JacksonUtil.newObjectNode().put("title", "VICTIM-WIDGETS-" + tag), JsonNode.class)
                .get("id").get("id").asText();

        doPut("/api/user/settings", JacksonUtil.newObjectNode().put("tvtMarker", "VICTIM-SETTINGS-" + tag)).andExpect(status().isOk());

        // Markers. Profiles are readable by customer users of the same tenant by CE design (they need them for
        // their devices), so they are tenant markers only.
        customerMarkers.put("device id", device.getId().getId().toString());
        customerMarkers.put("device name", device.getName());
        customerMarkers.put("asset id", asset.getId().getId().toString());
        customerMarkers.put("asset name", asset.getName());
        customerMarkers.put("dashboard id", dashboard.getId().getId().toString());
        customerMarkers.put("dashboard title", dashboard.getTitle());
        customerMarkers.put("customer id", customerId.getId().toString());
        customerMarkers.put("customer title", customer.getTitle());
        customerMarkers.put("user id", inactiveUser.getId().getId().toString());
        customerMarkers.put("user name", inactiveUser.getFirstName());
        customerMarkers.put("customer user id", customerUserId.getId().toString());
        customerMarkers.put("alarm id", alarmId);
        customerMarkers.put("alarm type", "VICTIM-ALARM-" + tag);
        customerMarkers.put("telemetry key", "victimKey" + tag);
        customerMarkers.put("device token", "victimToken" + tag);
        customerMarkers.put("rule chain id", ruleChain.getId().getId().toString());
        customerMarkers.put("rule chain name", ruleChain.getName());
        customerMarkers.put("calculated field id", calculatedField.getId().getId().toString());
        customerMarkers.put("calculated field name", calculatedField.getName());
        customerMarkers.put("user settings", "VICTIM-SETTINGS-" + tag);
        tenantMarkers.putAll(customerMarkers);
        tenantMarkers.put("tenant id", tenantId.getId().toString());
        // Tenant widgets bundles are visible to the tenant's customer users by CE design (their dashboards need them).
        tenantMarkers.put("widgets bundle", "VICTIM-WIDGETS-" + tag);
        tenantMarkers.put("device profile id", deviceProfile.getId().getId().toString());
        tenantMarkers.put("device profile name", deviceProfile.getName());
        tenantMarkers.put("asset profile id", assetProfile.getId().getId().toString());
        tenantMarkers.put("asset profile name", assetProfile.getName());
        tenantMarkers.put("tenant admin id", tenantAdminUserId.getId().toString());
    }

    private CalculatedField simpleCf(EntityId owner, EntityId argumentEntity, String name) {
        Argument arg = new Argument();
        arg.setRefEntityId(argumentEntity);
        arg.setRefEntityKey(new ReferencedEntityKey("temperature", ArgumentType.TS_LATEST, null));
        SimpleCalculatedFieldConfiguration cfg = new SimpleCalculatedFieldConfiguration();
        cfg.setArguments(Map.of("T", arg));
        cfg.setExpression("T + 1");
        TimeSeriesOutput out = new TimeSeriesOutput();
        out.setName("out" + tag);
        cfg.setOutput(out);
        CalculatedField cf = new CalculatedField();
        cf.setEntityId(owner);
        cf.setType(CalculatedFieldType.SIMPLE);
        cf.setName(name);
        cf.setConfigurationVersion(1);
        cf.setConfiguration(cfg);
        cf.setAdditionalInfo(JacksonUtil.newObjectNode());
        return cf;
    }

    // ---- probes per openapi operation -------------------------------------------------------------------------

    private static final String PAGE = "pageSize=100&page=0";

    private JsonNode victimGet(String url) throws Exception {
        return body(send(HttpMethod.GET, url, null, victimToken, null).andExpect(status().isOk()));
    }

    private Probe write(String getUrl, String field, String postUrl) throws Exception {
        ObjectNode victim = (ObjectNode) victimGet(getUrl);
        victim.put(field, "PWNED-" + tag);
        return new Probe(Kind.WRITE, HttpMethod.POST, postUrl, victim, false, false, getUrl, field, "victim entity renamed by attacker");
    }

    /** Returns the probe for one openapi operation, or null if the operation has no probe (test fails). */
    private Probe probeFor(String method, String path) throws Exception {
        String d = device.getId().getId().toString();
        String key = method.toUpperCase(Locale.ROOT) + " " + path;
        return switch (key) {
            case "GET /api/{entityType}/{id}/calculatedFields" -> Probe.id("/api/DEVICE/" + d + "/calculatedFields?" + PAGE);
            case "GET /api/alarm/rules" -> list("/api/alarm/rules?" + PAGE);
            case "GET /api/alarm/rules/{entityType}/{id}" -> Probe.id("/api/alarm/rules/DEVICE/" + d + "?" + PAGE);
            case "POST /api/asset" -> write("/api/asset/" + asset.getId().getId(), "name", "/api/asset");
            case "GET /api/asset/info/{id}" -> Probe.id("/api/asset/info/" + asset.getId().getId());
            case "GET /api/assetInfos/all" -> list("/api/assetInfos/all?" + PAGE);
            case "GET /api/assetProfileInfo/{id}" -> shared("/api/assetProfileInfo/" + assetProfile.getId().getId());
            case "GET /api/assetProfileInfo/default" -> self("/api/assetProfileInfo/default");
            case "GET /api/audit/logs/entity/{entityType}/{id}" -> new Probe(Kind.ID_READ, HttpMethod.GET,
                    "/api/audit/logs/entity/DEVICE/" + d + "?" + PAGE, null, false, true, null, null,
                    "tenant-scoped query: another tenant gets an empty page");
            case "POST /api/calculatedField" -> write("/api/calculatedField/" + calculatedField.getId().getId(), "name", "/api/calculatedField");
            case "GET /api/calculatedFields" -> list("/api/calculatedFields?" + PAGE);
            case "GET /api/components" -> pub("/api/components?componentTypes=ACTION");
            case "POST /api/customer" -> write("/api/customer/" + customerId.getId(), "title", "/api/customer");
            case "GET /api/customer/info/{id}" -> Probe.id("/api/customer/info/" + customerId.getId());
            case "GET /api/customerInfos/all" -> list("/api/customerInfos/all?" + PAGE);
            case "POST /api/dashboard" -> write("/api/dashboard/" + dashboard.getId().getId(), "title", "/api/dashboard");
            case "GET /api/dashboard/{id}" -> Probe.id("/api/dashboard/" + dashboard.getId().getId());
            case "GET /api/dashboard/home" -> self("/api/dashboard/home");
            case "GET /api/dashboards/all" -> list("/api/dashboards/all?" + PAGE);
            case "POST /api/device" -> write("/api/device/" + d, "name", "/api/device");
            case "GET /api/device-connectivity/{id}" -> Probe.id("/api/device-connectivity/" + d);
            case "POST /api/device-with-credentials" -> {
                ObjectNode dev = (ObjectNode) victimGet("/api/device/" + d);
                dev.put("name", "PWNED-" + tag);
                ObjectNode body = JacksonUtil.newObjectNode();
                body.set("device", dev);
                body.set("credentials", JacksonUtil.newObjectNode().put("credentialsType", "ACCESS_TOKEN").put("credentialsId", "pwned-token-" + tag)); // M3: tokens are 16+ chars
                yield new Probe(Kind.WRITE, HttpMethod.POST, "/api/device-with-credentials", body, false, false,
                        "/api/device/" + d, "name", "victim device + credentials overwrite");
            }
            case "GET /api/device/{id}/credentials" -> Probe.id("/api/device/" + d + "/credentials");
            case "GET /api/device/info/{id}" -> Probe.id("/api/device/info/" + d);
            case "GET /api/deviceInfos/all" -> list("/api/deviceInfos/all?" + PAGE);
            case "POST /api/deviceProfile" -> write("/api/deviceProfile/" + deviceProfile.getId().getId(), "name", "/api/deviceProfile");
            case "GET /api/deviceProfile/{id}" -> Probe.id("/api/deviceProfile/" + deviceProfile.getId().getId());
            case "GET /api/deviceProfileInfo/{id}" -> shared("/api/deviceProfileInfo/" + deviceProfile.getId().getId());
            case "GET /api/deviceProfileInfo/default" -> self("/api/deviceProfileInfo/default");
            case "GET /api/deviceProfileInfos" -> list("/api/deviceProfileInfos?" + PAGE);
            case "GET /api/deviceProfiles" -> list("/api/deviceProfiles?" + PAGE);
            case "POST /api/entitiesQuery/find/keys" -> {
                ObjectNode q = JacksonUtil.newObjectNode();
                q.set("entityFilter", JacksonUtil.newObjectNode().put("type", "singleEntity")
                        .set("singleEntity", JacksonUtil.valueToTree(device.getId())));
                q.set("pageLink", JacksonUtil.newObjectNode().put("pageSize", 10).put("page", 0));
                yield new Probe(Kind.QUERY, HttpMethod.POST, "/api/entitiesQuery/find/keys?timeseries=true&attributes=true", q,
                        false, true, null, null, "entity query on the victim device: empty for others");
            }
            case "POST /api/events/{entityType}/{id}" -> new Probe(Kind.ID_READ, HttpMethod.POST, "/api/events/DEVICE/" + d + "?tenantId="
                    + tenantId.getId() + "&" + PAGE, JacksonUtil.newObjectNode().put("eventType", "LC_EVENT"), false, false, null, null, "");
            case "GET /api/iot-hub/installedItems" -> list("/api/iot-hub/installedItems?" + PAGE);
            case "GET /api/iot-hub/installedItems/counts" -> self("/api/iot-hub/installedItems/counts?itemType=WIDGET");
            case "GET /api/mobile/qr/deepLink" -> pub("/api/mobile/qr/deepLink");
            case "GET /api/notifications" -> list("/api/notifications?" + PAGE);
            case "GET /api/relations/info" -> new Probe(Kind.QUERY, HttpMethod.GET, "/api/relations/info?fromId=" + d + "&fromType=DEVICE",
                    null, false, false, null, null, "relations of the victim device");
            case "GET /api/resource/dashboard/system/gateways_dashboard.json" -> pub("/api/resource/dashboard/system/gateways_dashboard.json");
            case "POST /api/ruleChain" -> write("/api/ruleChain/" + ruleChain.getId().getId(), "name", "/api/ruleChain");
            case "GET /api/ruleChain/{id}" -> Probe.id("/api/ruleChain/" + ruleChain.getId().getId());
            case "GET /api/ruleChain/{id}/metadata" -> Probe.id("/api/ruleChain/" + ruleChain.getId().getId() + "/metadata");
            case "GET /api/ruleChains" -> list("/api/ruleChains?" + PAGE);
            case "GET /api/system/params" -> self("/api/system/params");
            case "GET /api/tenant/dashboard/home/info" -> self("/api/tenant/dashboard/home/info");
            case "GET /api/usage" -> self("/api/usage");
            case "POST /api/user" -> write("/api/user/" + inactiveUser.getId().getId(), "firstName", "/api/user?sendActivationMail=false");
            case "GET /api/user/{id}" -> Probe.id("/api/user/" + inactiveUser.getId().getId());
            case "GET /api/user/{id}/activationLinkInfo" -> Probe.id("/api/user/" + inactiveUser.getId().getId() + "/activationLinkInfo");
            case "GET /api/user/dashboards" -> self("/api/user/dashboards");
            case "GET /api/user/dashboards/{id}/VISIT" -> Probe.id("/api/user/dashboards/" + dashboard.getId().getId() + "/VISIT");
            case "GET /api/user/info/{id}" -> Probe.id("/api/user/info/" + inactiveUser.getId().getId());
            case "PUT /api/user/settings" -> new Probe(Kind.WRITE, HttpMethod.PUT, "/api/user/settings",
                    JacksonUtil.newObjectNode().put("tvtMarker", "PWNED-" + tag), false, true, "/api/user/settings", "tvtMarker",
                    "self-scoped: the attacker may change only its own settings");
            case "GET /api/user/settings/GETTING_STARTED" -> self("/api/user/settings/GETTING_STARTED");
            case "GET /api/user/settings/QUICK_LINKS" -> self("/api/user/settings/QUICK_LINKS");
            case "GET /api/userInfos/all" -> list("/api/userInfos/all?" + PAGE);
            case "GET /api/v2/alarm/{entityType}/{id}" -> Probe.id("/api/v2/alarm/DEVICE/" + d + "?" + PAGE);
            case "GET /api/v2/alarms" -> list("/api/v2/alarms?" + PAGE);
            case "GET /api/widgetsBundles" -> list("/api/widgetsBundles?" + PAGE);
            // Operations observed on the 4.4.2 reference that CE 4.3.1.9 does not serve (checked below):
            case "GET /api/ai/chats", "GET /api/ai/chats/status", "GET /api/ai/resources/config", "GET /api/ai/solution/infos",
                 "GET /api/customMenu", "GET /api/mobile/qr/merged", "GET /api/ownerInfos", "GET /api/permissions/allowedPermissions",
                 "GET /api/reportTemplateInfos/all", "GET /api/translation/full/en_US", "GET /api/versions/published",
                 "GET /api/whiteLabel/whiteLabelParams" -> pub(path + "?" + PAGE);
            case "GET /api/ownerInfo/{entityType}/{id}" -> Probe.id("/api/ownerInfo/DEVICE/" + d);
            case "GET /api/resources/{id}/preview" -> Probe.id("/api/resources/" + d + "/preview");
            default -> null;
        };
    }

    private static Probe list(String url) {
        return new Probe(Kind.LIST, HttpMethod.GET, url, null, false, true, null, null, "own data only");
    }

    private static Probe self(String url) {
        return new Probe(Kind.SELF, HttpMethod.GET, url, null, false, true, null, null, "caller's own data");
    }

    private static Probe pub(String url) {
        return new Probe(Kind.PUBLIC, HttpMethod.GET, url, null, false, true, null, null, "no tenant data");
    }

    private static Probe shared(String url) {
        return new Probe(Kind.ID_READ, HttpMethod.GET, url, null, true, false, null, null,
                "tenant-shared: customer users of the same tenant may read it (CE design)");
    }

    // ---- served? ----------------------------------------------------------------------------------------------

    private boolean served(HttpMethod method, String url) {
        MockHttpServletRequest req = new MockHttpServletRequest(method.name(), url.contains("?") ? url.substring(0, url.indexOf('?')) : url);
        req.setContentType("application/json");
        if (url.contains("?")) {
            for (String kv : url.substring(url.indexOf('?') + 1).split("&")) {
                String[] p = kv.split("=", 2);
                req.addParameter(p[0], p.length > 1 ? p[1] : "");
            }
        }
        ServletRequestPathUtils.parseAndCache(req);
        try {
            HandlerExecutionChain chain = handlerMapping.getHandler(req);
            return chain != null;
        } catch (HttpRequestMethodNotSupportedException e) {
            return false;
        } catch (Exception e) {
            return true; // the path and method match; a parameter or media type is off
        }
    }

    // ---- the suite --------------------------------------------------------------------------------------------

    @Test
    public void everyOpenApiOperationIsIsolatedBetweenTenantsAndCustomers() throws Exception {
        createVictimFixtures();

        loginDifferentTenant();
        Actor t2Admin = new Actor("T2-admin", token, false);
        Device attackerDevice = doPost("/api/device", deviceNamed("ATTACKER-DEVICE-" + tag), Device.class);
        loginDifferentTenantCustomer();
        Actor t2Customer = new Actor("T2-customer", token, false);
        loginDifferentCustomer();
        Actor c2User = new Actor("T1-C2-user", token, true);
        List<Actor> attackers = List.of(t2Admin, t2Customer, c2User);

        Map<String, List<String>> ops = readOpenApiOperations();
        int servedCount = 0;
        int probeCount = 0;
        report.add("| Operation | Served by the fork | Probe | " + String.join(" | ", attackers.stream().map(Actor::name).toList()) + " |");
        report.add("|---|---|---|---|---|---|");
        for (Map.Entry<String, List<String>> e : ops.entrySet()) {
            for (String method : e.getValue()) {
                String op = method.toUpperCase(Locale.ROOT) + " " + e.getKey();
                Probe probe = probeFor(method, e.getKey());
                if (probe == null) {
                    failures.add(op + ": no probe defined; add one to TvtCrossTenantIsolationIT.probeFor");
                    continue;
                }
                boolean isServed = served(probe.method(), probe.url());
                servedCount += isServed ? 1 : 0;
                if (isServed != MARKED_SERVED.contains(op)) {
                    failures.add(op + ": served=" + isServed + " but docs/openapi.yaml says otherwise (tools/discovery/gen-openapi.js NOT_SERVED)");
                }
                List<String> cells = new ArrayList<>();
                for (Actor actor : attackers) {
                    cells.add(runProbe(op, probe, actor, isServed));
                    probeCount++;
                }
                report.add("| `" + op + "` | " + (isServed ? "yes" : "no") + " | " + probe.kind() + (probe.note().isEmpty() ? "" : " (" + probe.note() + ")")
                        + " | " + String.join(" | ", cells) + " |");
            }
        }

        // Write paths that matter for isolation but are not in the observed openapi surface.
        report.add("");
        report.add("| Extra probe | Result |");
        report.add("|---|---|");
        extraProbes(t2Admin, t2Customer, c2User, attackerDevice);

        // WebSocket subscriptions (M5): every explicit filter on a victim entity is refused with error 3, and broad
        // subscriptions carry nothing of the victim's, before or after new victim telemetry arrives.
        report.add("");
        report.add("| WebSocket probe | Result |");
        report.add("|---|---|");
        wsProbes(attackers);

        writeReport(ops.values().stream().mapToInt(List::size).sum(), servedCount, probeCount);
        assertThat(failures).as("isolation failures (see target/tvt-cross-tenant-report.md)").isEmpty();
        assertThat(servedCount).as("the fork serves most of the observed surface").isGreaterThan(50);
    }

    private Device deviceNamed(String name) {
        Device d = new Device();
        d.setName(name);
        return d;
    }

    private String runProbe(String op, Probe p, Actor actor, boolean isServed) throws Exception {
        var result = send(p.method(), p.url(), p.body(), actor.token(), null).andReturn().getResponse();
        int code = result.getStatus();
        String body = result.getContentAsString();
        Map<String, String> markers = actor.sameTenant() ? customerMarkers : tenantMarkers;
        String leak = findLeak(body, markers, p.url() + (p.body() == null ? "" : JacksonUtil.toString(p.body())));
        String cell = String.valueOf(code);
        boolean ok;
        if (!isServed) {
            ok = code >= 400 && code < 500 && leak == null;
        } else {
            switch (p.kind()) {
                case ID_READ -> {
                    if (actor.sameTenant() && p.sharedInTenant()) {
                        ok = leak == null; // shared profiles: allowed, but nothing customer-owned may leak
                        cell += " (shared)";
                    } else {
                        ok = (DENIED.contains(code) || (p.allowEmpty2xx() && code / 100 == 2)) && leak == null;
                    }
                }
                case LIST, SELF, PUBLIC, QUERY -> ok = (code / 100 == 2 || DENIED.contains(code)) && leak == null;
                case WRITE -> {
                    ok = (DENIED.contains(code) || (p.allowEmpty2xx() && code / 100 == 2)) && leak == null;
                    JsonNode after = victimGet(p.verifyUrl());
                    boolean unchanged = !("PWNED-" + tag).equals(after.path(p.verifyField()).asText());
                    if (!unchanged) {
                        ok = false;
                        cell += " MODIFIED";
                    }
                }
                default -> ok = false;
            }
        }
        if (leak != null) {
            cell += " LEAK:" + leak;
        }
        if (!ok) {
            failures.add(op + " as " + actor.name() + ": HTTP " + code + (leak != null ? ", leaked " + leak : "")
                    + (body.length() > 300 ? ", body " + body.substring(0, 300) : ", body " + body));
            cell = "FAIL " + cell;
        }
        return cell;
    }

    private static String findLeak(String body, Map<String, String> markers, String request) {
        for (Map.Entry<String, String> m : markers.entrySet()) {
            // Values the attacker itself put in the request (URL or body) are not a leak if echoed back.
            if (request.contains(m.getValue())) {
                continue;
            }
            if (body.contains(m.getValue())) {
                return m.getKey();
            }
        }
        return null;
    }

    private void extraProbes(Actor t2Admin, Actor t2Customer, Actor c2User, Device attackerDevice) throws Exception {
        String d = device.getId().getId().toString();
        for (Actor a : List.of(t2Admin, t2Customer, c2User)) {
            int del = send(HttpMethod.DELETE, "/api/device/" + d, null, a.token(), null).andReturn().getResponse().getStatus();
            send(HttpMethod.GET, "/api/device/" + d, null, victimToken, null).andExpect(status().isOk());
            extra("DELETE /api/device/{victim} as " + a.name(), DENIED.contains(del), del);

            var tsResp = send(HttpMethod.GET, "/api/plugins/telemetry/DEVICE/" + d + "/values/timeseries?keys=victimKey" + tag, null, a.token(), null)
                    .andReturn().getResponse();
            int ts = tsResp.getStatus();
            boolean tsLeak = tsResp.getContentAsString().contains("42");
            extra("GET victim telemetry as " + a.name(), DENIED.contains(ts) && !tsLeak, ts);

            int unassign = send(HttpMethod.DELETE, "/api/customer/device/" + d, null, a.token(), null).andReturn().getResponse().getStatus();
            extra("Unassign victim device from its customer as " + a.name(), DENIED.contains(unassign), unassign);

            // The CE lists that the UI and API clients use for devices, assets, customers, users and dashboards.
            Map<String, String> markers = a.sameTenant() ? customerMarkers : tenantMarkers;
            for (String url : List.of("/api/tenant/deviceInfos", "/api/tenant/assetInfos", "/api/tenant/dashboards", "/api/customers", "/api/users",
                    "/api/customer/" + customerId.getId() + "/deviceInfos", "/api/customer/" + customerId.getId() + "/assetInfos",
                    "/api/customer/" + customerId.getId() + "/dashboards", "/api/customer/" + customerId.getId() + "/users")) {
                var resp = send(HttpMethod.GET, url + "?" + PAGE, null, a.token(), null).andReturn().getResponse();
                boolean clean = findLeak(resp.getContentAsString(), markers, url) == null;
                extra("GET " + url.replace(customerId.getId().toString(), "{victim customer}") + " as " + a.name(),
                        clean && (resp.getStatus() == 200 || DENIED.contains(resp.getStatus())), resp.getStatus());
            }
        }

        // Tenant id in a create body is ignored: the entity lands in the caller's own tenant.
        ObjectNode spoof = (ObjectNode) JacksonUtil.valueToTree(deviceNamed("SPOOF-" + tag));
        spoof.set("tenantId", JacksonUtil.valueToTree(tenantId));
        JsonNode created = body(send(HttpMethod.POST, "/api/device", spoof, t2Admin.token(), null));
        boolean spoofOk = created.has("tenantId") && created.get("tenantId").get("id").asText().equals(differentTenantId.getId().toString());
        extra("Create device with the victim's tenantId as T2-admin (must land in T2)", spoofOk,
                created.has("tenantId") ? 200 : 0);

        // A calculated field in tenant 2 may not read tenant 1's telemetry.
        int cf = send(HttpMethod.POST, "/api/calculatedField", simpleCf(attackerDevice.getId(), device.getId(), "ATTACKER-CF-" + tag),
                t2Admin.token(), null).andReturn().getResponse().getStatus();
        extra("Calculated field in T2 with an argument on the victim device", cf >= 400 && cf < 500, cf);

        // A relation from tenant 2 to tenant 1's device is refused.
        ObjectNode rel = JacksonUtil.newObjectNode();
        rel.set("from", JacksonUtil.valueToTree(attackerDevice.getId()));
        rel.set("to", JacksonUtil.valueToTree(device.getId()));
        rel.put("type", "Contains").put("typeGroup", "COMMON");
        int r = send(HttpMethod.POST, "/api/relation", rel, t2Admin.token(), null).andReturn().getResponse().getStatus();
        extra("Relation from a T2 device to the victim device", DENIED.contains(r), r);

        // Assigning the victim's device to a customer of the second tenant.
        int assign = send(HttpMethod.POST, "/api/customer/" + differentTenantCustomerId.getId() + "/device/" + d, null, t2Admin.token(), null)
                .andReturn().getResponse().getStatus();
        extra("Assign the victim device to a T2 customer", DENIED.contains(assign), assign);

        // Victim's user settings unchanged by the attackers' PUTs.
        JsonNode settings = victimGet("/api/user/settings");
        extra("Victim user settings unchanged after attackers' PUT /api/user/settings",
                ("VICTIM-SETTINGS-" + tag).equals(settings.path("tvtMarker").asText()), 200);
    }

    private void wsProbes(List<Actor> attackers) throws Exception {
        String victimKey = "victimKey" + tag;
        Map<Actor, TvtWsClient> sessions = new LinkedHashMap<>();
        Map<Actor, StringBuilder> requests = new LinkedHashMap<>();
        try {
            for (Actor a : attackers) {
                TvtWsClient ws = TvtWsClient.openAuthenticated(wsPort, a.token());
                sessions.put(a, ws);
                StringBuilder sent = new StringBuilder();
                requests.put(a, sent);
                Map<String, ObjectNode> targeted = new LinkedHashMap<>();
                targeted.put("ENTITY_DATA singleEntity", TvtWsClient.latestCmd(1, TvtWsClient.singleEntity(device.getId()), victimKey));
                targeted.put("ENTITY_DATA entityList", TvtWsClient.latestCmd(2, TvtWsClient.entityList("DEVICE", device.getId().getId()), victimKey));
                targeted.put("TIMESERIES (v1)", TvtWsClient.v1Timeseries(3, device.getId()));
                targeted.put("ATTRIBUTES (v1)", TvtWsClient.v1Attributes(4, device.getId()));
                targeted.put("ALARM_DATA singleEntity", TvtWsClient.alarmData(5, TvtWsClient.singleEntity(device.getId())));
                targeted.put("ENTITY_COUNT singleEntity", TvtWsClient.entityCount(6, TvtWsClient.singleEntity(device.getId())));
                for (Map.Entry<String, ObjectNode> t : targeted.entrySet()) {
                    int cmdId = t.getValue().get("cmdId").asInt();
                    ws.cmds(t.getValue());
                    sent.append(t.getValue());
                    JsonNode reply = ws.awaitCmd(cmdId, 10_000);
                    int code = TvtWsClient.err(reply);
                    report.add("| WS " + t.getKey() + " on the victim device as " + a.name() + " | " + (code == 3 ? "" : "FAIL ")
                            + "error " + code + " |");
                    if (code != 3) {
                        failures.add("ws: " + t.getKey() + " as " + a.name() + " -> " + reply);
                    }
                }
                ObjectNode broadData = TvtWsClient.latestCmd(7, TvtWsClient.entityType("DEVICE"), victimKey);
                ObjectNode broadAlarms = TvtWsClient.alarmData(8, TvtWsClient.entityType("DEVICE"));
                ws.cmds(broadData, broadAlarms);
                sent.append(broadData).append(broadAlarms);
                JsonNode d7 = ws.awaitCmd(7, 10_000);
                JsonNode d8 = ws.awaitCmd(8, 10_000);
                boolean ok = d7 != null && TvtWsClient.err(d7) == 0 && d8 != null && TvtWsClient.err(d8) == 0;
                report.add("| WS broad DEVICE data + alarm subscriptions accepted as " + a.name() + " | " + (ok ? "" : "FAIL ") + "ok |");
                if (!ok) {
                    failures.add("ws: broad subscriptions as " + a.name() + " -> " + d7 + " / " + d8);
                }
            }

            // New victim data while the attackers' broad subscriptions are live.
            send(HttpMethod.POST, "/api/plugins/telemetry/DEVICE/" + device.getId().getId() + "/timeseries/ANY",
                    JacksonUtil.newObjectNode().put(victimKey, 4242), victimToken, null).andExpect(status().isOk());
            ObjectNode alarm = JacksonUtil.newObjectNode();
            alarm.set("originator", JacksonUtil.valueToTree(device.getId()));
            alarm.put("type", "VICTIM-ALARM-" + tag).put("severity", "MAJOR");
            send(HttpMethod.POST, "/api/alarm", alarm, victimToken, null).andExpect(status().isOk());
            Thread.sleep(3000);

            for (Map.Entry<Actor, TvtWsClient> s : sessions.entrySet()) {
                Actor a = s.getKey();
                String frames = s.getValue().all().toString();
                Map<String, String> markers = a.sameTenant() ? customerMarkers : tenantMarkers;
                String leak = findLeak(frames, markers, requests.get(a).toString());
                boolean noValue = !frames.contains("4242");
                boolean ok = leak == null && noValue;
                report.add("| WS frames received by " + a.name() + " carry no victim data | " + (ok ? "" : "FAIL ")
                        + (leak != null ? "leaked " + leak : noValue ? "clean" : "victim value 4242") + " |");
                if (!ok) {
                    failures.add("ws: frames to " + a.name() + " leaked " + (leak != null ? leak : "4242") + ": "
                            + (frames.length() > 400 ? frames.substring(0, 400) : frames));
                }
            }
        } finally {
            for (TvtWsClient ws : sessions.values()) {
                ws.closeBlocking();
            }
        }
    }

    private void extra(String name, boolean ok, int code) {
        report.add("| " + name + " | " + (ok ? "" : "FAIL ") + code + " |");
        if (!ok) {
            failures.add("extra: " + name + " -> HTTP " + code);
        }
    }

    // ---- openapi + report -------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> readOpenApiOperations() throws Exception {
        Path spec = locate("docs/openapi.yaml");
        Map<String, List<String>> ops = new LinkedHashMap<>();
        try (InputStream in = Files.newInputStream(spec)) {
            Map<String, Object> doc = new Yaml().load(in);
            Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
            for (Map.Entry<String, Object> p : paths.entrySet()) {
                Set<String> methods = new LinkedHashSet<>();
                for (String m : ((Map<String, Object>) p.getValue()).keySet()) {
                    if (Set.of("get", "post", "put", "delete", "patch").contains(m)) {
                        methods.add(m);
                        if (Boolean.TRUE.equals(((Map<String, Object>) ((Map<String, Object>) p.getValue()).get(m)).get("x-tvt-served"))) {
                            MARKED_SERVED.add(m.toUpperCase(Locale.ROOT) + " " + p.getKey());
                        }
                    }
                }
                ops.put(p.getKey(), new ArrayList<>(methods));
            }
        }
        assertThat(ops).as("openapi operations").isNotEmpty();
        return ops;
    }

    private static Path locate(String relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 5 && dir != null; i++, dir = dir.getParent()) {
            if (Files.exists(dir.resolve(relative))) {
                return dir.resolve(relative);
            }
        }
        throw new IllegalStateException(relative + " not found above " + Paths.get("").toAbsolutePath());
    }

    private void writeReport(int operations, int servedCount, int probes) throws Exception {
        List<String> out = new ArrayList<>();
        out.add("# Cross-tenant isolation report");
        out.add("");
        out.add("Generated by `TvtCrossTenantIsolationIT`. Operations in docs/openapi.yaml: " + operations
                + "; served by the fork: " + servedCount + "; probes run: " + probes + "; failures: " + failures.size() + ".");
        out.add("");
        out.addAll(report);
        if (!failures.isEmpty()) {
            out.add("");
            out.add("## Failures");
            failures.forEach(f -> out.add("- " + f));
        }
        Path target = Paths.get("target");
        Files.createDirectories(target);
        Files.write(target.resolve("tvt-cross-tenant-report.md"), out);
        out.forEach(line -> org.slf4j.LoggerFactory.getLogger(getClass()).info("[isolation] {}", line));
    }

}
