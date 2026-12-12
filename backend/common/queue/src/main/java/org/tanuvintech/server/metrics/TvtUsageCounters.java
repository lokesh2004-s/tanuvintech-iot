// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;
import org.thingsboard.server.common.data.ApiUsageRecordKey;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Platform-wide usage counters for the Prometheus endpoint (M9, docs/OPERATIONS.md "Metrics"): every usage record
 * the server reports for the API usage page (transport messages and data points, stored data points, rule-engine
 * and script executions, emails, alarms ...) also increments {@code tvt_usage_total{key="..."}}. Ingest rate is
 * {@code rate(tvt_usage_total{key="transport_msg_count"}[1m])}. No tenant label, so the series count stays fixed.
 * <p>
 * Registered on Micrometer's global registry, which Spring Boot connects to the Prometheus registry.
 */
public final class TvtUsageCounters {

    private static final Map<ApiUsageRecordKey, Counter> COUNTERS = new EnumMap<>(ApiUsageRecordKey.class);

    static {
        for (ApiUsageRecordKey key : ApiUsageRecordKey.values()) {
            if (key.isCounter()) {
                COUNTERS.put(key, Counter.builder("tvt.usage")
                        .description("Usage records reported for the API usage page, all tenants")
                        .tag("key", key.name().toLowerCase(Locale.ROOT))
                        .register(Metrics.globalRegistry));
            }
        }
    }

    private TvtUsageCounters() {
    }

    public static void count(ApiUsageRecordKey key, long value) {
        Counter c = COUNTERS.get(key);
        if (c != null && value > 0) {
            c.increment(value);
        }
    }
}
