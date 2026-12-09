-- SPDX-FileCopyrightText: Copyright Tanuvintech
-- SPDX-License-Identifier: Apache-2.0
--
-- Tanuvintech TimescaleDB policies for ts_kv (ARCHITECTURE.md §5). Idempotent: the server entrypoint runs it on
-- every start, after the installer. Input (psql variables):
--   compress_days   compress chunks older than this many days (0 = no compression policy)
--   retention_days  drop chunks older than this many days (0 = keep forever)
-- ts_kv.ts is epoch milliseconds (bigint), so the policies need an integer "now" function.

\set ON_ERROR_STOP on
SELECT set_config('tvt.compress_days', :'compress_days', false),
       set_config('tvt.retention_days', :'retention_days', false) \g /dev/null

CREATE OR REPLACE FUNCTION tvt_unix_now_ms() RETURNS bigint
    LANGUAGE sql STABLE AS $$ SELECT (extract(epoch FROM now()) * 1000)::bigint $$;

DO $$
DECLARE
    compress_days  int := current_setting('tvt.compress_days')::int;
    retention_days int := current_setting('tvt.retention_days')::int;
    day_ms         bigint := 86400000;
    compressed     boolean;
BEGIN
    IF compress_days < 0 OR retention_days < 0 THEN
        RAISE EXCEPTION 'compress_days and retention_days must be >= 0';
    END IF;
    IF retention_days > 0 AND compress_days >= retention_days THEN
        RAISE EXCEPTION 'compress_days (%) must be lower than retention_days (%)', compress_days, retention_days;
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
