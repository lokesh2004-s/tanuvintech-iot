#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# TimescaleDB image upgrade test (M9, OPERATIONS.md 7.2) with a throwaway project:
#
#  1. starts postgres on the OLD image (OLD_TS_IMAGE), installs the current schema and writes telemetry;
#  2. recreates postgres on the image of deploy/docker-compose.prod.yml over the same volume: the data must be
#     readable before the extension update, and backup-dump.sh must warn about the version difference;
#  3. runs ALTER EXTENSION timescaledb UPDATE: same data, the policy SQL re-applies, every job runs;
#  4. a new dump restores into a second database with the same fingerprint.
#
#   bash tests/deploy/timescale-upgrade-test.sh        (SKIP_BUILD=1, TVT_IMAGE_TAG, KEEP=1 as in restore-test.sh)
set -euo pipefail
. "$(dirname "$0")/lib.sh"

OLD_TS_IMAGE="${OLD_TS_IMAGE:-timescale/timescaledb:2.22.1-pg16}"
P=tvt-tsupgrade
ENV_FILE="$SMOKE_DIR/tsupgrade.env"
OLD_FILE="$SMOKE_DIR/tsupgrade-old.yml"
mkdir -p "$SMOKE_DIR"
cat > "$ENV_FILE" <<EOF
TVT_STACK_NAME=$P
COMPOSE_PROFILES=
TVT_IMAGE_TAG=${TVT_IMAGE_TAG:-prod}
TVT_DOMAIN=tsupgrade.tvt.test
TVT_DB_NAME=tanuvintech
TVT_DB_USER=tanuvintech
TVT_DB_PASSWORD=$(rand_secret)
TVT_BACKUP_DIR=./.smoke/tsupgrade-backups
TVT_CERTS_DIR=./.smoke/tsupgrade-certs
TVT_SEED_SYSADMIN_EMAIL=upgrade-admin@tsupgrade.tvt.test
TVT_SEED_SYSADMIN_PASSWORD=$(rand_secret)
EOF
printf 'services:\n  postgres:\n    image: %s\n' "$OLD_TS_IMAGE" > "$OLD_FILE"
DC=(docker compose -p "$P" --env-file "$ENV_FILE" -f "$REPO/deploy/docker-compose.prod.yml")
DCOLD=("${DC[@]}" -f "$OLD_FILE")
U=tanuvintech; D=tanuvintech

purge() {
  "${DC[@]}" run --rm --no-deps --entrypoint sh backup -c 'rm -rf /backups/* /backups/.[!.]*' >/dev/null 2>&1 || true
  "${DC[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$SMOKE_DIR/tsupgrade-backups" "$SMOKE_DIR/tsupgrade-certs"
}
cleanup() {
  if [ "${KEEP:-0}" = "1" ]; then echo "KEEP=1: leaving project $P running"; return; fi
  purge
  rm -f "$ENV_FILE" "$OLD_FILE"
}
trap cleanup EXIT

