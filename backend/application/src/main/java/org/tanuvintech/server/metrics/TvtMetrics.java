// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.metrics;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.binder.system.DiskSpaceMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tanuvintech.server.transport.IngestGate;
import org.tanuvintech.server.ws.TvtWsLimits;

import java.io.File;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Tanuvintech gauges for the Prometheus endpoint (M9, docs/OPERATIONS.md "Metrics"). Next to Spring Boot's JVM,
 * process and HikariCP pool metrics ({@code hikaricp_connections_*}) and the {@link TvtUsageCounters}:
 * <ul>
 *   <li>{@code tvt_ingest_queue_depth} / {@code _capacity}: messages waiting in the in-process queue (ARCHITECTURE.md §6);</li>
 *   <li>{@code tvt_ingest_gate_closed}: 1 while MQTT reads are paused and the HTTP device API answers 429;</li>
 *   <li>{@code tvt_ingest_http_rejected_total}, {@code tvt_ingest_mqtt_pauses_total}, {@code tvt_ingest_gate_closed_events_total};</li>
 *   <li>{@code tvt_ws_sessions}, {@code tvt_ws_subscriptions}: open WebSocket sessions and subscriptions;</li>
 *   <li>{@code tvt_db_size_bytes}, {@code tvt_db_telemetry_size_bytes}: database and ts_kv hypertable size (queried at most
 *       once per {@code tvt.metrics.db-size-cache-seconds});</li>
 *   <li>{@code disk_free_bytes} / {@code disk_total_bytes} per {@code path} for {@code tvt.metrics.disk-paths}.</li>
 * </ul>
 */
@Slf4j
@Component
public class TvtMetrics implements MeterBinder {

    private final IngestGate ingestGate;
    private final TvtWsLimits wsLimits;
    private final JdbcTemplate jdbc;
    private final String[] diskPaths;
    private final long dbCacheMillis;

    private volatile long dbCheckedAt;
    private volatile double dbSize = Double.NaN;
    private volatile double tsSize = Double.NaN;

    @Autowired
    public TvtMetrics(@Autowired(required = false) IngestGate ingestGate,
                      @Autowired(required = false) TvtWsLimits wsLimits,
                      JdbcTemplate jdbc,
                      @Value("${tvt.metrics.disk-paths:/data,/tmp}") String diskPaths,
                      @Value("${tvt.metrics.db-size-cache-seconds:60}") long dbCacheSeconds) {
        this.ingestGate = ingestGate;
        this.wsLimits = wsLimits;
        this.jdbc = jdbc;
        this.diskPaths = Arrays.stream(diskPaths.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        this.dbCacheMillis = TimeUnit.SECONDS.toMillis(Math.max(5, dbCacheSeconds));
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        if (ingestGate != null) {
            Gauge.builder("tvt.ingest.queue.depth", ingestGate, IngestGate::getBacklog)
                    .description("Messages waiting in the in-process ingest queue").register(registry);
            Gauge.builder("tvt.ingest.queue.capacity", ingestGate, IngestGate::getCapacity)
                    .description("Ingest queue size at which the device transports apply back-pressure").register(registry);
            Gauge.builder("tvt.ingest.gate.closed", ingestGate, g -> g.isClosed() ? 1 : 0)
                    .description("1 while MQTT reads are paused and the HTTP device API answers 429").register(registry);
            FunctionCounter.builder("tvt.ingest.http.rejected", ingestGate, IngestGate::getHttpRejected)
                    .description("HTTP device API requests answered 429 by back-pressure").register(registry);
            FunctionCounter.builder("tvt.ingest.mqtt.pauses", ingestGate, IngestGate::getMqttPauses)
                    .description("MQTT connections paused by back-pressure").register(registry);
            FunctionCounter.builder("tvt.ingest.gate.closed.events", ingestGate, IngestGate::getClosedEvents)
                    .description("Times the ingest queue filled up").register(registry);
        }
        if (wsLimits != null) {
            Gauge.builder("tvt.ws.sessions", wsLimits, TvtWsLimits::totalSessions)
                    .description("Open WebSocket sessions (users and public viewers)").register(registry);
            Gauge.builder("tvt.ws.subscriptions", wsLimits, TvtWsLimits::totalSubscriptions)
                    .description("Active WebSocket subscriptions").register(registry);
        }
        Gauge.builder("tvt.db.size", this, m -> m.refreshDb() ? m.dbSize : m.dbSize).baseUnit("bytes")
                .description("PostgreSQL database size").register(registry);
        Gauge.builder("tvt.db.telemetry.size", this, m -> m.refreshDb() ? m.tsSize : m.tsSize).baseUnit("bytes")
                .description("ts_kv hypertable size, compressed chunks included").register(registry);
        for (String path : diskPaths) {
            File f = new File(path);
            if (f.isDirectory()) {
                new DiskSpaceMetrics(f).bindTo(registry);
            } else {
                log.info("Metrics: disk path {} does not exist, not reported", path);
            }
        }
    }

    /** Re-reads the sizes when the cached values are older than the cache time. Always returns true. */
    boolean refreshDb() {
        long now = System.currentTimeMillis();
        if (now - dbCheckedAt < dbCacheMillis) {
            return true;
        }
        dbCheckedAt = now;
        try {
            Long db = jdbc.queryForObject("select pg_database_size(current_database())", Long.class);
            dbSize = db == null ? Double.NaN : db;
            Long ts = jdbc.queryForObject("select case when to_regclass('ts_kv') is null then null"
                    + " when exists (select 1 from pg_extension where extname = 'timescaledb')"
                    + " and exists (select 1 from timescaledb_information.hypertables where hypertable_name = 'ts_kv')"
                    + " then hypertable_size('ts_kv') else pg_total_relation_size('ts_kv') end", Long.class);
            tsSize = ts == null ? Double.NaN : ts;
        } catch (Exception e) {
            log.debug("Metrics: database size query failed: {}", e.getMessage());
            dbSize = Double.NaN;
            tsSize = Double.NaN;
        }
        return true;
    }
}
