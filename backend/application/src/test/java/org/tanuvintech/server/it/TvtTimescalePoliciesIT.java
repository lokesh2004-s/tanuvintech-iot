// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M9: the TimescaleDB jobs really run (ARCHITECTURE.md §5, OPERATIONS.md §6). Loads the CE ts_kv schema and
 * {@code deploy/server/sql/tvt-timescale-policies.sql} (the file the server entrypoint runs on every start) into the
 * production TimescaleDB image, writes backdated telemetry and runs every policy job by hand with {@code run_job}:
 * <ul>
 *   <li>raw retention (365 days) drops old chunks, compression (7 days, or the 2-day option) compresses old chunks;</li>
 *   <li>the hourly and daily continuous aggregates exist, refresh through their policies and give the right numbers;</li>
 *   <li>aggregates outlive the raw data and are dropped after their own retention (730 days);</li>
 *   <li>{@code caggs=off} removes the aggregate jobs and keeps the data.</li>
 * </ul>
 * No Spring context: the policies are plain SQL.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TvtTimescalePoliciesIT {

    private static final long HOUR = 3_600_000L;
    private static final long DAY = 86_400_000L;
    /** SQL literals: plain integers overflow at 365 * 86400000. */
    private static final String HOUR_SQL = "3600000::bigint";
    private static final String DAY_SQL = "86400000::bigint";
    private static final String POLICIES = "/tmp/tvt-timescale-policies.sql";

    private static GenericContainer<?> db;

    @BeforeAll
    static void start() throws Exception {
        Path policies = Path.of("..", "..", "deploy", "server", "sql", "tvt-timescale-policies.sql").toAbsolutePath().normalize();
        Path schema = Path.of("..", "dao", "src", "main", "resources", "sql", "schema-timescale.sql").toAbsolutePath().normalize();
        assertThat(Files.exists(policies)).as(policies.toString()).isTrue();
        db = new GenericContainer<>(DockerImageName.parse("timescale/timescaledb:2.32.3-pg16"))
                .withEnv("POSTGRES_PASSWORD", "tvt-it-only")
                .withEnv("TIMESCALEDB_TELEMETRY", "off")
                .withTmpFs(java.util.Map.of("/var/lib/postgresql/data", "rw"))
                // No background job workers: a re-created policy is otherwise started by the scheduler at once and
                // can collide with the test's run_job on the same chunks ("columnstore policy failure", seen once).
                .withCommand("postgres", "-c", "timescaledb.max_background_workers=0")
                .withCopyFileToContainer(MountableFile.forHostPath(policies), POLICIES)
                .withCopyFileToContainer(MountableFile.forHostPath(schema), "/tmp/schema-timescale.sql")
                .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2))
                .withStartupTimeout(Duration.ofMinutes(2));
        db.start();
        psqlFile("/tmp/schema-timescale.sql");
        // Same call as the CE installer (TimescaleTsDatabaseSchemaService) with the production 1-day chunks.
        q("select create_hypertable('ts_kv', 'ts', chunk_time_interval => " + DAY_SQL + ")");
        applyPolicies(7, 365, "on", 730);
        q("insert into key_dictionary(key) values ('temperature'), ('humidity'), ('counter'), ('label')");
    }

    @AfterAll
    static void stop() {
        if (db != null) {
            db.stop();
        }
    }

    @Test
    @Order(1)
    void policiesAndAggregatesExistWithTheDocumentedSettings() throws Exception {
        assertThat(job("ts_kv", "policy_compression", "compress_after")).isEqualTo(String.valueOf(7 * DAY));
        assertThat(job("ts_kv", "policy_retention", "drop_after")).isEqualTo(String.valueOf(365 * DAY));
        assertThat(q("select string_agg(view_name, ',' order by view_name) from timescaledb_information.continuous_aggregates"))
                .isEqualTo("ts_kv_1d,ts_kv_1h");
        for (String v : new String[]{"ts_kv_1h", "ts_kv_1d"}) {
            assertThat(job(v, "policy_refresh_continuous_aggregate", "start_offset")).isEqualTo(String.valueOf(3 * DAY));
            assertThat(job(v, "policy_compression", "compress_after")).isEqualTo(String.valueOf(7 * DAY));
            assertThat(job(v, "policy_retention", "drop_after")).isEqualTo(String.valueOf(730 * DAY));
        }
        assertThat(q("select bool_and(scheduled) from timescaledb_information.jobs where job_id >= 1000")).isEqualTo("t");
        // Re-running the file (every server start) changes nothing.
        String before = q("select string_agg(proc_name || ':' || hypertable_name || ':' || config::text, '|' order by proc_name, hypertable_name) from timescaledb_information.jobs where job_id >= 1000");
        applyPolicies(7, 365, "on", 730);
        assertThat(q("select string_agg(proc_name || ':' || hypertable_name || ':' || config::text, '|' order by proc_name, hypertable_name) from timescaledb_information.jobs where job_id >= 1000"))
                .isEqualTo(before);
    }

    @Test
    @Order(2)
    void backdatedTelemetryIsAggregatedRetainedAndCompressedByTheJobs() throws Exception {
        // 5 devices x temperature (dbl) + counter (long), hourly for 30 days, plus a string key the aggregates skip.
        q("insert into ts_kv(entity_id, key, ts, dbl_v) select " + dev("d") + ", 1, tvt_unix_now_ms() - h * " + HOUR_SQL + ", (h % 10)::float8"
                + " from generate_series(1, 5) d, generate_series(1, 720) h");
        q("insert into ts_kv(entity_id, key, ts, long_v) select " + dev("d") + ", 3, tvt_unix_now_ms() - h * " + HOUR_SQL + ", h"
                + " from generate_series(1, 5) d, generate_series(1, 720) h");
        q("insert into ts_kv(entity_id, key, ts, str_v) select " + dev("d") + ", 4, tvt_unix_now_ms() - h * " + HOUR_SQL + ", 'x'"
                + " from generate_series(1, 5) d, generate_series(1, 720) h");
        // 2 days from 400 days ago: past the raw retention (365), inside the aggregate retention (730).
        q("insert into ts_kv(entity_id, key, ts, dbl_v) select " + dev("d") + ", 2, tvt_unix_now_ms() - (400 * 24 + h) * " + HOUR_SQL + ", 50"
                + " from generate_series(1, 5) d, generate_series(0, 47) h");
        // One-off full refresh, as OPERATIONS.md §6 documents for data older than the 3-day policy window.
        q("call refresh_continuous_aggregate('ts_kv_1h', NULL, NULL)");
        q("call refresh_continuous_aggregate('ts_kv_1d', NULL, NULL)");

        long numericRows = Long.parseLong(q("select count(*) from ts_kv where dbl_v is not null or long_v is not null"));
        // Every numeric row lands in exactly one hourly bucket, none of the string rows does.
        assertThat(q("select sum(cnt) from ts_kv_1h")).isEqualTo(String.valueOf(numericRows));
        assertThat(q("select sum(cnt) from ts_kv_1d")).isEqualTo(String.valueOf(numericRows));
        assertThat(q("select count(*) from ts_kv_1h where key = 4")).isEqualTo("0");
        // Numbers: the daily average of a whole past day equals the raw average for that day.
        String dayStart = "(tvt_unix_now_ms() / " + DAY_SQL + " - 10) * " + DAY_SQL;
        String raw = q("select round(avg(dbl_v)::numeric, 6) from ts_kv where key = 1 and ts >= " + dayStart + " and ts < " + dayStart + " + " + DAY_SQL);
        assertThat(q("select round((sum(avg_v * cnt) / sum(cnt))::numeric, 6) from ts_kv_1d where key = 1 and bucket = " + dayStart)).isEqualTo(raw);
        assertThat(q("select min_v || '..' || max_v from ts_kv_1d where key = 1 and bucket = " + dayStart + " limit 1")).isEqualTo("0..9");

        // Raw retention: chunks older than 365 days are dropped, the aggregates of those days stay.
        runJob("ts_kv", "policy_retention");
        assertThat(q("select count(*) from ts_kv where ts < tvt_unix_now_ms() - 365 * " + DAY_SQL)).isEqualTo("0");
        assertThat(q("select count(*) from ts_kv_1h where key = 2")).isEqualTo(String.valueOf(5 * 48));
        assertThat(q("select sum(cnt) from ts_kv_1d where key = 2")).isEqualTo(String.valueOf(5 * 48));

        // Compression: every chunk that ended more than 7 days ago is compressed, newer ones are not.
        runJob("ts_kv", "policy_compression");
        assertThat(Integer.parseInt(q("select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and is_compressed"))).isGreaterThanOrEqualTo(20);
        assertThat(q("select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and not is_compressed and range_end_integer < tvt_unix_now_ms() - 7 * " + DAY_SQL)).isEqualTo("0");
        assertThat(q("select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and is_compressed and range_start_integer > tvt_unix_now_ms() - 7 * " + DAY_SQL)).isEqualTo("0");
        // Compressed rows still read back unchanged.
        assertThat(q("select count(*) from ts_kv where key = 1")).isEqualTo(String.valueOf(5 * 720));

        // New telemetry inside the 3-day window reaches the aggregates through the refresh policies alone (the day
        // before yesterday: the daily policy only materializes whole days that ended at least a day ago).
        q("insert into ts_kv(entity_id, key, ts, dbl_v) select " + dev("d") + ", 2, (tvt_unix_now_ms() / " + DAY_SQL + " - 2) * " + DAY_SQL + " + 7 * " + HOUR_SQL + " + d, 100"
                + " from generate_series(1, 5) d");
        runJob("ts_kv_1h", "policy_refresh_continuous_aggregate");
        runJob("ts_kv_1d", "policy_refresh_continuous_aggregate");
        assertThat(q("select count(*) from ts_kv_1h where key = 2 and avg_v = 100")).isEqualTo("5");
        assertThat(q("select count(*) from ts_kv_1d where key = 2 and max_v = 100")).isEqualTo("5");

        // Aggregate compression runs too.
        runJob("ts_kv_1h", "policy_compression");
        runJob("ts_kv_1d", "policy_compression");
        assertThat(Integer.parseInt(q("select count(*) from timescaledb_information.chunks c join timescaledb_information.continuous_aggregates a"
                + " on a.materialization_hypertable_name = c.hypertable_name where c.is_compressed"))).isGreaterThanOrEqualTo(1);
        assertThat(q("select sum(cnt) from ts_kv_1h where key = 2")).isEqualTo(String.valueOf(5 * 48 + 5));

        // Every job that ran finished successfully.
        assertThat(q("select count(*) from timescaledb_information.job_stats where job_id >= 1000 and last_run_status <> 'Success'")).isEqualTo("0");
    }

    @Test
    @Order(3)
    void aggregateRetentionDropsBucketsOlderThanTwoYears() throws Exception {
        // Aggregates of 800-day-old data (inserted and aggregated, then the raw rows are gone): past 730 days.
        q("insert into ts_kv(entity_id, key, ts, dbl_v) select " + dev("d") + ", 2, tvt_unix_now_ms() - (800 * 24 + h) * " + HOUR_SQL + ", 7"
                + " from generate_series(1, 5) d, generate_series(0, 23) h");
        String from = "tvt_unix_now_ms() - 802 * " + DAY_SQL;
        String to = "tvt_unix_now_ms() - 790 * " + DAY_SQL;
        q("call refresh_continuous_aggregate('ts_kv_1h', (" + from + ")::bigint, (" + to + ")::bigint)");
        assertThat(Integer.parseInt(q("select count(*) from ts_kv_1h where bucket < tvt_unix_now_ms() - 730 * " + DAY_SQL))).isGreaterThan(0);
        runJob("ts_kv_1h", "policy_retention");
        runJob("ts_kv_1d", "policy_retention");
        assertThat(q("select count(*) from ts_kv_1h where bucket < tvt_unix_now_ms() - 731 * " + DAY_SQL)).isEqualTo("0");
        // The 400-day-old aggregates are still inside the 730-day window.
        assertThat(q("select count(*) from ts_kv_1h where key = 2 and avg_v = 50")).isEqualTo(String.valueOf(5 * 48));
        runJob("ts_kv", "policy_retention");
        assertThat(q("select count(*) from timescaledb_information.job_stats where job_id >= 1000 and last_run_status <> 'Success'")).isEqualTo("0");
    }

    @Test
    @Order(4)
    void twoDayCompressionWindowIsAConfigOption() throws Exception {
        applyPolicies(2, 365, "on", 730);
        assertThat(job("ts_kv", "policy_compression", "compress_after")).isEqualTo(String.valueOf(2 * DAY));
        runJob("ts_kv", "policy_compression");
        assertThat(q("select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and not is_compressed and range_end_integer < tvt_unix_now_ms() - 2 * " + DAY_SQL)).isEqualTo("0");
        assertThat(Integer.parseInt(q("select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and is_compressed and range_start_integer > tvt_unix_now_ms() - 7 * " + DAY_SQL))).isGreaterThan(0);
        // Invalid combinations are refused before anything changes.
        Container.ExecResult bad = policies(400, 365, "on", 730);
        assertThat(bad.getExitCode()).isNotZero();
        assertThat(bad.getStderr()).contains("must be lower than retention_days");
        assertThat(job("ts_kv", "policy_compression", "compress_after")).isEqualTo(String.valueOf(2 * DAY));
        applyPolicies(7, 365, "on", 730);
        assertThat(job("ts_kv", "policy_compression", "compress_after")).isEqualTo(String.valueOf(7 * DAY));
    }

    @Test
    @Order(5)
    void aggregatesOffRemovesTheirJobsAndKeepsTheData() throws Exception {
        String rows = q("select count(*) from ts_kv_1h");
        applyPolicies(7, 365, "off", 730);
        assertThat(q("select count(*) from timescaledb_information.jobs where hypertable_name in ('ts_kv_1h', 'ts_kv_1d')")).isEqualTo("0");
        assertThat(q("select count(*) from ts_kv_1h")).isEqualTo(rows);
        assertThat(q("select count(*) from timescaledb_information.jobs where hypertable_name = 'ts_kv'")).isEqualTo("2");
        applyPolicies(7, 365, "on", 730);
        assertThat(q("select count(*) from timescaledb_information.jobs where hypertable_name in ('ts_kv_1h', 'ts_kv_1d')")).isEqualTo("6");
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private static String dev(String n) {
        return "('00000000-0000-0000-0000-' || lpad(" + n + "::text, 12, '0'))::uuid";
    }

    private static Container.ExecResult policies(int compress, int retention, String caggs, int caggRetention) throws Exception {
        return db.execInContainer("psql", "-U", "postgres", "-qX", "-v", "ON_ERROR_STOP=1",
                "-v", "compress_days=" + compress, "-v", "retention_days=" + retention,
                "-v", "caggs=" + caggs, "-v", "cagg_retention_days=" + caggRetention, "-f", POLICIES);
    }

    private static void applyPolicies(int compress, int retention, String caggs, int caggRetention) throws Exception {
        Container.ExecResult r = policies(compress, retention, caggs, caggRetention);
        assertThat(r.getExitCode()).as(r.getStderr()).isZero();
    }

    private static void psqlFile(String file) throws Exception {
        Container.ExecResult r = db.execInContainer("psql", "-U", "postgres", "-qX", "-v", "ON_ERROR_STOP=1", "-f", file);
        assertThat(r.getExitCode()).as(r.getStderr()).isZero();
    }

    private static String q(String sql) throws Exception {
        Container.ExecResult r = db.execInContainer("psql", "-U", "postgres", "-qtAX", "-v", "ON_ERROR_STOP=1", "-c", sql);
        if (r.getExitCode() != 0) {
            String logs = db.getLogs();
            assertThat(r.getExitCode()).as(sql + "\n" + r.getStderr() + "\n--- server log (tail)\n"
                    + logs.substring(Math.max(0, logs.length() - 3000))).isZero();
        }
        return r.getStdout().trim();
    }

    private static String job(String hypertable, String proc, String configKey) throws Exception {
        return q("select config->>'" + configKey + "' from timescaledb_information.jobs where hypertable_name = '" + hypertable
                + "' and proc_name = '" + proc + "'");
    }

    private static void runJob(String hypertable, String proc) throws Exception {
        String id = q("select job_id from timescaledb_information.jobs where hypertable_name = '" + hypertable + "' and proc_name = '" + proc + "'");
        assertThat(id).as(hypertable + " " + proc).isNotEmpty();
        q("call run_job(" + id + ")");
    }
}
