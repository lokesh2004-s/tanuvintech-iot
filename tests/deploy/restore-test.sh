#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Scripted restore test (M1, re-run on the current schema in M9). Uses the production compose services postgres +
# backup (+ tvt-server once, install only) with a throwaway project:
#
#  1. installs the current production schema with the server image (TVT_INSTALL_ONLY=true: CE schema and system
#     data, Tanuvintech policies and the ts_kv_1h / ts_kv_1d continuous aggregates), writes 30 days of telemetry plus
#     rows past the retention limit, refreshes the aggregates and runs the compression and retention jobs;
#  2. takes a dump with the backup container's own script;
#  3. restores the dump into a brand-new database server (newserver) and, on the same server, into a second
#     database; the data fingerprint, compressed chunks and policy jobs must match;
#  4. point-in-time recovery: from the base backup taken on first start plus the WAL archive, recovers a new
#     server to a moment before the last writes; the fingerprint must match that moment exactly;
#  5. off-site copy: deploy/scripts/offsite-sync.sh copies the backups to a second directory and --check sees the dump.
#
# Needs the server jar and the tvt-server image (built here) and rsync in the shell that runs this script.
#
#   bash tests/deploy/restore-test.sh        (KEEP=1 leaves the containers running for inspection)
set -euo pipefail
. "$(dirname "$0")/lib.sh"

P=tvt-restoretest
ENV_FILE="$SMOKE_DIR/restore.env"
mkdir -p "$SMOKE_DIR"
cat > "$ENV_FILE" <<EOF
TVT_STACK_NAME=$P
COMPOSE_PROFILES=
TVT_IMAGE_TAG=${TVT_IMAGE_TAG:-prod}
TVT_DOMAIN=restore.tvt.test
TVT_DB_NAME=tanuvintech
TVT_DB_USER=tanuvintech
TVT_DB_PASSWORD=$(rand_secret)
TVT_BACKUP_DIR=./.smoke/restore-backups
TVT_CERTS_DIR=./.smoke/restore-certs
TVT_BACKUP_KEEP_DUMPS=3
TVT_BACKUP_KEEP_BASE=1
TVT_SEED_SYSADMIN_EMAIL=restore-admin@restore.tvt.test
TVT_SEED_SYSADMIN_PASSWORD=$(rand_secret)
EOF
DC=(docker compose -p "$P" --env-file "$ENV_FILE" -f "$REPO/deploy/docker-compose.prod.yml" -f "$REPO/tests/deploy/restore-test.compose.yml")
U=tanuvintech; D=tanuvintech

cleanup() {
  if [ "${KEEP:-0}" = "1" ]; then echo "KEEP=1: leaving project $P running"; return; fi
  "${DC[@]}" --profile restoretest run --rm --no-deps --entrypoint sh backup -c 'rm -rf /backups/* /backups/.[!.]*' >/dev/null 2>&1 || true
  "${DC[@]}" --profile restoretest down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$SMOKE_DIR/restore-backups" "$SMOKE_DIR/restore-certs" "$SMOKE_DIR/restore-offsite" "$ENV_FILE"
}
trap cleanup EXIT

psql_main() { "${DC[@]}" exec -T postgres psql -U "$U" -d "${2:-$D}" -v ON_ERROR_STOP=1 -qtA -c "$1"; }
psql_new()  { "${DC[@]}" --profile restoretest exec -T newserver psql -U "$U" -d "${2:-$D}" -qtA -c "$1"; }
psql_pitr() { "${DC[@]}" --profile restoretest exec -T pitr psql -U "$U" -d "${2:-$D}" -qtA -c "$1"; }

