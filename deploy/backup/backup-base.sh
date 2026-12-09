#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Weekly physical base backup (pg_basebackup, tar + gzip, WAL streamed into the backup) for point-in-time
# recovery together with the continuous WAL archive in $WAL_DIR. Keeps the newest TVT_BACKUP_KEEP_BASE base
# backups and removes archived WAL that is older than the oldest one kept.
set -eu
. /opt/tvt/common.sh

umask 077
mkdir -p "$BASE_DIR"
wait_for_db

stamp="$(date -u +%Y%m%dT%H%M%SZ)"
dest="$BASE_DIR/$stamp"
tmp="$BASE_DIR/.$stamp.part"
trap 'rm -rf "$tmp"' EXIT

log "base backup -> base/$stamp"
pg_basebackup --pgdata="$tmp" --format=tar --gzip --wal-method=stream --checkpoint=fast \
  --label="tvt-$stamp" --no-password
start_wal="$(tar -xzOf "$tmp/base.tar.gz" backup_label | sed -n 's/^START WAL LOCATION: .*(file \([0-9A-F]*\)).*/\1/p')"
[ -n "$start_wal" ] || die "could not read the start WAL file from backup_label"
echo "$start_wal" > "$tmp/START_WAL"
mv "$tmp" "$dest"

# Retention
ls -1d "$BASE_DIR"/[0-9]*Z 2>/dev/null | sort -r | tail -n +"$((KEEP_BASE + 1))" | while read -r old; do
  log "prune base/$(basename "$old")"
  rm -rf "$old"
done

oldest="$(ls -1d "$BASE_DIR"/[0-9]*Z | sort | head -n 1)"
keep_from="$(cat "$oldest/START_WAL")"
if [ -d "$WAL_DIR" ]; then
  log "WAL archive: removing segments older than $keep_from"
  pg_archivecleanup -x .gz "$WAL_DIR" "$keep_from"
fi

date -u +%Y-%m-%dT%H:%M:%SZ > "$BACKUP_DIR/last-base.ok"
log "base backup done ($(du -sh "$dest" | cut -f1))"
