// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.tanuvintech.common.security.DeviceAccessTokens;
import org.tanuvintech.server.dao.device.DeviceTokenRevealStore;
import org.tanuvintech.server.device.DeviceTokenHashMigration;
import org.tanuvintech.server.device.DeviceTokenPresenter;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.DeviceProfileProvisionType;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.asset.AssetProfile;
import org.thingsboard.server.common.data.device.credentials.ProvisionDeviceCredentialsData;
import org.thingsboard.server.common.data.device.profile.AllowCreateNewDevicesDeviceProfileProvisionConfiguration;
import org.thingsboard.server.common.data.device.profile.CheckPreProvisionedDevicesDeviceProfileProvisionConfiguration;
import org.thingsboard.server.common.data.device.profile.ProvisionDeviceProfileCredentials;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;
import org.thingsboard.server.common.msg.EncryptionUtil;
import org.thingsboard.server.dao.device.DeviceCredentialsService;
import org.thingsboard.server.dao.device.provision.ProvisionRequest;
import org.thingsboard.server.dao.device.provision.ProvisionResponse;
import org.thingsboard.server.dao.device.provision.ProvisionResponseStatus;
import org.thingsboard.server.dao.device.DeviceProvisionService;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M3 entities parity (docs/ARCHITECTURE.md §4 "entities", §11 M3) through the HTTP API.
 * <p>
 * Part 1 proves the device access-token design (LEDGER tvt_m2_device_token_hashing, L086–L088, L193):
 * hashed at rest, looked up by hash, shown once to the user who set it, masked otherwise, kept on a round trip of
 * the mask, migrated from plain text, and still delivered to devices by provisioning (D8).
 * Part 2 exercises the M3 REST rows of devices, profiles, assets, customers, users, relations and attributes,
 * including server-side validation. Each test names the LEDGER rows it covers.
 */
