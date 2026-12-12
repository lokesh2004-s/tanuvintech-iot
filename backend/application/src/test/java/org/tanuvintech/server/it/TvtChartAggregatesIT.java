// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.tanuvintech.server.dao.timeseries.TvtTelemetryAggregates;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.kv.Aggregation;
import org.thingsboard.server.dao.model.sqlts.timescale.ts.TimescaleTsKvEntity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M10 (LEDGER tvt_m9_cagg_not_queried): charts over more than the raw retention read the hourly and daily continuous
 * aggregates. Unlike the other suites this one runs the production telemetry storage: the TimescaleDB time-series DAO on
 * a hypertable, with the aggregate views and the delete function taken from deploy/server/sql/tvt-timescale-policies.sql.
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:tc:timescaledb:2.32.3-pg16:///tvt_charts?TC_DAEMON=true&TC_TMPFS=/testtmpfs:rw&?TC_INITFUNCTION=org.thingsboard.server.dao.TimescaleSqlInitializer::initDb",
        "database.ts.type=timescale",
        "database.ts_latest.type=timescale"
})
public class TvtChartAggregatesIT extends TvtIntegrationTestBase {

    private static final long HOUR = 3_600_000L;
    private static final long DAY = 24 * HOUR;

    @Autowired
    private JdbcTemplate jdbc;

    private Device device;
    private long now;

