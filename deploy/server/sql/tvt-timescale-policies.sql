-- SPDX-FileCopyrightText: Copyright Tanuvintech
-- SPDX-License-Identifier: Apache-2.0
--
-- Tanuvintech TimescaleDB policies for ts_kv (ARCHITECTURE.md §5). Idempotent: the server entrypoint runs it on
-- every start, after the installer. Input (psql variables):
--   compress_days        compress chunks older than this many days (0 = no compression policy). Default 7;
--                        2 is the smaller-disk option measured in M4 (OPERATIONS.md §4.2, LEDGER tvt_m4_sizing_revised)
--   retention_days       drop chunks older than this many days (0 = keep forever)
--   caggs                on | off: hourly and daily continuous aggregates ts_kv_1h and ts_kv_1d (M9)
--   cagg_retention_days  drop aggregate buckets older than this many days (0 = keep forever). Default 730 (2 years)
-- ts_kv.ts is epoch milliseconds (bigint), so the policies need an integer "now" function.

\set ON_ERROR_STOP on
SELECT set_config('tvt.compress_days', :'compress_days', false),
       set_config('tvt.retention_days', :'retention_days', false),
       set_config('tvt.caggs', :'caggs', false),
       set_config('tvt.cagg_retention_days', :'cagg_retention_days', false) \g /dev/null

CREATE OR REPLACE FUNCTION tvt_unix_now_ms() RETURNS bigint
    LANGUAGE sql STABLE AS $$ SELECT (extract(epoch FROM now()) * 1000)::bigint $$;

DO $$
DECLARE
    compress_days  int := current_setting('tvt.compress_days')::int;
    retention_days int := current_setting('tvt.retention_days')::int;
    cagg_days      int := current_setting('tvt.cagg_retention_days')::int;
    day_ms         bigint := 86400000;
    compressed     boolean;
BEGIN
    IF compress_days < 0 OR retention_days < 0 OR cagg_days < 0 THEN
        RAISE EXCEPTION 'compress_days, retention_days and cagg_retention_days must be >= 0';
    END IF;
    IF retention_days > 0 AND compress_days >= retention_days THEN
        RAISE EXCEPTION 'compress_days (%) must be lower than retention_days (%)', compress_days, retention_days;
    END IF;
    IF cagg_days > 0 AND cagg_days < 8 THEN
        RAISE EXCEPTION 'cagg_retention_days (%) must be 0 or at least 8 (aggregates are compressed after 7 days)', cagg_days;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM timescaledb_information.hypertables WHERE hypertable_name = 'ts_kv') THEN
        RAISE EXCEPTION 'ts_kv is not a hypertable; is DATABASE_TS_TYPE=timescale?';
    END IF;

    PERFORM set_integer_now_func('ts_kv', 'tvt_unix_now_ms', replace_if_exists => true);

    SELECT compression_enabled INTO compressed
      FROM timescaledb_information.hypertables WHERE hypertable_name = 'ts_kv';
    IF NOT compressed THEN
        ALTER TABLE ts_kv SET (timescaledb.compress,
                               timescaledb.compress_segmentby = 'entity_id, key',
                               timescaledb.compress_orderby = 'ts DESC');
    END IF;

    -- Re-create the policies so a changed setting takes effect on the next start.
    PERFORM remove_compression_policy('ts_kv', if_exists => true);
    IF compress_days > 0 THEN
        PERFORM add_compression_policy('ts_kv', compress_after => compress_days * day_ms);
    END IF;

    PERFORM remove_retention_policy('ts_kv', if_exists => true);
    IF retention_days > 0 THEN
        PERFORM add_retention_policy('ts_kv', drop_after => retention_days * day_ms);
    END IF;

    RAISE NOTICE 'tvt: ts_kv compression after % days, retention % days (0 = off)', compress_days, retention_days;
END
$$;

-- Continuous aggregates (M9, ARCHITECTURE.md §5): numeric values only (dbl_v, else long_v), per entity and key.
-- ts_kv_1h reads ts_kv; ts_kv_1d is built on ts_kv_1h (hierarchical), so the daily refresh never rescans raw rows.
-- Created empty; the refresh policies below fill the last 3 days on every run. Older raw data (an existing database,
-- or late backfill) is aggregated with a one-off refresh: OPERATIONS.md §6 "Continuous aggregates".
SELECT current_setting('tvt.caggs') = 'on' AS tvt_caggs \gset
\if :tvt_caggs
CREATE MATERIALIZED VIEW IF NOT EXISTS ts_kv_1h
    WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT entity_id,
       key,
       time_bucket(3600000::bigint, ts)                    AS bucket,
       avg(coalesce(dbl_v, long_v::double precision))      AS avg_v,
       min(coalesce(dbl_v, long_v::double precision))      AS min_v,
       max(coalesce(dbl_v, long_v::double precision))      AS max_v,
       sum(coalesce(dbl_v, long_v::double precision))      AS sum_v,
       count(*)                                            AS cnt
  FROM ts_kv
 WHERE dbl_v IS NOT NULL OR long_v IS NOT NULL
 GROUP BY entity_id, key, time_bucket(3600000::bigint, ts)