psql_main() { "${DC[@]}" exec -T postgres psql -X -U "$U" -d "${2:-$D}" -v ON_ERROR_STOP=1 -qtA -c "$1"; }
pg_ready() { "${DC[@]}" exec -T postgres sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" psql -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -qtAc "select 1"'; }
install_schema() { "$@" run --rm --no-deps -e TVT_INSTALL_ONLY=true -e TVT_JAVA_OPTS= -e JAVA_OPTS="-Xms256m -Xmx1g" tvt-server; }
FP_SQL="select (select count(*) from ts_kv) || '|' ||
  (select md5(string_agg(entity_id::text || ':' || key || ':' || ts || ':' || coalesce(dbl_v::text, ''), ',' order by entity_id, key, ts)) from ts_kv) || '|' ||
  (select count(*) from timescaledb_information.chunks where hypertable_name = 'ts_kv' and is_compressed) || '|' ||
  (select count(*) || ':' || coalesce(sum(cnt), 0) || ':' || coalesce(round(sum(sum_v)::numeric, 3), 0) from ts_kv_1h) || '|' ||
  (select count(*) || ':' || coalesce(sum(cnt), 0) from ts_kv_1d)"
ext() { psql_main "select extversion from pg_extension where extname = 'timescaledb'"; }

purge
[ "${SKIP_BUILD:-0}" = 1 ] || "${DC[@]}" build backup tvt-server

say "old image: $OLD_TS_IMAGE"
"${DCOLD[@]}" up -d postgres
wait_until 120 pg_ready || die "postgres (old image) did not start"
install_schema "${DCOLD[@]}"
OLD_EXT="$(ext)"
psql_main "insert into key_dictionary(key) values ('up_k1'), ('up_k2') on conflict do nothing"
psql_main "insert into ts_kv(entity_id, key, ts, dbl_v)
  select ('00000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid, k, tvt_unix_now_ms() - h * 3600000::bigint, round((random() * 100)::numeric, 3)
  from generate_series(1, 20) d, (select key_id from key_dictionary where key like 'up\_k_') kd(k), generate_series(1, 720) h"
psql_main "call refresh_continuous_aggregate('ts_kv_1h', NULL, NULL)"
psql_main "call refresh_continuous_aggregate('ts_kv_1d', NULL, NULL)"
psql_main "call run_job($(psql_main "select job_id from timescaledb_information.jobs where proc_name = 'policy_compression' and hypertable_name = 'ts_kv'"))"
FP_OLD="$(psql_main "$FP_SQL")"
echo "  info extension $OLD_EXT, fingerprint $FP_OLD"
check "some chunks are compressed" test "$(echo "$FP_OLD" | cut -d'|' -f3)" -ge 20

say "new image over the same volume"
"${DC[@]}" up -d postgres
wait_until 120 pg_ready || die "postgres (new image) did not start on the old volume"
NEW_EXT="$(psql_main "select default_version from pg_available_extensions where name = 'timescaledb'")"
check "the new image has a newer TimescaleDB ($OLD_EXT -> $NEW_EXT)" test "$OLD_EXT" != "$NEW_EXT"
expect_eq "extension stays at the old version until updated" "$OLD_EXT" "$(ext)"
expect_eq "data before the extension update" "$FP_OLD" "$(psql_main "$FP_SQL")"
warned="$("${DC[@]}" run --rm --no-deps -T --entrypoint backup-dump.sh backup 2>&1)"
check "backup-dump.sh warns about the version difference" grep -q "WARNING: the database uses TimescaleDB $OLD_EXT" <<<"$warned"

say "ALTER EXTENSION timescaledb UPDATE"
psql_main "alter extension timescaledb update"
expect_eq "extension version" "$NEW_EXT" "$(ext)"
expect_eq "data after the extension update" "$FP_OLD" "$(psql_main "$FP_SQL")"
install_schema "${DC[@]}"
ok "server entrypoint re-applies the policies on $NEW_EXT"
for job in $(psql_main "select job_id from timescaledb_information.jobs where hypertable_name in ('ts_kv', 'ts_kv_1h', 'ts_kv_1d') order by 1"); do
  psql_main "call run_job($job)"
done
expect_eq "policy jobs" "8" "$(psql_main "select count(*) from timescaledb_information.jobs where hypertable_name in ('ts_kv', 'ts_kv_1h', 'ts_kv_1d')")"
expect_eq "jobs failed" "0" "$(psql_main "select count(*) from timescaledb_information.job_stats where hypertable_name in ('ts_kv', 'ts_kv_1h', 'ts_kv_1d') and last_run_status <> 'Success'")"

say "dump and restore on the new version"
FP_NEW="$(psql_main "$FP_SQL")"
out="$("${DC[@]}" run --rm --no-deps -T --entrypoint backup-dump.sh backup 2>&1)"
check "no version warning after the update" test -z "$(grep WARNING <<<"$out" || true)"
"${DC[@]}" run --rm --no-deps -T --entrypoint restore-dump.sh backup --db tvt_restored latest
expect_eq "restored fingerprint" "$FP_NEW" "$(psql_main "$FP_SQL" tvt_restored)"

say "result"
if [ "$FAILS" -eq 0 ]; then echo "TIMESCALEDB UPGRADE TEST PASSED"; else echo "TIMESCALEDB UPGRADE TEST FAILED ($FAILS)"; exit 1; fi
