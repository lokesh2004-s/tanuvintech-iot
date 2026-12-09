#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Scripted restore test (M1). Uses the production compose services postgres + backup with a throwaway project:
#
#  1. loads the real ts_kv schema and the Tanuvintech TimescaleDB policies, writes 30 days of telemetry plus
#     rows past the retention limit, runs the compression and retention jobs;
#  2. takes a dump with the backup container's own script;
#  3. restores the dump into a brand-new database server (newserver) and, on the same server, into a second
#     database; the data fingerprint, compressed chunks and policy jobs must match;
#  4. point-in-time recovery: from the base backup taken on first start plus the WAL archive, recovers a new
#     server to a moment before the last writes; the fingerprint must match that moment exactly.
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
TVT_IMAGE_TAG=prod
TVT_DOMAIN=restore.tvt.test
TVT_DB_NAME=tanuvintech
TVT_DB_USER=tanuvintech
TVT_DB_PASSWORD=$(rand_secret)
TVT_BACKUP_DIR=./.smoke/restore-backups
TVT_CERTS_DIR=./.smoke/restore-certs
TVT_BACKUP_KEEP_DUMPS=3
TVT_BACKUP_KEEP_BASE=1
EOF
DC=(docker compose -p "$P" --env-file "$ENV_FILE" -f "$REPO/deploy/docker-compose.prod.yml" -f "$REPO/tests/deploy/restore-test.compose.yml")
U=tanuvintech; D=tanuvintech

cleanup() {
  if [ "${KEEP:-0}" = "1" ]; then echo "KEEP=1: leaving project $P running"; return; fi
  "${DC[@]}" --profile restoretest run --rm --no-deps --entrypoint sh backup -c 'rm -rf /backups/* /backups/.[!.]*' >/dev/null 2>&1 || true
  "${DC[@]}" --profile restoretest down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$SMOKE_DIR/restore-backups" "$SMOKE_DIR/restore-certs" "$ENV_FILE"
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
  (select count(*) from timescaledb_information.jobs where hypertable_name = 'ts_kv')"

say "start postgres + backup ($P)"
"${DC[@]}" --profile restoretest down -v --remove-orphans >/dev/null 2>&1 || true
"${DC[@]}" build backup
"${DC[@]}" up -d postgres backup
wait_until 180 "${DC[@]}" exec -T backup test -f /backups/last-base.ok || die "backup container did not take its first base backup"
ok "backup container took the initial dump and base backup"
expect_eq "archive_mode" "on" "$(psql_main 'show archive_mode')"

say "load schema, policies and telemetry"
"${DC[@]}" exec -T postgres psql -U "$U" -d "$D" -v ON_ERROR_STOP=1 -q < "$REPO/backend/dao/src/main/resources/sql/schema-entities.sql" >/dev/null
"${DC[@]}" exec -T postgres psql -U "$U" -d "$D" -v ON_ERROR_STOP=1 -q < "$REPO/backend/dao/src/main/resources/sql/schema-timescale.sql" >/dev/null
# Same call as the CE installer (TimescaleTsDatabaseSchemaService) with the production 1-day chunk interval
psql_main "select create_hypertable('ts_kv', 'ts', chunk_time_interval => 86400000, if_not_exists => true)" >/dev/null
"${DC[@]}" exec -T postgres psql -U "$U" -d "$D" -v ON_ERROR_STOP=1 -q -v compress_days=7 -v retention_days=365 \
  < "$REPO/deploy/server/sql/tvt-timescale-policies.sql"
psql_main "insert into key_dictionary(key) values ('temperature'), ('humidity'), ('voltage'), ('rssi')"
# 20 devices x 4 keys x hourly for 30 days, plus 3 days of rows from 400 days ago (past retention)
psql_main "insert into ts_kv(entity_id, key, ts, dbl_v)
  select ('00000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid, k, tvt_unix_now_ms() - h * 3600000::bigint, round((random() * 100)::numeric, 3)
  from generate_series(1, 20) d, generate_series(1, 4) k, generate_series(1, 720) h"
psql_main "insert into ts_kv(entity_id, key, ts, dbl_v)
  select ('00000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid, k, tvt_unix_now_ms() - (400 * 24 + h) * 3600000::bigint, 1
  from generate_series(1, 20) d, generate_series(1, 4) k, generate_series(0, 71) h"
psql_main "insert into ts_kv_latest(entity_id, key, ts, dbl_v)
  select entity_id, key, max(ts), 0 from ts_kv group by entity_id, key"
expect_eq "rows loaded" "63360" "$(psql_main 'select count(*) from ts_kv')"
expect_eq "chunk interval (ms)" "86400000" "$(psql_main "select integer_interval from timescaledb_information.dimensions where hypertable_name = 'ts_kv'")"
expect_eq "compression policy compress_after (ms)" "604800000" "$(psql_main "select config->>'compress_after' from timescaledb_information.jobs where proc_name = 'policy_compression' and hypertable_name = 'ts_kv'")"
expect_eq "retention policy drop_after (ms)" "31536000000" "$(psql_main "select config->>'drop_after' from timescaledb_information.jobs where proc_name = 'policy_retention' and hypertable_name = 'ts_kv'")"

say "run the retention and compression jobs"
for proc in policy_retention policy_compression; do
  job="$(psql_main "select job_id from timescaledb_information.jobs where proc_name = '$proc' and hypertable_name = 'ts_kv'")"
  psql_main "call run_job($job)"
done
expect_eq "rows past retention dropped" "0" "$(psql_main 'select count(*) from ts_kv where ts < tvt_unix_now_ms() - 365::bigint * 86400000')"
compressed="$(psql_main "select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and is_compressed")"
uncompressed_old="$(psql_main "select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and not is_compressed and range_end_integer < tvt_unix_now_ms() - 7::bigint * 86400000")"
check "chunks older than 7 days are compressed ($compressed compressed, $uncompressed_old old uncompressed)" test "$compressed" -ge 20 -a "$uncompressed_old" -eq 0
"${DC[@]}" exec -T postgres psql -U "$U" -d "$D" -qtA -c "select 'compression ratio ' || round(sum(before_compression_total_bytes)::numeric / nullif(sum(after_compression_total_bytes), 0), 1) || 'x' from chunk_compression_stats('ts_kv')" | sed 's/^/  info /'

FP_A="$(psql_main "$FP_SQL")"
psql_main "select pg_switch_wal()" >/dev/null
sleep 2
T1="$(psql_main 'select now()::text')"
sleep 2
say "writes after the recovery target ($T1)"
psql_main "insert into ts_kv(entity_id, key, ts, dbl_v)
  select ('00000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid, 1, tvt_unix_now_ms() + d, 42 from generate_series(1, 100) d"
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
expect_eq "PITR: writes after the target are absent" "0" "$(psql_pitr 'select count(*) from ts_kv where dbl_v = 42 and key = 1 and ts > tvt_unix_now_ms() - 3600000')"

say "result"
if [ "$FAILS" -eq 0 ]; then echo "RESTORE TEST PASSED"; else echo "RESTORE TEST FAILED ($FAILS)"; exit 1; fi
