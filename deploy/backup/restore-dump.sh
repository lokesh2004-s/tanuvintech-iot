#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Restore a logical dump made by backup-dump.sh (docs/OPERATIONS.md "Restore from the nightly dump").
#
#   restore-dump.sh [--db NAME] [--force] <dump file | latest>
#
# --db     target database (default: $PGDATABASE). It is dropped and re-created.
# --force  required when the target database already exists; terminates its open connections.
#          Stop tvt-server first (docker compose stop tvt-server) so it does not reconnect mid-restore.
set -eu
. /opt/tvt/common.sh

target="$PGDATABASE"
force=false
file=""
while [ $# -gt 0 ]; do
  case "$1" in
    --db) target="$2"; shift 2 ;;
    --force) force=true; shift ;;
    -*) die "unknown option $1" ;;
    *) file="$1"; shift ;;
  esac
done
[ -n "$file" ] || die "usage: restore-dump.sh [--db NAME] [--force] <dump file | latest>"
if [ "$file" = "latest" ]; then
  file="$(ls -1 "$DUMP_DIR"/tvt-*.dump 2>/dev/null | sort | tail -n 1)"
  [ -n "$file" ] || die "no dumps in $DUMP_DIR"
fi
[ -f "$file" ] || die "no such dump: $file"
case "$target" in *[!A-Za-z0-9_]*|"") die "invalid database name: $target" ;; esac

if [ -f "$file.sha256" ]; then
  ( cd "$(dirname "$file")" && sha256sum -c "$(basename "$file").sha256" >/dev/null ) || die "checksum mismatch for $file"
  log "checksum ok: $(basename "$file")"
fi
want_ts=""
[ -f "$file.meta" ] && want_ts="$(sed -n 's/^timescaledb_version=//p' "$file.meta")"

wait_for_db
have_ts="$(psql -d postgres -tAc "select default_version from pg_available_extensions where name='timescaledb'")"
if [ -n "$want_ts" ] && [ "$want_ts" != "$have_ts" ]; then
  die "dump needs TimescaleDB $want_ts, this server has $have_ts (use the image version the dump was made with)"
fi

exists="$(psql -d postgres -tAc "select 1 from pg_database where datname='$target'")"
if [ "$exists" = "1" ]; then
  $force || die "database $target exists; stop tvt-server and re-run with --force to replace it"
  log "terminating connections to $target and dropping it"
  psql -d postgres -qtAc "select pg_terminate_backend(pid) from pg_stat_activity where datname='$target' and pid <> pg_backend_pid()" >/dev/null
  psql -d postgres -qc "drop database \"$target\""
fi

log "restore $(basename "$file") -> $target"
# From template0: template1 keeps the extension version of the image that created the volume, which is older than the
# dump's version after an image upgrade (tests/deploy/timescale-upgrade-test.sh).
psql -d postgres -qc "create database \"$target\" template template0"
psql -d "$target" -qc "create extension if not exists timescaledb${want_ts:+ version '$want_ts'}"
psql -d "$target" -qtAc "select timescaledb_pre_restore()" >/dev/null
rc=0
pg_restore --dbname="$target" --no-owner --exit-on-error "$file" || rc=$?
psql -d "$target" -qtAc "select timescaledb_post_restore()" >/dev/null
[ "$rc" -eq 0 ] || die "pg_restore failed (exit $rc)"
psql -d "$target" -qc "analyze"
log "restore done: $target"
