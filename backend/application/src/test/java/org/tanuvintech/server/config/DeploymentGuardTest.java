// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DeploymentGuardTest {

    @Test
    void acceptsSupportedShape() {
        assertThat(DeploymentGuard.check("monolith", "in-memory", "timescale", "TimeScale ")).isEmpty();
    }

    @Test
    void reportsEveryUnsupportedSetting() {
        assertThat(DeploymentGuard.check("tb-core", "kafka", "cassandra", "sql"))
                .hasSize(4)
                .anySatisfy(m -> assertThat(m).contains("TB_SERVICE_TYPE"))
                .anySatisfy(m -> assertThat(m).contains("TB_QUEUE_TYPE"))
                .anySatisfy(m -> assertThat(m).contains("DATABASE_TS_TYPE"))
                .anySatisfy(m -> assertThat(m).contains("DATABASE_TS_LATEST_TYPE"));
    }

    @Test
    void auditLogCannotBeSwitchedOff() {
        java.util.Map<String, String> all = new java.util.HashMap<>();
        DeploymentGuard.AUDITED_TYPES.forEach(t -> all.put(t, "W"));
        all.put("device", "rw");
        assertThat(DeploymentGuard.checkAudit(true, all)).isEmpty();
        assertThat(DeploymentGuard.checkAudit(false, all)).singleElement().asString().contains("AUDIT_LOG_ENABLED");
        all.put("user", "OFF");
        all.remove("notification_rule");
        assertThat(DeploymentGuard.checkAudit(true, all)).hasSize(2)
                .anySatisfy(m -> assertThat(m).contains("user"))
                .anySatisfy(m -> assertThat(m).contains("notification_rule"));
    }

    @Test
    void treatsMissingValuesAsUnsupported() {
        assertThat(DeploymentGuard.check(null, null, null, null)).hasSize(4);
    }
}
