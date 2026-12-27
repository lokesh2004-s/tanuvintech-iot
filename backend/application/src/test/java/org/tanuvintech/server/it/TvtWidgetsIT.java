// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.tanuvintech.server.widget.TvtWidgetScope;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.widget.WidgetTypeDetails;
import org.thingsboard.server.common.data.widget.WidgetsBundle;
import org.thingsboard.server.dao.widget.WidgetTypeService;
import org.thingsboard.server.dao.widget.WidgetsBundleService;
import org.thingsboard.server.service.install.InstallScripts;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Widget library scope (docs/WIDGETS.md): the in-scope system bundles are installed, the excluded ones (D4 SCADA,
 * Edge, GPIO) are not, an existing database is cleaned at start, and map keys come from the environment only.
 */
@TestPropertySource(properties = {
        "tvt.map.google-api-key=it-google-key",
        "tvt.map.here-api-key=",
        "tvt.map.tile-url=https://tiles.example.com/{z}/{x}/{y}.png",
        "tvt.map.tile-attribution="
})
public class TvtWidgetsIT extends TvtIntegrationTestBase {

    /** docs/WIDGETS.md "In scope". */
    static final Set<String> IN_SCOPE = Set.of("alarm_widgets", "analogue_gauges", "buttons", "cards", "charts",
            "control_widgets", "count_widgets", "date", "digital_gauges", "entity_admin_widgets", "entity_widgets",
            "gateway_widgets", "home_page_widgets", "html_widgets", "input_widgets", "liquid_level_tanks", "maps_v2",
            "navigation_widgets", "status_indicators", "tables");

    @Autowired
    private InstallScripts installScripts;
    @Autowired
    private TvtWidgetScope widgetScope;
    @Autowired
    private WidgetsBundleService widgetsBundleService;
    @Autowired
    private WidgetTypeService widgetTypeService;

    private Set<String> systemAliases() {
        return widgetsBundleService.findSystemWidgetsBundles(TenantId.SYS_TENANT_ID).stream()
                .map(WidgetsBundle::getAlias).collect(Collectors.toSet());
    }

    @Test
    public void installsInScopeBundlesOnlyAndCleansExistingDatabases() throws Exception {
        installScripts.loadSystemWidgets();
        Set<String> aliases = systemAliases();
        Set<String> excluded = installScripts.getTvtExcludedBundleAliases();
        assertThat(excluded).contains("scada_symbols", "edge_widgets", "gpio_widgets");
        assertThat(aliases).as("in-scope bundles").containsAll(IN_SCOPE);
        assertThat(aliases).as("excluded bundles").doesNotContainAnyElementsOf(excluded);
        for (String alias : IN_SCOPE) {
            WidgetsBundle b = widgetsBundleService.findWidgetsBundleByTenantIdAndAlias(TenantId.SYS_TENANT_ID, alias);
            assertThat(widgetTypeService.findWidgetFqnsByWidgetsBundleId(TenantId.SYS_TENANT_ID, b.getId()))
                    .as("widget types of " + alias).isNotEmpty();
        }
        // a widget type listed by an excluded bundle and an in-scope one is kept
        Set<String> inScopeFqns = new java.util.HashSet<>();
        for (String alias : IN_SCOPE) {
            WidgetsBundle b = widgetsBundleService.findWidgetsBundleByTenantIdAndAlias(TenantId.SYS_TENANT_ID, alias);
            inScopeFqns.addAll(widgetTypeService.findWidgetFqnsByWidgetsBundleId(TenantId.SYS_TENANT_ID, b.getId()));
        }
        assertThat(installScripts.getTvtExclusiveExcludedFqns()).doesNotContainAnyElementsOf(inScopeFqns);

        // An older database still has an excluded bundle with its own widget type: removed at start (apply()).
        WidgetsBundle injected = new WidgetsBundle();
        injected.setTenantId(TenantId.SYS_TENANT_ID);
        injected.setAlias("scada_fluid_system");
        injected.setTitle("SCADA fluid system (legacy)");
        injected = widgetsBundleService.saveWidgetsBundle(injected);
        WidgetTypeDetails type = new WidgetTypeDetails();
        type.setTenantId(TenantId.SYS_TENANT_ID);
        type.setFqn("tvt_it_scada_probe");
        type.setName("SCADA probe");
        type.setDescriptor(JacksonUtil.toJsonNode("{\"type\":\"latest\",\"sizeX\":1,\"sizeY\":1,\"templateHtml\":\"\",\"controllerScript\":\"\"}"));
        type = widgetTypeService.saveWidgetType(type);
        widgetTypeService.updateWidgetsBundleWidgetFqns(TenantId.SYS_TENANT_ID, injected.getId(), List.of("tvt_it_scada_probe"));

        TvtWidgetScope.Result r = widgetScope.apply();
        assertThat(r.bundles()).isEqualTo(1);
        assertThat(r.widgetTypes()).isGreaterThanOrEqualTo(1);
        assertThat(systemAliases()).doesNotContain("scada_fluid_system").containsAll(IN_SCOPE);
        assertThat(widgetTypeService.findWidgetTypeByTenantIdAndFqn(TenantId.SYS_TENANT_ID, "tvt_it_scada_probe")).isNull();
        assertThat(widgetScope.apply()).as("idempotent").isEqualTo(new TvtWidgetScope.Result(0, 0));
    }

    @Test
    public void mapKeysComeFromTheEnvironment() throws Exception {
        JsonNode keys = body(send(HttpMethod.GET, "/api/noauth/tvt/map-keys", null, null, null).andExpect(status().isOk()));
        assertThat(keys.path("google").asText()).isEqualTo("it-google-key");
        assertThat(keys.path("here").asText()).isEmpty();
        assertThat(keys.path("tileUrl").asText()).isEqualTo("https://tiles.example.com/{z}/{x}/{y}.png");
        assertThat(keys.path("tileAttribution").asText()).isEqualTo("© OpenStreetMap contributors");
        assertThat(keys.path("extraProviders").asText()).isEmpty();
    }

    /** The upstream public Google/HERE keys are gone from the shipped widget definitions (OpenStreetMap needs none). */
    @Test
    public void noUpstreamMapKeysInSystemWidgets() throws Exception {
        Pattern google = Pattern.compile("AIza[0-9A-Za-z_\\-]{35}");
        Pattern here = Pattern.compile("kVXykx[0-9A-Za-z_\\-]{20,}"); // prefix of the upstream HERE key
        try (Stream<Path> files = Files.list(installScripts.getWidgetTypesDir())) {
            List<String> offenders = files.filter(p -> {
                try {
                    String s = Files.readString(p);
                    return google.matcher(s).find() || here.matcher(s).find();
                } catch (Exception e) {
                    return true;
                }
            }).map(p -> p.getFileName().toString()).toList();
            assertThat(offenders).isEmpty();
        }
    }

}
