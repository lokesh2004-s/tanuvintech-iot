#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Backup container: schedules the nightly dump and the weekly base backup with crond. On first start (no
# dump or no base backup yet) it takes one immediately, so a fresh deploy is restorable from day one.
set -eu
. /opt/tvt/common.sh

umask 077
mkdir -p "$DUMP_DIR" "$BASE_DIR"

# crond does not pass the container environment to jobs: write it to a root-only file the jobs source.
env_file=/opt/tvt/run/env.sh
mkdir -p /opt/tvt/run
: > "$env_file"
for v in PGHOST PGPORT PGUSER PGPASSWORD PGDATABASE TVT_BACKUP_ROOT TVT_BACKUP_KEEP_DUMPS TVT_BACKUP_KEEP_BASE; do
  eval "val=\${$v-}"
  [ -n "$val" ] && printf "export %s='%s'\n" "$v" "$(printf %s "$val" | sed "s/'/'\\\\''/g")" >> "$env_file"
done
chmod 0600 "$env_file"

dump_cron="${TVT_BACKUP_DUMP_SCHEDULE:-30 2 * * *}"
base_cron="${TVT_BACKUP_BASE_SCHEDULE:-0 3 * * 0}"
cat > /etc/crontabs/root <<EOF
$dump_cron . $env_file && /opt/tvt/backup-dump.sh >> /proc/1/fd/1 2>> /proc/1/fd/2
$base_cron . $env_file && /opt/tvt/backup-base.sh >> /proc/1/fd/1 2>> /proc/1/fd/2
EOF
log "schedules (UTC): dump '$dump_cron', base backup '$base_cron'; keep $KEEP_DUMPS dumps, $KEEP_BASE base backups"

if [ "${TVT_BACKUP_ON_START:-true}" = "true" ]; then
  wait_for_db 150
  ls "$DUMP_DIR"/tvt-*.dump >/dev/null 2>&1 || /opt/tvt/backup-dump.sh || log "initial dump failed"
  ls -d "$BASE_DIR"/[0-9]*Z >/dev/null 2>&1 || /opt/tvt/backup-base.sh || log "initial base backup failed"
fi

exec crond -f -l 6
