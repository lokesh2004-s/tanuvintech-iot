// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.dao.timeseries;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.kv.Aggregation;
import org.thingsboard.server.dao.model.sqlts.timescale.ts.TimescaleTsKvEntity;
import org.thingsboard.server.dao.util.TimescaleDBTsDao;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Reads the hourly and daily continuous aggregates ({@code ts_kv_1h}, {@code ts_kv_1d}; deploy/server/sql/
 * tvt-timescale-policies.sql) for aggregated chart queries (M10, LEDGER tvt_m9_cagg_not_queried).
 * <ul>
 *   <li>{@code expired} (default): only for the part of a chart that is older than the raw retention, where
 *       {@code ts_kv} has no rows left. Everything newer still comes from the raw rows, so it stays exact.</li>
 *   <li>{@code long-range}: also for charts over at least 7 days whose interval and start fall on whole hours; only the
 *       last 3 days are read raw. Faster, but telemetry written or backfilled more than 3 days late is missing until the
 *       aggregates are refreshed by hand (OPERATIONS.md §6.1).</li>
 *   <li>{@code off}: raw rows only.</li>
 * </ul>
 * Numeric values only, returned as doubles. A chart start that is not on a whole hour is rounded to the hour for the
 * aggregated part.
 */
@Component
@TimescaleDBTsDao
@Slf4j
public class TvtTelemetryAggregates {

    static final long HOUR = 3_600_000L;
    static final long DAY = 86_400_000L;
    /** The refresh policies cover the last 3 days; newer buckets may be missing from the aggregates. */
    private static final long FRESH = 3 * DAY;
    private static final long LONG_RANGE = 7 * DAY;

    private static final String QUERY = """
            SELECT time_bucket(?::bigint, greatest(x.t, ?::bigint), ?::bigint) AS b, sum(x.s) AS s, sum(x.c)::bigint AS c,
                   min(x.mn) AS mn, max(x.mx) AS mx, max(x.last_ts) AS last_ts
              FROM (SELECT bucket AS t, sum_v AS s, cnt AS c, min_v AS mn, max_v AS mx, bucket + %2$d - 1 AS last_ts
                      FROM %1$s WHERE entity_id = ? AND key = ? AND bucket >= ? AND bucket < ?
                    UNION ALL
                    SELECT ts, coalesce(dbl_v, long_v), 1, coalesce(dbl_v, long_v), coalesce(dbl_v, long_v), ts
                      FROM ts_kv WHERE entity_id = ? AND key = ? AND ts >= ? AND ts < ? AND (dbl_v IS NOT NULL OR long_v IS NOT NULL)) x
             GROUP BY b ORDER BY b""";

    private final JdbcTemplate jdbcTemplate;
    private final String mode;
    private final long rawRetentionMs;
    private volatile boolean viewsExist;

    public TvtTelemetryAggregates(JdbcTemplate jdbcTemplate,
                                  @Value("${tvt.timeseries.aggregates-read:expired}") String mode,
                                  @Value("${tvt.timeseries.raw-retention-days:365}") long rawRetentionDays) {
        if (!List.of("off", "expired", "long-range").contains(mode)) {
            throw new IllegalArgumentException("tvt.timeseries.aggregates-read (TVT_TS_AGGREGATES_READ) must be off, expired or long-range: " + mode);
        }
        this.jdbcTemplate = jdbcTemplate;
        this.mode = mode;
        this.rawRetentionMs = rawRetentionDays * DAY;
    }

    /**
     * The end (exclusive) of the leading part of a query that is read from the aggregates: {@code startTs} plus whole
     * intervals, at most {@code endTs}. Equal to {@code startTs} when the query is read from the raw rows only.
     */
    public long aggregatedUntil(long startTs, long endTs, long interval) {
        long boundary = boundary(startTs, endTs, interval, System.currentTimeMillis());
        if (startTs >= boundary || interval <= 0 || !viewsExist()) {
            return startTs;
        }
        long intervals = (boundary - startTs + interval - 1) / interval;
        return Math.min(startTs + intervals * interval, endTs);
    }

    /** Before this time the aggregates are read; {@link Long#MIN_VALUE} = never. */
    private long boundary(long startTs, long endTs, long interval, long now) {
        if ("long-range".equals(mode) && endTs - startTs >= LONG_RANGE && interval % HOUR == 0 && startTs % HOUR == 0) {
            return now - FRESH;
        }
        return "off".equals(mode) || rawRetentionMs <= 0 ? Long.MIN_VALUE : now - rawRetentionMs;
    }

    /**
     * Aggregates [startTs, endTs) into {@code interval} buckets counted from startTs, as the raw queries do. The interval
     * that crosses the boundary combines aggregate buckets with the raw rows after it. Empty for keys without numbers.
     */
    public List<TimescaleTsKvEntity> find(UUID entityId, int key, long startTs, long endTs, long interval, Aggregation aggregation) {
        if (aggregation == Aggregation.NONE) {
            return Collections.emptyList();
        }
        long size = interval % DAY == 0 && startTs % DAY == 0 ? DAY : HOUR;
        long boundary = boundary(startTs, endTs, interval, System.currentTimeMillis());
        // First whole bucket after the boundary: the raw rows from there on are complete.
        long split = Math.min((boundary + size - 1) / size * size, Math.max(endTs, startTs));
        long from = startTs - Math.floorMod(startTs, size);
        String sql = QUERY.formatted(size == DAY ? "ts_kv_1d" : "ts_kv_1h", size);
        return jdbcTemplate.query(sql, (rs, i) -> {
                    long bucket = rs.getLong("b");
                    long count = rs.getLong("c");
                    long lastTs = Math.min(rs.getLong("last_ts"), endTs - 1);
                    return switch (aggregation) {
                        case COUNT -> new TimescaleTsKvEntity(bucket, interval, 0L, 0L, 0L, count, 0L, lastTs);
                        case MIN -> new TimescaleTsKvEntity(bucket, interval, 0L, rs.getDouble("mn"), 0L, count, null, "MIN", lastTs);
                        case MAX -> new TimescaleTsKvEntity(bucket, interval, 0L, rs.getDouble("mx"), 0L, count, null, "MAX", lastTs);
                        default -> new TimescaleTsKvEntity(bucket, interval, 0L, rs.getDouble("s"), 0L, count, null, aggregation.name(), lastTs);
                    };
                }, interval, startTs, startTs,
                entityId, key, from, split,
                entityId, key, Math.max(split, startTs), endTs);
    }

    /** Deleted telemetry must not come back from the aggregates once the raw rows have expired. */
    public void delete(UUID entityId, int key, long startTs, long endTs) {
        if (viewsExist()) {
            jdbcTemplate.query("SELECT tvt_delete_aggregates(?, ?, ?, ?)", rs -> {
            }, entityId, key, startTs, endTs);
        }
    }

    private boolean viewsExist() {
        if (!viewsExist) {
            viewsExist = Boolean.TRUE.equals(jdbcTemplate.queryForObject("SELECT to_regclass('ts_kv_1h') IS NOT NULL AND to_regclass('ts_kv_1d') IS NOT NULL"
                    + " AND to_regproc('tvt_delete_aggregates') IS NOT NULL", Boolean.class));
        }
        return viewsExist;
    }
}