WITH NO DATA;

CREATE MATERIALIZED VIEW IF NOT EXISTS ts_kv_1d
    WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT entity_id,
       key,
       time_bucket(86400000::bigint, bucket)               AS bucket,
       sum(sum_v) / nullif(sum(cnt), 0)                    AS avg_v,
       min(min_v)                                          AS min_v,
       max(max_v)                                          AS max_v,
       sum(sum_v)                                          AS sum_v,
       sum(cnt)::bigint                                    AS cnt
  FROM ts_kv_1h
 GROUP BY entity_id, key, time_bucket(86400000::bigint, bucket)
WITH NO DATA;
\endif

-- M10: the server reads the aggregates for charts past the raw retention, so deleting telemetry must delete its buckets
-- too. Hourly buckets inside [p_from, p_to) are removed; the daily buckets they touch are rebuilt from what is left.
CREATE OR REPLACE FUNCTION tvt_delete_aggregates(p_entity uuid, p_key int, p_from bigint, p_to bigint) RETURNS void
    LANGUAGE plpgsql AS $$
DECLARE
    h text;
    d text;
BEGIN
    SELECT max(format('%I.%I', materialization_hypertable_schema, materialization_hypertable_name)) FILTER (WHERE view_name = 'ts_kv_1h'),
           max(format('%I.%I', materialization_hypertable_schema, materialization_hypertable_name)) FILTER (WHERE view_name = 'ts_kv_1d')
      INTO h, d FROM timescaledb_information.continuous_aggregates;
    IF h IS NULL OR d IS NULL THEN
        RETURN;
    END IF;
    EXECUTE format('DELETE FROM %s WHERE entity_id = $1 AND key = $2 AND bucket >= $3 AND bucket <= $4 - 3600000', h)
        USING p_entity, p_key, p_from, p_to;
    EXECUTE format('WITH gone AS (DELETE FROM %1$s WHERE entity_id = $1 AND key = $2 AND bucket > $3 - 86400000 AND bucket < $4 RETURNING bucket) '
        || 'INSERT INTO %1$s (entity_id, key, bucket, avg_v, min_v, max_v, sum_v, cnt) '
        || 'SELECT $1, $2, g.bucket, sum(h.sum_v) / nullif(sum(h.cnt), 0), min(h.min_v), max(h.max_v), sum(h.sum_v), sum(h.cnt)::bigint '
        || 'FROM gone g JOIN ts_kv_1h h ON h.entity_id = $1 AND h.key = $2 AND h.bucket >= g.bucket AND h.bucket < g.bucket + 86400000 '
        || 'GROUP BY g.bucket', d)
        USING p_entity, p_key, p_from, p_to;
END
$$;

DO $$
DECLARE
    caggs     boolean := current_setting('tvt.caggs') = 'on';
    cagg_days int := current_setting('tvt.cagg_retention_days')::int;
    day_ms    bigint := 86400000;
    v         text;
BEGIN
    FOREACH v IN ARRAY ARRAY['ts_kv_1h', 'ts_kv_1d'] LOOP
        IF to_regclass(v) IS NULL THEN
            CONTINUE;
        END IF;
        PERFORM remove_continuous_aggregate_policy(v, if_not_exists => true);
        PERFORM remove_compression_policy(v, if_exists => true);
        PERFORM remove_retention_policy(v, if_exists => true);
        IF NOT caggs THEN
            CONTINUE; -- off: the views and their data stay, nothing refreshes or expires them
        END IF;
        -- The compression and retention jobs of an integer-time aggregate need "now" on its materialization
        -- hypertable too (M9 test: without it they fail with "integer_now function not set").
        PERFORM set_integer_now_func(
            (SELECT format('%I.%I', materialization_hypertable_schema, materialization_hypertable_name)
               FROM timescaledb_information.continuous_aggregates WHERE view_name = v)::regclass,
            'tvt_unix_now_ms', replace_if_exists => true);
        -- Refresh the last 3 days; the newest hour (1h view) or the current day (1d view) is left open.
        PERFORM add_continuous_aggregate_policy(v,
            start_offset      => 3 * day_ms,
            end_offset        => CASE v WHEN 'ts_kv_1h' THEN 3600000 ELSE day_ms END,
            schedule_interval => CASE v WHEN 'ts_kv_1h' THEN interval '30 minutes' ELSE interval '1 hour' END);
        IF NOT (SELECT compression_enabled FROM timescaledb_information.continuous_aggregates WHERE view_name = v) THEN
            EXECUTE format('ALTER MATERIALIZED VIEW %I SET (timescaledb.compress = true)', v);
        END IF;
        PERFORM add_compression_policy(v, compress_after => 7 * day_ms);
        IF cagg_days > 0 THEN
            PERFORM add_retention_policy(v, drop_after => cagg_days * day_ms);
        END IF;
    END LOOP;
    RAISE NOTICE 'tvt: continuous aggregates %, retention % days (0 = keep)', CASE WHEN caggs THEN 'on' ELSE 'off' END, cagg_days;
END
$$;
