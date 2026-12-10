// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.widget;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.widget.WidgetType;
import org.thingsboard.server.common.data.widget.WidgetsBundle;
import org.thingsboard.server.dao.widget.WidgetTypeService;
import org.thingsboard.server.dao.widget.WidgetsBundleService;
import org.thingsboard.server.queue.util.AfterStartUp;
import org.thingsboard.server.service.install.InstallScripts;

import java.util.HashSet;
import java.util.Set;

/**
 * Keeps the system widget library inside the approved scope (docs/WIDGETS.md): bundles listed in
 * {@code tvt.widgets.excluded-bundles} (D4 SCADA, Edge, GPIO until decided) are removed from an existing database at
 * start, with the widget types that only they use. Fresh installs never create them (InstallScripts). Idempotent: once
 * the bundles are gone it does nothing. Tenant bundles are never touched.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TvtWidgetScope {

    private final InstallScripts installScripts;
    private final WidgetsBundleService widgetsBundleService;
    private final WidgetTypeService widgetTypeService;

    @AfterStartUp(order = AfterStartUp.REGULAR_SERVICE)
    public void onStartUp() {
        try {
            Result r = apply();
            if (r.bundles() > 0 || r.widgetTypes() > 0) {
                log.info("Widget scope: removed {} excluded system bundle(s) and {} widget type(s)", r.bundles(), r.widgetTypes());
            }
        } catch (RuntimeException e) {
            log.warn("Widget scope cleanup failed; excluded bundles may still be listed", e);
        }
    }

    public record Result(int bundles, int widgetTypes) {
    }

    public Result apply() {
        Set<String> excludedAliases = installScripts.getTvtExcludedBundleAliases();
        if (excludedAliases.isEmpty()) {
            return new Result(0, 0);
        }
        Set<String> excludedFqns = new HashSet<>();
        int bundles = 0;
        for (String alias : excludedAliases) {
            WidgetsBundle bundle = widgetsBundleService.findWidgetsBundleByTenantIdAndAlias(TenantId.SYS_TENANT_ID, alias);
            if (bundle != null) {
                excludedFqns.addAll(widgetTypeService.findWidgetFqnsByWidgetsBundleId(TenantId.SYS_TENANT_ID, bundle.getId()));
                widgetsBundleService.deleteWidgetsBundle(TenantId.SYS_TENANT_ID, bundle.getId());
                bundles++;
            }
        }
        // Types that a patch run may have re-created from the files, even without their bundle
        excludedFqns.addAll(installScripts.getTvtExclusiveExcludedFqns());
        for (WidgetsBundle bundle : widgetsBundleService.findSystemWidgetsBundles(TenantId.SYS_TENANT_ID)) {
            excludedFqns.removeAll(widgetTypeService.findWidgetFqnsByWidgetsBundleId(TenantId.SYS_TENANT_ID, bundle.getId()));
        }
        int types = 0;
        for (String fqn : excludedFqns) {
            WidgetType type = widgetTypeService.findWidgetTypeByTenantIdAndFqn(TenantId.SYS_TENANT_ID, fqn);
            if (type != null) {
                try {
                    widgetTypeService.deleteWidgetType(TenantId.SYS_TENANT_ID, type.getId());
                    types++;
                } catch (RuntimeException e) {
                    log.debug("Widget type {} not removed: {}", fqn, e.getMessage());
                }
            }
        }
        return new Result(bundles, types);
    }
}
