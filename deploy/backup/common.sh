# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Shared settings for the backup scripts (sourced). Connection details come from the environment only.

: "${PGHOST:=postgres}"
: "${PGPORT:=5432}"
: "${PGUSER:?PGUSER is required}"
: "${PGPASSWORD:?PGPASSWORD is required}"
: "${PGDATABASE:?PGDATABASE is required}"
export PGHOST PGPORT PGUSER PGPASSWORD PGDATABASE

BACKUP_DIR="${TVT_BACKUP_ROOT:-/backups}"
DUMP_DIR="$BACKUP_DIR/dumps"
BASE_DIR="$BACKUP_DIR/base"
WAL_DIR="$BACKUP_DIR/wal"
KEEP_DUMPS="${TVT_BACKUP_KEEP_DUMPS:-3}"
KEEP_BASE="${TVT_BACKUP_KEEP_BASE:-1}"

log() { echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) tvt-backup: $*"; }
die() { log "ERROR: $*" >&2; exit 1; }

wait_for_db() {
  n=0
  until pg_isready -q; do
    n=$((n + 1))
    [ "$n" -ge "${1:-60}" ] && die "PostgreSQL at $PGHOST:$PGPORT is not ready"
    sleep 2
  done
}