public class TvtEntitiesParityIT extends TvtIntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DeviceCredentialsService deviceCredentialsService;
    @Autowired
    private DeviceTokenRevealStore revealStore;
    @Autowired
    private DeviceTokenHashMigration migration;
    @Autowired
    private DeviceProvisionService deviceProvisionService;

    private String tag;

    @Before
    public void setUpTag() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 8);
        loginTenantAdmin();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private String storedCredentialsId(UUID deviceId) {
        return jdbcTemplate.queryForObject("SELECT credentials_id FROM device_credentials WHERE device_id = ?", String.class, deviceId);
    }

    private Device newDevice(String name, String accessTokenParam) throws Exception {
        Device d = new Device();
        d.setName(name);
        d.setType("default");
        return accessTokenParam == null ? doPost("/api/device", d, Device.class)
                : doPost("/api/device?accessToken=" + accessTokenParam, d, Device.class);
    }

    private DeviceCredentials credentials(Device device) throws Exception {
        return doGet("/api/device/" + device.getId().getId() + "/credentials", DeviceCredentials.class);
    }

    private String connectivity(Device device) throws Exception {
        return JacksonUtil.toString(body(send(HttpMethod.GET, "/api/device-connectivity/" + device.getId().getId(), null, token, null)
                .andExpect(status().isOk())));
    }

    private void acknowledge(Device device) throws Exception {
        send(HttpMethod.DELETE, "/api/device/" + device.getId().getId() + "/credentials/reveal", null, token, null)
                .andExpect(status().isNoContent());
    }

    private int postStatus(String url, Object body) throws Exception {
        return send(HttpMethod.POST, url, body, token, null).andReturn().getResponse().getStatus();
    }

    // ---- part 1: device access tokens -------------------------------------------------------------------------

    /** tvt_m2_device_token_hashing, L085, L088, L193: generated token stored as SHA-256, shown to its creator only. */
    @Test
    public void generatedTokenIsHashedAtRestAndShownOnlyToItsCreator() throws Exception {
        Device device = newDevice("tok-gen-" + tag, null);
        String stored = storedCredentialsId(device.getUuidId());
        assertThat(stored).startsWith("h1$");

        DeviceCredentials shown = credentials(device);
        String plain = shown.getCredentialsId();
        assertThat(plain).hasSize(DeviceAccessTokens.GENERATED_LENGTH).matches("[A-Za-z0-9]+");
        assertThat(DeviceAccessTokens.hash(plain)).isEqualTo(stored);

        // the transport path (MQTT user name / HTTP path token) finds the device by the presented plaintext only
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(plain).getDeviceId()).isEqualTo(device.getId());
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(stored)).as("the stored hash is not a token").isNull();

        // another tenant administrator sees only the mask, never the plaintext or the hash
        User other = new User();
        other.setAuthority(Authority.TENANT_ADMIN);
        other.setTenantId(tenantId);
        other.setEmail("second-admin-" + tag + "@example.com");
        createUserAndLogin(other, "Second-Admin-42!");
        DeviceCredentials masked = credentials(device);
        assertThat(masked.getCredentialsId()).isEqualTo(DeviceAccessTokens.mask(stored)).startsWith("tvt-hidden:").doesNotContain(plain);
        assertThat(connectivity(device)).contains(DeviceTokenPresenter.PLACEHOLDER).doesNotContain(plain).doesNotContain("h1$")
                .doesNotContain(DeviceAccessTokens.SENTINEL);
        // and cannot end the creator's window
        acknowledge(device);
        loginTenantAdmin();
        assertThat(credentials(device).getCredentialsId()).isEqualTo(plain);
    }

    /** L086, L088: shown once — after the creator acknowledges, the API returns only the mask and placeholder. */
    @Test
    public void tokenIsShownOnceUntilAcknowledged() throws Exception {
        Device device = newDevice("tok-once-" + tag, null);
        String plain = credentials(device).getCredentialsId();
        String commands = connectivity(device);
        assertThat(commands).contains(plain).doesNotContain(DeviceAccessTokens.SENTINEL).doesNotContain("h1$");

        acknowledge(device);

        assertThat(credentials(device).getCredentialsId()).startsWith(DeviceAccessTokens.MASK_PREFIX);
        assertThat(connectivity(device)).contains(DeviceTokenPresenter.PLACEHOLDER).doesNotContain(plain);
        // still a working token for the device
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(plain)).isNotNull();
    }

    /** L088 (POST /api/device/credentials): mask keeps the token; bad tokens 400; a new token replaces the old one. */
    @Test
    public void credentialsUpdateKeepsMaskValidatesAndReplaces() throws Exception {
        Device device = newDevice("tok-upd-" + tag, "initial-token-" + tag);
        String first = "initial-token-" + tag;
        acknowledge(device);
        DeviceCredentials masked = credentials(device);
        String storedBefore = storedCredentialsId(device.getUuidId());

        // round trip of the mask (what the "Manage credentials" dialog sends when unchanged)
        DeviceCredentials kept = doPost("/api/device/credentials", masked, DeviceCredentials.class);
        assertThat(storedCredentialsId(device.getUuidId())).isEqualTo(storedBefore);
        assertThat(kept.getCredentialsId()).isEqualTo(masked.getCredentialsId());
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(first)).isNotNull();

        // validation: too short, unsafe characters, a stored-hash lookalike, another device's mask
        for (String bad : new String[]{"short", "has space in the token!", "h1$" + "x".repeat(43), "tvt-hidden:AAAAAAAA"}) {
            DeviceCredentials c = new DeviceCredentials(masked);
            c.setCredentialsId(bad);
            assertThat(postStatus("/api/device/credentials", c)).as(bad).isEqualTo(400);
        }
        assertThat(storedCredentialsId(device.getUuidId())).isEqualTo(storedBefore);

        // replacing: the response shows the new token once; the old one stops working
        String second = "replacement-token-" + tag;
        DeviceCredentials c = credentials(device); // fresh copy: the round trip above bumped the version
        c.setCredentialsId(second);
        DeviceCredentials saved = doPost("/api/device/credentials", c, DeviceCredentials.class);
        assertThat(saved.getCredentialsId()).isEqualTo(second);
        assertThat(storedCredentialsId(device.getUuidId())).isEqualTo(DeviceAccessTokens.hash(second));
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(first)).isNull();
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(second)).isNotNull();

        // a token already used by another device is refused
        Device other = newDevice("tok-dup-" + tag, null);
        DeviceCredentials dup = credentials(other);
        dup.setCredentialsId(second);
        assertThat(postStatus("/api/device/credentials", dup)).isEqualTo(400);
    }

    /** L087 (POST /api/device-with-credentials): the token the wizard sent is hashed and shown back to its creator. */
    @Test
    public void deviceWithCredentialsHashesTheChosenToken() throws Exception {
        String chosen = "wizard-token-" + tag + "-abc";
        ObjectNode body = JacksonUtil.newObjectNode();
        body.set("device", JacksonUtil.newObjectNode().put("name", "tok-wiz-" + tag).put("type", "default"));
        body.set("credentials", JacksonUtil.newObjectNode().put("credentialsType", "ACCESS_TOKEN").put("credentialsId", chosen));
        Device device = readResponse(send(HttpMethod.POST, "/api/device-with-credentials", body, token, null).andExpect(status().isOk()), Device.class);
        assertThat(storedCredentialsId(device.getUuidId())).isEqualTo(DeviceAccessTokens.hash(chosen));
        assertThat(credentials(device).getCredentialsId()).isEqualTo(chosen);

        ObjectNode badBody = body.deepCopy();
        ((ObjectNode) badBody.get("device")).put("name", "tok-wiz-bad-" + tag);
        ((ObjectNode) badBody.get("credentials")).put("credentialsId", "tiny");
        assertThat(postStatus("/api/device-with-credentials", badBody)).isEqualTo(400);
    }

    /** D2 gateways: the generated docker-compose carries the token once, then the placeholder; never the hash. */
    @Test
    public void gatewayDockerComposeShowsTokenOnce() throws Exception {
        Device gw = new Device();
        gw.setName("tok-gw-" + tag);
        gw.setType("default");
        gw.setAdditionalInfo(JacksonUtil.newObjectNode().put(DataConstants.GATEWAY_PARAMETER, true));
        gw = doPost("/api/device", gw, Device.class);
        String plain = credentials(gw).getCredentialsId();
        String url = "/api/device-connectivity/gateway-launch/" + gw.getId().getId() + "/docker-compose/download";

        MvcResult first = send(HttpMethod.GET, url, null, token, null).andExpect(status().isOk()).andReturn();
        String yml = new String(first.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(yml).contains(plain).doesNotContain("h1$").doesNotContain(DeviceAccessTokens.SENTINEL);

        acknowledge(gw);
        MvcResult second = send(HttpMethod.GET, url, null, token, null).andExpect(status().isOk()).andReturn();
        String yml2 = new String(second.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(yml2).contains(DeviceTokenPresenter.PLACEHOLDER).doesNotContain(plain).doesNotContain("h1$");
    }

    /** Upgrade path: plain-text tokens written before M3 are hashed on start; the device keeps its token. */
    @Test
    public void migrationHashesLegacyPlainTokens() throws Exception {
        Device device = newDevice("tok-legacy-" + tag, null);
        String legacy = "legacy-plain-token-" + tag;
        jdbcTemplate.update("UPDATE device_credentials SET credentials_id = ? WHERE device_id = ?", legacy, device.getUuidId());

        assertThat(migration.migrate()).isGreaterThanOrEqualTo(1);
        assertThat(storedCredentialsId(device.getUuidId())).isEqualTo(DeviceAccessTokens.hash(legacy));
        assertThat(migration.migrate()).as("idempotent").isZero();
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(legacy).getDeviceId()).isEqualTo(device.getId());
    }

    /** D8, L252: provisioning by profile key/secret still returns a usable token to the device. */
    @Test
    public void provisioningReturnsThePlainTokenToTheDevice() throws Exception {
        DeviceProfile profile = createDeviceProfile("prov-new-" + tag);
        profile.setProvisionType(DeviceProfileProvisionType.ALLOW_CREATE_NEW_DEVICES);
        profile.setProvisionDeviceKey("prov-key-" + tag);
        profile.getProfileData().setProvisionConfiguration(new AllowCreateNewDevicesDeviceProfileProvisionConfiguration("prov-secret-" + tag));
        profile = doPost("/api/deviceProfile", profile, DeviceProfile.class);

        // device lets the server generate the token
        ProvisionResponse generated = deviceProvisionService.provisionDevice(new ProvisionRequest("prov-dev-a-" + tag, DeviceCredentialsType.ACCESS_TOKEN,
                new ProvisionDeviceCredentialsData(null, null, null, null, null),
                new ProvisionDeviceProfileCredentials("prov-key-" + tag, "prov-secret-" + tag), false));
        assertThat(generated.getResponseStatus()).isEqualTo(ProvisionResponseStatus.SUCCESS);
        String token1 = generated.getDeviceCredentials().getCredentialsId();
        assertThat(token1).doesNotStartWith("h1$").hasSize(DeviceAccessTokens.GENERATED_LENGTH);
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(token1)).isNotNull();

        // device brings its own token
        String own = "device-own-token-" + tag;
        ProvisionResponse chosen = deviceProvisionService.provisionDevice(new ProvisionRequest("prov-dev-b-" + tag, DeviceCredentialsType.ACCESS_TOKEN,
                new ProvisionDeviceCredentialsData(own, null, null, null, null),
                new ProvisionDeviceProfileCredentials("prov-key-" + tag, "prov-secret-" + tag), false));
        assertThat(chosen.getDeviceCredentials().getCredentialsId()).isEqualTo(own);
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(own)).isNotNull();

        // pre-provisioned: the admin's token can't be read back, so the device gets a fresh one and the old one ends
        DeviceProfile pre = createDeviceProfile("prov-pre-" + tag);
        pre.setProvisionType(DeviceProfileProvisionType.CHECK_PRE_PROVISIONED_DEVICES);
        pre.setProvisionDeviceKey("pre-key-" + tag);
        pre.getProfileData().setProvisionConfiguration(new CheckPreProvisionedDevicesDeviceProfileProvisionConfiguration("pre-secret-" + tag));
        pre = doPost("/api/deviceProfile", pre, DeviceProfile.class);
        Device preDevice = new Device();
        preDevice.setName("prov-dev-pre-" + tag);
        preDevice.setDeviceProfileId(pre.getId());
        String adminToken = "admin-set-token-" + tag;
        preDevice = doPost("/api/device?accessToken=" + adminToken, preDevice, Device.class);
        ProvisionResponse fresh = deviceProvisionService.provisionDevice(new ProvisionRequest(preDevice.getName(), DeviceCredentialsType.ACCESS_TOKEN,
                new ProvisionDeviceCredentialsData(null, null, null, null, null),
                new ProvisionDeviceProfileCredentials("pre-key-" + tag, "pre-secret-" + tag), false));
        String token3 = fresh.getDeviceCredentials().getCredentialsId();
        assertThat(token3).isNotEqualTo(adminToken).doesNotStartWith("h1$");
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(token3).getDeviceId()).isEqualTo(preDevice.getId());
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(adminToken)).isNull();
        assertThat(revealStore.peek(preDevice.getUuidId(), tenantAdminUserId())).as("not left for the UI").isNull();
    }

    /** Non-token credentials keep CE behaviour (X.509 hash and MQTT basic ids are looked up as computed). */
    @Test
    public void mqttBasicCredentialsStillWork() throws Exception {
        Device device = newDevice("mqtt-basic-" + tag, null);
        DeviceCredentials c = credentials(device);
        c.setCredentialsType(DeviceCredentialsType.MQTT_BASIC);
        c.setCredentialsId(null);
        c.setCredentialsValue(JacksonUtil.newObjectNode().put("clientId", "cid-" + tag).put("userName", "user-" + tag).put("password", "pw-" + tag).toString());
        DeviceCredentials saved = doPost("/api/device/credentials", c, DeviceCredentials.class);
        assertThat(saved.getCredentialsType()).isEqualTo(DeviceCredentialsType.MQTT_BASIC);
        String id = EncryptionUtil.getSha3Hash("|", "cid-" + tag, "user-" + tag);
        assertThat(deviceCredentialsService.findDeviceCredentialsByCredentialsId(id)).isNotNull();
    }

    private UUID tenantAdminUserId() throws Exception {
        return doGet("/api/auth/user", User.class).getUuidId();
    }

    // ---- part 2: M3 REST rows -----------------------------------------------------------------------------------

    /** L091–L096 device profiles, L085/L089/L090 devices, L065–L069 assets and asset profiles, with validation. */
    @Test
    public void devicesProfilesAndAssets() throws Exception {
        DeviceProfile dp = doPost("/api/deviceProfile", createDeviceProfile("dp-" + tag), DeviceProfile.class);
        assertThat(doGet("/api/deviceProfile/" + dp.getId().getId(), DeviceProfile.class).getName()).isEqualTo("dp-" + tag);
        assertThat(body(send(HttpMethod.GET, "/api/deviceProfileInfo/" + dp.getId().getId(), null, token, null).andExpect(status().isOk())).get("name").asText()).isEqualTo("dp-" + tag);
        assertThat(body(send(HttpMethod.GET, "/api/deviceProfileInfo/default", null, token, null).andExpect(status().isOk())).get("name").asText()).isEqualTo("default");
        assertThat(body(send(HttpMethod.GET, "/api/deviceProfileInfos?pageSize=50&page=0&textSearch=dp-" + tag, null, token, null).andExpect(status().isOk())).get("totalElements").asInt()).isEqualTo(1);
        assertThat(body(send(HttpMethod.GET, "/api/deviceProfiles?pageSize=50&page=0&textSearch=dp-" + tag, null, token, null).andExpect(status().isOk())).get("totalElements").asInt()).isEqualTo(1);
        assertThat(postStatus("/api/deviceProfile", JacksonUtil.newObjectNode().put("name", ""))).isEqualTo(400);

        Device d = new Device();
        d.setName("dev-" + tag);
        d.setLabel("Label " + tag);
        d.setDeviceProfileId(dp.getId());
        d = doPost("/api/device", d, Device.class);
        JsonNode info = body(send(HttpMethod.GET, "/api/device/info/" + d.getId().getId(), null, token, null).andExpect(status().isOk()));
        assertThat(info.get("deviceProfileName").asText()).isEqualTo("dp-" + tag);
        assertThat(body(send(HttpMethod.GET, "/api/tenant/deviceInfos?pageSize=50&page=0&textSearch=dev-" + tag, null, token, null).andExpect(status().isOk())).get("totalElements").asInt()).isEqualTo(1);
        assertThat(postStatus("/api/device", JacksonUtil.newObjectNode().put("name", ""))).isEqualTo(400);

        AssetProfile ap = doPost("/api/assetProfile", createAssetProfile("ap-" + tag), AssetProfile.class);
        assertThat(body(send(HttpMethod.GET, "/api/assetProfileInfo/" + ap.getId().getId(), null, token, null).andExpect(status().isOk())).get("name").asText()).isEqualTo("ap-" + tag);
        assertThat(body(send(HttpMethod.GET, "/api/assetProfileInfo/default", null, token, null).andExpect(status().isOk())).get("name").asText()).isEqualTo("default");
        Asset a = new Asset();
        a.setName("asset-" + tag);
        a.setAssetProfileId(ap.getId());
        a = doPost("/api/asset", a, Asset.class);
        assertThat(body(send(HttpMethod.GET, "/api/asset/info/" + a.getId().getId(), null, token, null).andExpect(status().isOk())).get("assetProfileName").asText()).isEqualTo("ap-" + tag);
        assertThat(body(send(HttpMethod.GET, "/api/tenant/assetInfos?pageSize=50&page=0&textSearch=asset-" + tag, null, token, null).andExpect(status().isOk())).get("totalElements").asInt()).isEqualTo(1);
        assertThat(postStatus("/api/asset", JacksonUtil.newObjectNode().put("name", ""))).isEqualTo(400);
    }

    /** F6, L077–L079 customers, L119–L121/L124/L128 users and the activation link, with validation. */
    @Test
    public void customersAndUsers() throws Exception {
        Customer c = new Customer();
        c.setTitle("cust-" + tag);
        c.setEmail("cust-" + tag + "@example.com");
        c = doPost("/api/customer", c, Customer.class);
        assertThat(body(send(HttpMethod.GET, "/api/customer/" + c.getId().getId(), null, token, null).andExpect(status().isOk())).get("title").asText()).isEqualTo("cust-" + tag);
        assertThat(body(send(HttpMethod.GET, "/api/customers?pageSize=50&page=0&textSearch=cust-" + tag, null, token, null).andExpect(status().isOk())).get("totalElements").asInt()).isEqualTo(1);
        assertThat(postStatus("/api/customer", JacksonUtil.newObjectNode().put("title", ""))).isEqualTo(400);
        assertThat(postStatus("/api/customer", JacksonUtil.newObjectNode().put("title", "bad-mail-" + tag).put("email", "not-an-email"))).isEqualTo(400);

        User u = new User();
        u.setAuthority(Authority.CUSTOMER_USER);
        u.setTenantId(tenantId);
        u.setCustomerId(c.getId());
        u.setEmail("user-" + tag + "@example.com");
        u.setFirstName("First");
        u.setLastName("Last");
        u = doPost("/api/user?sendActivationMail=false", u, User.class);
        assertThat(doGet("/api/user/" + u.getId().getId(), User.class).getEmail()).isEqualTo("user-" + tag + "@example.com");
        assertThat(body(send(HttpMethod.GET, "/api/user/" + u.getId().getId(), null, token, null).andExpect(status().isOk())).get("customerId").get("id").asText()).isEqualTo(c.getId().getId().toString());
        assertThat(body(send(HttpMethod.GET, "/api/users?pageSize=50&page=0&textSearch=user-" + tag, null, token, null).andExpect(status().isOk())).get("totalElements").asInt()).isEqualTo(1);
        JsonNode link = body(send(HttpMethod.GET, "/api/user/" + u.getId().getId() + "/activationLinkInfo", null, token, null).andExpect(status().isOk()));
        assertThat(link.get("value").asText()).contains("/api/noauth/activate?activateToken=");
        assertThat(link.get("ttlMs").asLong()).isPositive();

        ObjectNode badUser = JacksonUtil.newObjectNode().put("authority", "CUSTOMER_USER").put("email", "not-an-email");
        badUser.set("customerId", JacksonUtil.valueToTree(c.getId()));
        assertThat(postStatus("/api/user?sendActivationMail=false", badUser)).isEqualTo(400);
        ObjectNode dupUser = JacksonUtil.newObjectNode().put("authority", "CUSTOMER_USER").put("email", "user-" + tag + "@example.com");
        dupUser.set("customerId", JacksonUtil.valueToTree(c.getId()));
        assertThat(postStatus("/api/user?sendActivationMail=false", dupUser)).isEqualTo(400);

        // a customer user sees only its own customer's devices, and not the tenant's customers (D11)
        Device mine = newDevice("dev-mine-" + tag, null);
        newDevice("dev-other-" + tag, null);
        send(HttpMethod.POST, "/api/customer/" + c.getId().getId() + "/device/" + mine.getId().getId(), null, token, null).andExpect(status().isOk());
        User cu = new User();
        cu.setAuthority(Authority.CUSTOMER_USER);
        cu.setTenantId(tenantId);
        cu.setCustomerId(c.getId());
        cu.setEmail("cu-" + tag + "@example.com");
        createUserAndLogin(cu, "Customer-pass-" + tag);
        JsonNode visible = body(send(HttpMethod.GET, "/api/customer/" + c.getId().getId() + "/deviceInfos?pageSize=50&page=0&textSearch=dev-", null, token, null).andExpect(status().isOk()));
        assertThat(visible.get("totalElements").asInt()).isEqualTo(1);
        assertThat(visible.get("data").get(0).get("name").asText()).isEqualTo("dev-mine-" + tag);
        assertThat(send(HttpMethod.GET, "/api/customers?pageSize=50&page=0", null, token, null).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(body(send(HttpMethod.GET, "/api/users?pageSize=50&page=0", null, token, null).andExpect(status().isOk())).get("totalElements").asInt()).isEqualTo(2);
        loginTenantAdmin();
    }

    /** L107, L162, L203 relations and L204 attributes on a device (the drawer's Relations and Attributes tabs). */
    @Test
    public void relationsAndAttributes() throws Exception {
        Device d = newDevice("rel-dev-" + tag, null);
        AssetProfile ap = doPost("/api/assetProfile", createAssetProfile("rel-ap-" + tag), AssetProfile.class);
        Asset a = new Asset();
        a.setName("rel-asset-" + tag);
        a.setAssetProfileId(ap.getId());
        a = doPost("/api/asset", a, Asset.class);

        ObjectNode relation = JacksonUtil.newObjectNode().put("type", "Contains").put("typeGroup", "COMMON");
        relation.set("from", JacksonUtil.valueToTree(a.getId()));
        relation.set("to", JacksonUtil.valueToTree(d.getId()));
        send(HttpMethod.POST, "/api/relation", relation, token, null).andExpect(status().isOk());
        JsonNode infos = body(send(HttpMethod.GET, "/api/relations/info?fromId=" + a.getId().getId() + "&fromType=ASSET", null, token, null).andExpect(status().isOk()));
        assertThat(infos).hasSize(1);
        assertThat(infos.get(0).get("toName").asText()).isEqualTo("rel-dev-" + tag);
        ObjectNode badRelation = relation.deepCopy();
        badRelation.put("type", "");
        assertThat(postStatus("/api/relation", badRelation)).isEqualTo(400);

        String attrs = "/api/plugins/telemetry/DEVICE/" + d.getId().getId();
        send(HttpMethod.POST, attrs + "/attributes/SERVER_SCOPE", JacksonUtil.newObjectNode().put("location", "Chennai").put("floor", 3), token, null)
                .andExpect(status().isOk());
        send(HttpMethod.POST, attrs + "/attributes/SHARED_SCOPE", JacksonUtil.newObjectNode().put("targetTemp", 21.5), token, null)
                .andExpect(status().isOk());
        JsonNode server = body(send(HttpMethod.GET, attrs + "/values/attributes/SERVER_SCOPE?keys=location,floor", null, token, null).andExpect(status().isOk()));
        assertThat(server).hasSize(2);
        JsonNode shared = body(send(HttpMethod.GET, attrs + "/values/attributes/SHARED_SCOPE", null, token, null).andExpect(status().isOk()));
        assertThat(shared.toString()).contains("targetTemp");
        assertThat(send(HttpMethod.POST, attrs + "/attributes/NOT_A_SCOPE", JacksonUtil.newObjectNode().put("x", 1), token, null)
                .andReturn().getResponse().getStatus()).isEqualTo(400);
    }

}