# Everything a restore must bring back, in one comparable line.
FP_SQL="select (select count(*) from ts_kv) || '|' ||
  (select md5(string_agg(entity_id::text || ':' || key || ':' || ts || ':' || coalesce(dbl_v::text, ''), ',' order by entity_id, key, ts)) from ts_kv) || '|' ||
  (select count(*) from ts_kv_latest) || '|' || (select count(*) from key_dictionary) || '|' ||
  (select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and is_compressed) || '|' ||
  (select count(*) from timescaledb_information.jobs where hypertable_name = 'ts_kv') || '|' ||
  (select count(*) || ':' || coalesce(sum(cnt), 0) || ':' || coalesce(round(sum(sum_v)::numeric, 3), 0) from ts_kv_1h) || '|' ||
  (select count(*) || ':' || coalesce(sum(cnt), 0) from ts_kv_1d) || '|' ||
  (select count(*) from timescaledb_information.jobs where hypertable_name in ('ts_kv_1h', 'ts_kv_1d')) || '|' ||
  (select count(*) from pg_tables where schemaname = 'public')"

say "start postgres + backup ($P)"
"${DC[@]}" --profile restoretest down -v --remove-orphans >/dev/null 2>&1 || true
[ "${SKIP_BUILD:-0}" = 1 ] || "${DC[@]}" build backup tvt-server   # SKIP_BUILD=1: images of TVT_IMAGE_TAG already built
"${DC[@]}" up -d postgres backup
wait_until 180 "${DC[@]}" exec -T backup test -f /backups/last-base.ok || die "backup container did not take its first base backup"
ok "backup container took the initial dump and base backup"
expect_eq "archive_mode" "on" "$(psql_main 'show archive_mode')"

