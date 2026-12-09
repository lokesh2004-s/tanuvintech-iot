// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Refuses to start the server outside the supported deployment shape (ARCHITECTURE.md §3, §5, §6):
 * one monolith JVM, the in-process queue, and PostgreSQL + TimescaleDB for telemetry.
 * Set {@code TVT_DEPLOYMENT_GUARD_ENABLED=false} only for upstream compatibility experiments.
 */
@Slf4j
@Component
public class DeploymentGuard {

    @Value("${tvt.deployment-guard.enabled:true}")
    private boolean enabled;
    @Value("${service.type:monolith}")
    private String serviceType;
    @Value("${queue.type:in-memory}")
    private String queueType;
    @Value("${database.ts.type:timescale}")
    private String tsType;
    @Value("${database.ts_latest.type:timescale}")
    private String tsLatestType;

    @PostConstruct
    void verify() {
        if (!enabled) {
            log.warn("Tanuvintech deployment guard is disabled; unsupported configurations will not be rejected.");
            return;
        }
        List<String> problems = check(serviceType, queueType, tsType, tsLatestType);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unsupported Tanuvintech deployment: " + String.join("; ", problems));
        }
        log.info("Tanuvintech deployment: monolith, in-memory queue, TimescaleDB telemetry.");
    }

    /** Returns one message per setting that is outside the supported shape; empty when all are supported. */
    public static List<String> check(String serviceType, String queueType, String tsType, String tsLatestType) {
        List<String> problems = new ArrayList<>();
        if (!is(serviceType, "monolith")) {
            problems.add("TB_SERVICE_TYPE must be monolith (was " + serviceType + ")");
        }
        if (!is(queueType, "in-memory")) {
            problems.add("TB_QUEUE_TYPE must be in-memory (was " + queueType + ")");
        }
        if (!is(tsType, "timescale")) {
            problems.add("DATABASE_TS_TYPE must be timescale (was " + tsType + ")");
        }
        if (!is(tsLatestType, "timescale")) {
            problems.add("DATABASE_TS_LATEST_TYPE must be timescale (was " + tsLatestType + ")");
        }
        return problems;
    }

    private static boolean is(String value, String expected) {
        return value != null && value.trim().toLowerCase(Locale.ROOT).equals(expected);
    }
}
