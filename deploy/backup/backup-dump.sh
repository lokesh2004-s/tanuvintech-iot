#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Nightly logical backup: pg_dump (custom format) of the platform database, with a SHA-256 and a metadata file
# that records the PostgreSQL and TimescaleDB versions the dump needs. Keeps the newest TVT_BACKUP_KEEP_DUMPS.
set -eu
. /opt/tvt/common.sh

umask 077
mkdir -p "$DUMP_DIR"
wait_for_db

stamp="$(date -u +%Y%m%dT%H%M%SZ)"
name="tvt-$PGDATABASE-$stamp"
tmp="$DUMP_DIR/.$name.dump.part"
trap 'rm -f "$tmp"' EXIT

log "dump $PGDATABASE -> $name.dump"
pg_dump --format=custom --compress=6 --file="$tmp" "$PGDATABASE"
mv "$tmp" "$DUMP_DIR/$name.dump"
( cd "$DUMP_DIR" && sha256sum "$name.dump" > "$name.dump.sha256" )
{
  echo "database=$PGDATABASE"
  echo "created_utc=$stamp"
  echo "server_version=$(psql -tAc 'show server_version')"
  echo "timescaledb_version=$(psql -tAc "select extversion from pg_extension where extname='timescaledb'")"
  echo "size_bytes=$(stat -c %s "$DUMP_DIR/$name.dump")"
} > "$DUMP_DIR/$name.dump.meta"

# A dump restores only into a server whose default TimescaleDB version is the one the dump was made with.
have_ts="$(psql -tAc "select extversion from pg_extension where extname='timescaledb'")"
image_ts="$(psql -tAc "select default_version from pg_available_extensions where name='timescaledb'")"
[ "$have_ts" = "$image_ts" ] || log "WARNING: the database uses TimescaleDB $have_ts but this image installs $image_ts; run the extension update (OPERATIONS.md, TimescaleDB upgrade)"

# Retention: newest KEEP_DUMPS dumps (and their side files) stay.
ls -1 "$DUMP_DIR"/tvt-"$PGDATABASE"-*.dump 2>/dev/null | sort -r | tail -n +"$((KEEP_DUMPS + 1))" | while read -r old; do
  log "prune $(basename "$old")"
  rm -f "$old" "$old.sha256" "$old.meta"
done

date -u +%Y-%m-%dT%H:%M:%SZ > "$BACKUP_DIR/last-dump.ok"
log "dump done ($(du -h "$DUMP_DIR/$name.dump" | cut -f1))"