    @Before
    public void setUpHypertable() throws Exception {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('ts_kv_1h') is not null", Boolean.class))) {
            jdbc.execute("create extension if not exists timescaledb");
            jdbc.execute("select create_hypertable('ts_kv', 'ts', chunk_time_interval => 86400000::bigint, if_not_exists => true, migrate_data => true)");
            jdbc.execute("create or replace function tvt_unix_now_ms() returns bigint language sql stable as $$ select (extract(epoch from now()) * 1000)::bigint $$");
            jdbc.execute("select set_integer_now_func('ts_kv', 'tvt_unix_now_ms', replace_if_exists => true)");
            String sql = Files.readString(Path.of("..", "..", "deploy", "server", "sql", "tvt-timescale-policies.sql")).replace("\r\n", "\n");
            String views = sql.substring(sql.indexOf("CREATE MATERIALIZED VIEW IF NOT EXISTS ts_kv_1h"), sql.indexOf("\\endif"));
            for (String statement : views.split("(?<=WITH NO DATA);")) {
                if (!statement.isBlank()) {
                    jdbc.execute(statement);
                }
            }
            int fn = sql.indexOf("CREATE OR REPLACE FUNCTION tvt_delete_aggregates");
            jdbc.execute(sql.substring(fn, sql.indexOf("\n$$;", fn) + 4));
        }
        now = System.currentTimeMillis();
        loginTenantAdmin();
        Device d = new Device();
        d.setName("chart-" + UUID.randomUUID());
        d.setType("default");
        device = doPost("/api/device", d, Device.class);
    }

    @Test
    public void chartsPastTheRawRetentionReadTheAggregates() throws Exception {
        // Hourly values from 400 days ago until now; the start is on a whole hour but not on a whole day.
        long start = (now / DAY - 400) * DAY + 5 * HOUR;
        insertHourly("temperature", start, now);
        insertHourly("label", start, now);
        jdbc.update("update ts_kv set str_v = 'x', dbl_v = null where entity_id = ? and key = ?", device.getUuidId(), keyId("label"));
        long interval = 7 * DAY;
        Map<Aggregation, Map<Long, Double>> expected = new TreeMap<>();
        for (Aggregation agg : List.of(Aggregation.AVG, Aggregation.MIN, Aggregation.MAX, Aggregation.SUM, Aggregation.COUNT)) {
            expected.put(agg, rawBuckets("temperature", start, now, interval, agg));
        }
        refresh();
        dropExpiredRawChunks();
        assertThat(jdbc.queryForObject("select min(ts) from ts_kv where entity_id = ?", Long.class, device.getUuidId())).isGreaterThan(now - 367 * DAY);

        for (Map.Entry<Aggregation, Map<Long, Double>> e : expected.entrySet()) {
            Map<Long, Double> chart = chart("temperature", start, now, interval, e.getKey());
            assertThat(chart.keySet()).as(e.getKey() + " buckets").isEqualTo(e.getValue().keySet());
            assertThat(chart.size()).isEqualTo(58);
            e.getValue().forEach((ts, v) -> assertThat(chart.get(ts)).as(e.getKey() + " at " + ts).isCloseTo(v, within(1e-6)));
        }
        // Daily buckets that start at midnight UTC use ts_kv_1d, a short old range uses ts_kv_1h.
        long midnight = (now / DAY - 390) * DAY;
        assertThat(chart("temperature", midnight, midnight + 10 * DAY, DAY, Aggregation.AVG)).hasSize(10);
        assertThat(chart("temperature", midnight + HOUR, midnight + 13 * HOUR, HOUR, Aggregation.MAX)).hasSize(12);
        // Text values are not aggregated: no old points, no error.
        assertThat(telemetry("label", midnight, midnight + 10 * DAY, DAY, Aggregation.COUNT)).isEmpty();
    }

    @Test
    public void deletedTelemetryDoesNotComeBackFromTheAggregates() throws Exception {
        long start = (now / DAY - 385) * DAY;
        insertHourly("pressure", start, start + 4 * DAY);
        refresh();
        dropExpiredRawChunks();
        assertThat(chart("pressure", start, start + 4 * DAY, DAY, Aggregation.COUNT).values()).containsExactly(24.0, 24.0, 24.0, 24.0);

        String url = "/api/plugins/telemetry/DEVICE/" + device.getUuidId() + "/timeseries/delete?keys=pressure&deleteAllDataForKeys=false"
                + "&startTs=" + (start + 12 * HOUR) + "&endTs=" + (start + 2 * DAY);
        send(HttpMethod.DELETE, url, null, token, null).andExpect(status().isOk());
        // Day 1 keeps its first 12 hours (the daily bucket is rebuilt), day 2 is gone.
        assertThat(chart("pressure", start, start + 4 * DAY, DAY, Aggregation.COUNT).values()).containsExactly(12.0, 24.0, 24.0);
        assertThat(chart("pressure", start, start + 4 * DAY, HOUR, Aggregation.COUNT)).hasSize(60);

        send(HttpMethod.DELETE, "/api/plugins/telemetry/DEVICE/" + device.getUuidId() + "/timeseries/delete?keys=pressure&deleteAllDataForKeys=true",
                null, token, null).andExpect(status().isOk());
        assertThat(chart("pressure", start, start + 4 * DAY, DAY, Aggregation.COUNT)).isEmpty();
    }

    @Test
    public void longRangeModeMatchesTheRawRowsAndOffNeverUsesTheAggregates() throws Exception {
        long start = (now / DAY - 30) * DAY;
        insertHourly("flow", start, now);
        refresh();
        TvtTelemetryAggregates longRange = new TvtTelemetryAggregates(jdbc, "long-range", 365);
        assertThat(longRange.aggregatedUntil(start, now, DAY)).isEqualTo((now / DAY - 2) * DAY);
        assertThat(longRange.aggregatedUntil(start, start + 6 * DAY, HOUR)).as("shorter than 7 days").isEqualTo(start);
        assertThat(longRange.aggregatedUntil(start + 1, now, HOUR)).as("not on a whole hour").isEqualTo(start + 1);
        assertThat(longRange.aggregatedUntil(start, now, HOUR / 2)).as("interval under an hour").isEqualTo(start);
        long until = longRange.aggregatedUntil(start, now, DAY);
        Map<Long, Double> raw = rawBuckets("flow", start, until, DAY, Aggregation.AVG);
        List<TimescaleTsKvEntity> points = longRange.find(device.getUuidId(), keyId("flow"), start, until, DAY, Aggregation.AVG);
        assertThat(points).hasSize(raw.size());
        points.forEach(p -> assertThat(p.getDoubleValue()).isCloseTo(raw.get(p.getTs()), within(1e-6)));

        long old = now - 400 * DAY;
        assertThat(new TvtTelemetryAggregates(jdbc, "off", 365).aggregatedUntil(old, now, DAY)).isEqualTo(old);
        assertThat(new TvtTelemetryAggregates(jdbc, "expired", 0).aggregatedUntil(old, now, DAY)).as("raw kept forever").isEqualTo(old);
        assertThat(new TvtTelemetryAggregates(jdbc, "expired", 365).aggregatedUntil(start, now, DAY)).as("inside the raw year").isEqualTo(start);
        assertThatThrownBy(() -> new TvtTelemetryAggregates(jdbc, "always", 365)).hasMessageContaining("TVT_TS_AGGREGATES_READ");
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private void insertHourly(String key, long from, long to) {
        jdbc.update("insert into key_dictionary(key) values (?) on conflict do nothing", key);
        jdbc.update("insert into ts_kv(entity_id, key, ts, dbl_v) select ?, ?, t, 20 + (t / 3600000) % 17 + 0.25 from generate_series(?::bigint, ?::bigint, 3600000) t",
                device.getUuidId(), keyId(key), from, to - 1);
    }

    private int keyId(String key) {
        return jdbc.queryForObject("select key_id from key_dictionary where key = ?", Integer.class, key);
    }

    private void refresh() {
        jdbc.execute("call refresh_continuous_aggregate('ts_kv_1h', NULL, NULL)");
        jdbc.execute("call refresh_continuous_aggregate('ts_kv_1d', NULL, NULL)");
    }

    /** What the retention job does: whole raw chunks older than 365 days are dropped. */
    private void dropExpiredRawChunks() {
        jdbc.queryForList("select drop_chunks('ts_kv', older_than => " + (now - 365 * DAY) + "::bigint)");
    }

    /** Independent of the server code: bucket middle -> value, straight from the raw rows. */
    private Map<Long, Double> rawBuckets(String key, long start, long end, long interval, Aggregation agg) {
        Map<Long, Double> out = new TreeMap<>();
        long whole = start + (end - start) / interval * interval;
        String sql = "select (ts - " + start + ") / " + interval + " as b, " + agg.name().toLowerCase() + "(dbl_v)::float8 as v"
                + " from ts_kv where entity_id = ? and key = ? and ts >= ? and ts < ? group by 1";
        jdbc.query(sql, rs -> {
            long from = start + rs.getLong("b") * interval;
            // The last, incomplete interval is reported at the middle of its own length, as CE does.
            out.put(from < whole ? from + interval / 2 : from + (end - whole) / 2, rs.getDouble("v"));
        }, device.getUuidId(), keyId(key), start, end);
        return out;
    }

    private JsonNode telemetry(String key, long start, long end, long interval, Aggregation agg) throws Exception {
        return body(send(HttpMethod.GET, "/api/plugins/telemetry/DEVICE/" + device.getUuidId() + "/values/timeseries?keys=" + key + "&startTs=" + start
                + "&endTs=" + end + "&interval=" + interval + "&agg=" + agg + "&limit=1000&orderBy=ASC", null, token, null).andExpect(status().isOk())).path(key);
    }

    private Map<Long, Double> chart(String key, long start, long end, long interval, Aggregation agg) throws Exception {
        Map<Long, Double> out = new TreeMap<>();
        telemetry(key, start, end, interval, agg).forEach(p -> out.put(p.path("ts").asLong(), p.path("value").asDouble()));
        return out;
    }
}