say "install the current schema (server image, install only), then telemetry"
# The production server entrypoint: CE installer + Tanuvintech policies and aggregates, then exit (no server start).
"${DC[@]}" run --rm --no-deps -e TVT_INSTALL_ONLY=true -e TVT_JAVA_OPTS= -e JAVA_OPTS="-Xms256m -Xmx1g" tvt-server
expect_eq "installer created the sysadmin" "1" "$(psql_main "select count(*) from tb_user where authority = 'SYS_ADMIN'")"
expect_eq "continuous aggregates" "ts_kv_1d,ts_kv_1h" "$(psql_main "select string_agg(view_name, ',' order by view_name) from timescaledb_information.continuous_aggregates")"
# Four keys of our own: their ids come from the dictionary (the installer may have added others).
psql_main "insert into key_dictionary(key) values ('rt_k1'), ('rt_k2'), ('rt_k3'), ('rt_k4') on conflict do nothing"
K1="$(psql_main "select key_id from key_dictionary where key = 'rt_k1'")"
KEYS="(select key_id from key_dictionary where key like 'rt\_k_')"
# 20 devices x 4 keys x hourly for 30 days, plus 3 days of rows from 400 days ago (past retention)
psql_main "insert into ts_kv(entity_id, key, ts, dbl_v)
  select ('00000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid, k, tvt_unix_now_ms() - h * 3600000::bigint, round((random() * 100)::numeric, 3)
  from generate_series(1, 20) d, $KEYS kd(k), generate_series(1, 720) h"
psql_main "insert into ts_kv(entity_id, key, ts, dbl_v)
  select ('00000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid, k, tvt_unix_now_ms() - (400 * 24 + h) * 3600000::bigint, 1
  from generate_series(1, 20) d, $KEYS kd(k), generate_series(0, 71) h"
psql_main "insert into ts_kv_latest(entity_id, key, ts, dbl_v)
  select entity_id, key, max(ts), 0 from ts_kv group by entity_id, key"
expect_eq "rows loaded" "63360" "$(psql_main 'select count(*) from ts_kv')"
expect_eq "chunk interval (ms)" "86400000" "$(psql_main "select integer_interval from timescaledb_information.dimensions where hypertable_name = 'ts_kv'")"
expect_eq "compression policy compress_after (ms)" "604800000" "$(psql_main "select config->>'compress_after' from timescaledb_information.jobs where proc_name = 'policy_compression' and hypertable_name = 'ts_kv'")"
expect_eq "retention policy drop_after (ms)" "31536000000" "$(psql_main "select config->>'drop_after' from timescaledb_information.jobs where proc_name = 'policy_retention' and hypertable_name = 'ts_kv'")"

say "aggregates: one-off full refresh (OPERATIONS.md 6), then the retention and compression jobs"
psql_main "call refresh_continuous_aggregate('ts_kv_1h', NULL, NULL)"
psql_main "call refresh_continuous_aggregate('ts_kv_1d', NULL, NULL)"
expect_eq "hourly aggregate counts every row" "63360" "$(psql_main 'select sum(cnt) from ts_kv_1h')"
expect_eq "daily aggregate counts every row" "63360" "$(psql_main 'select sum(cnt) from ts_kv_1d')"
for proc in policy_retention policy_compression; do
  job="$(psql_main "select job_id from timescaledb_information.jobs where proc_name = '$proc' and hypertable_name = 'ts_kv'")"
  psql_main "call run_job($job)"
done
expect_eq "rows past retention dropped" "0" "$(psql_main 'select count(*) from ts_kv where ts < tvt_unix_now_ms() - 365::bigint * 86400000')"
compressed="$(psql_main "select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and is_compressed")"
uncompressed_old="$(psql_main "select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and not is_compressed and range_end_integer < tvt_unix_now_ms() - 7::bigint * 86400000")"
check "chunks older than 7 days are compressed ($compressed compressed, $uncompressed_old old uncompressed)" test "$compressed" -ge 20 -a "$uncompressed_old" -eq 0
for v in ts_kv_1h ts_kv_1d; do
  for proc in policy_refresh_continuous_aggregate policy_compression policy_retention; do
    job="$(psql_main "select job_id from timescaledb_information.jobs where proc_name = '$proc' and hypertable_name = '$v'")"
    psql_main "call run_job($job)"
  done
done
expect_eq "aggregate jobs ran without failure" "0" "$(psql_main "select count(*) from timescaledb_information.job_stats where hypertable_name in ('ts_kv', 'ts_kv_1h', 'ts_kv_1d') and last_run_status <> 'Success'")"
expect_eq "aggregates keep the days past raw retention" "5760" "$(psql_main "select sum(cnt) from ts_kv_1h where bucket < tvt_unix_now_ms() - 365::bigint * 86400000")"
"${DC[@]}" exec -T postgres psql -U "$U" -d "$D" -qtA -c "select 'compression ratio ' || round(sum(before_compression_total_bytes)::numeric / nullif(sum(after_compression_total_bytes), 0), 1) || 'x' from chunk_compression_stats('ts_kv')" | sed 's/^/  info /'

FP_A="$(psql_main "$FP_SQL")"
psql_main "select pg_switch_wal()" >/dev/null
sleep 2
T1="$(psql_main 'select now()::text')"
sleep 2
say "writes after the recovery target ($T1)"
psql_main "insert into ts_kv(entity_id, key, ts, dbl_v)
  select ('00000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid, $K1, tvt_unix_now_ms() + d, 42 from generate_series(1, 100) d"
FP_B="$(psql_main "$FP_SQL")"
check "state changed after the target" test "$FP_A" != "$FP_B"
archived_before="$(psql_main 'select archived_count from pg_stat_archiver')"
psql_main "select pg_switch_wal()" >/dev/null
wal_archived() { test "$(psql_main 'select archived_count from pg_stat_archiver')" -gt "$archived_before"; }
wait_until 60 wal_archived || bad "WAL segment was not archived"
expect_eq "archiver failures" "0" "$(psql_main 'select failed_count from pg_stat_archiver')"

say "nightly dump (backup container script)"
"${DC[@]}" exec -T backup backup-dump.sh
DUMP="$("${DC[@]}" exec -T backup sh -c 'ls -1 /backups/dumps/tvt-*.dump | sort | tail -n 1' | tr -d '\r')"
check "dump checksum file verifies" "${DC[@]}" exec -T backup sh -c "cd /backups/dumps && sha256sum -c \$(basename $DUMP).sha256"

say "restore the dump on a brand-new server"
"${DC[@]}" --profile restoretest up -d newserver
wait_until 120 "${DC[@]}" --profile restoretest exec -T newserver pg_isready -h localhost -U "$U" -d postgres || die "newserver did not start"
sleep 3
"${DC[@]}" --profile restoretest exec -T newserver restore-dump.sh "$DUMP"
expect_eq "new server: data fingerprint matches the dump" "$FP_B" "$(psql_new "$FP_SQL")"
expect_eq "new server: policy jobs scheduled" "t" "$(psql_new "select bool_and(scheduled) from timescaledb_information.jobs where hypertable_name = 'ts_kv'")"
expect_eq "new server: integer now function" "t" "$(psql_new "select count(*) = 1 from pg_proc where proname = 'tvt_unix_now_ms'")"
expect_eq "new server: tables" "$(psql_main "select count(*) from pg_tables where schemaname = 'public'")" "$(psql_new "select count(*) from pg_tables where schemaname = 'public'")"

say "restore into an existing database needs --force"
if "${DC[@]}" --profile restoretest exec -T newserver restore-dump.sh "$DUMP" >/dev/null 2>&1; then
  bad "restore over an existing database without --force was allowed"
else
  ok "restore over an existing database without --force is refused"
fi
"${DC[@]}" --profile restoretest exec -T newserver restore-dump.sh --force latest >/dev/null
expect_eq "re-restore with --force (latest)" "$FP_B" "$(psql_new "$FP_SQL")"

say "restore into a second database on the production server"
"${DC[@]}" exec -T backup restore-dump.sh --db tvt_restore_check "$DUMP"
expect_eq "same server, second database: fingerprint" "$FP_B" "$(psql_main "$FP_SQL" tvt_restore_check)"
psql_main "drop database tvt_restore_check" postgres

say "point-in-time recovery to $T1"
"${DC[@]}" --profile restoretest run --rm pitr-prep latest /pitrdata/pgdata "$T1"
"${DC[@]}" --profile restoretest up -d pitr
pitr_promoted() { test "$(psql_pitr 'select pg_is_in_recovery()' postgres 2>/dev/null)" = "f"; }
wait_until 180 pitr_promoted || { "${DC[@]}" --profile restoretest logs pitr | tail -30; die "PITR server did not finish recovery"; }
ok "PITR server recovered and promoted"
expect_eq "PITR: fingerprint equals the state at the target time" "$FP_A" "$(psql_pitr "$FP_SQL")"
expect_eq "PITR: writes after the target are absent" "0" "$(psql_pitr "select count(*) from ts_kv where dbl_v = 42 and key = $K1 and ts > tvt_unix_now_ms() - 3600000")"

say "off-site copy (deploy/scripts/offsite-sync.sh)"
OFFSITE="$SMOKE_DIR/restore-offsite/"
mkdir -p "$OFFSITE"
# The backup files are root-only (umask 077 in the backup container): copy them as root inside a container that has
# the same paths, as the host cron job would on a server.
if TVT_BACKUP_DIR="$SMOKE_DIR/restore-backups" TVT_OFFSITE_RSYNC_TARGET="$OFFSITE" bash "$REPO/deploy/scripts/offsite-sync.sh"; then
  ok "offsite-sync.sh copied the backups"
else
  bad "offsite-sync.sh failed"
fi
check "off-site copy holds the newest dump" test -f "$OFFSITE/dumps/$(basename "$DUMP")"
check "off-site copy holds the WAL archive" test -n "$(ls "$OFFSITE/wal" 2>/dev/null | head -n 1)"
check "offsite-sync.sh --check accepts the copy" env TVT_BACKUP_DIR="$SMOKE_DIR/restore-backups" TVT_OFFSITE_RSYNC_TARGET="$OFFSITE" bash "$REPO/deploy/scripts/offsite-sync.sh" --check
if env TVT_BACKUP_DIR="$SMOKE_DIR/restore-backups" TVT_OFFSITE_RSYNC_TARGET="$OFFSITE" TVT_OFFSITE_MAX_AGE_HOURS=-1 bash "$REPO/deploy/scripts/offsite-sync.sh" --check 2>/dev/null; then
  bad "offsite-sync.sh --check did not flag a stale copy"
else
  ok "offsite-sync.sh --check flags a copy older than the limit"
fi

say "result"
if [ "$FAILS" -eq 0 ]; then echo "RESTORE TEST PASSED"; else echo "RESTORE TEST FAILED ($FAILS)"; exit 1; fi
