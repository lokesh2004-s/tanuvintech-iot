#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Host cron job (docs/OPERATIONS.md §4.3 and §6): exits non-zero, with a message, when a disk that holds the
# database, the Docker data root or the backups is above TVT_DISK_ALERT_PERCENT (default 80), or when the last
# successful nightly dump is older than 26 hours. Silent when everything is fine.
#
# Overridable: TVT_DISK_ALERT_PERCENT, TVT_BACKUP_DIR (default deploy/backups), TVT_DISK_PATHS (space separated,
# default: / and the Docker data root).
set -uo pipefail

cd "$(dirname "$0")/../.."
limit="${TVT_DISK_ALERT_PERCENT:-80}"
backups="${TVT_BACKUP_DIR:-deploy/backups}"
case "$backups" in ./*) backups="deploy/${backups#./}" ;; esac
docker_root="$(docker info --format '{{.DockerRootDir}}' 2>/dev/null || true)"
paths="${TVT_DISK_PATHS:-/ ${docker_root}}"
problems=0

for p in $paths "$backups"; do
  [ -e "$p" ] || continue
  # Use% is the second-to-last field (the file system name may contain spaces)
  use="$(df -P "$p" | awk 'NR == 2 { v = $(NF - 1); gsub("%", "", v); print v }')"
  if [ -n "$use" ] && [ "$use" -ge "$limit" ]; then
    echo "tvt-disk-check: $p is ${use}% full (limit ${limit}%)"
    problems=$((problems + 1))
  fi
done

ok_file="$backups/last-dump.ok"
if [ ! -f "$ok_file" ]; then
  echo "tvt-disk-check: no successful dump recorded ($ok_file missing)"
  problems=$((problems + 1))
elif [ -n "$(find "$ok_file" -mmin +1560 2>/dev/null)" ]; then
  echo "tvt-disk-check: last successful dump is older than 26 hours ($(cat "$ok_file"))"
  problems=$((problems + 1))
fi

[ "$problems" -eq 0 ]
