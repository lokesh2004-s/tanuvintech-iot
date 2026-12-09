#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Point-in-time recovery, step 1 (docs/OPERATIONS.md "Point-in-time recovery"): lay out an EMPTY PostgreSQL
# data directory from a base backup and configure recovery from the WAL archive. Start PostgreSQL on that
# directory afterwards (with /wal-archive mounted, as in the production compose) and it replays WAL up to
# the target and promotes.
#
#   pitr-prepare.sh <base backup dir | latest> <empty data dir> [target time, e.g. "2026-12-09 14:30:00+00"]
#
# Without a target time, recovery replays all archived WAL (latest state).
set -eu
BACKUP_DIR="${TVT_BACKUP_ROOT:-/backups}"
log() { echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) tvt-pitr: $*"; }
die() { log "ERROR: $*" >&2; exit 1; }

base="${1:-}"; data="${2:-}"; target_time="${3:-}"
[ -n "$base" ] && [ -n "$data" ] || die "usage: pitr-prepare.sh <base dir | latest> <empty data dir> [target time]"
if [ "$base" = "latest" ]; then
  base="$(ls -1d "$BACKUP_DIR"/base/[0-9]*Z 2>/dev/null | sort | tail -n 1)"
  [ -n "$base" ] || die "no base backups in $BACKUP_DIR/base"
fi
[ -f "$base/base.tar.gz" ] || die "$base is not a base backup (base.tar.gz missing)"
mkdir -p "$data"
[ -z "$(ls -A "$data")" ] || die "$data is not empty"

log "extracting $(basename "$base") into $data"
tar -xzf "$base/base.tar.gz" -C "$data"
mkdir -p "$data/pg_wal"
[ -f "$base/pg_wal.tar.gz" ] && tar -xzf "$base/pg_wal.tar.gz" -C "$data/pg_wal"

{
  echo "# Added by tvt pitr-prepare.sh"
  echo "restore_command = 'test -f /wal-archive/%f.gz && gunzip -c /wal-archive/%f.gz > %p'"
  echo "recovery_target_timeline = 'latest'"
  if [ -n "$target_time" ]; then
    echo "recovery_target_time = '$target_time'"
    echo "recovery_target_action = 'promote'"
  fi
} >> "$data/postgresql.auto.conf"
touch "$data/recovery.signal"
chown -R postgres:postgres "$data"
chmod 0700 "$data"
log "ready: start PostgreSQL on $data; it recovers ${target_time:+to $target_time }and promotes"
