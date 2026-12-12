#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Host cron job (docs/OPERATIONS.md §4.4, M9): copies the backup directory (dumps, base backups, WAL archive) to an
# off-site rsync target so a backup survives the loss of the server. Silent on success, non-zero with a message on
# failure (cron mails it).
#
#   deploy/scripts/offsite-sync.sh            copy now
#   deploy/scripts/offsite-sync.sh --check    only check that the target holds a dump younger than
#                                             TVT_OFFSITE_MAX_AGE_HOURS (default 30)
#
# Settings come from the environment or, when unset there, from deploy/.env:
#   TVT_OFFSITE_RSYNC_TARGET  e.g. backup@backup-host:/srv/tvt-backups/ (SSH key auth; empty = do nothing)
#   TVT_OFFSITE_RSYNC_OPTS    default "-a --delete --partial"
#   TVT_BACKUP_DIR            default deploy/backups
# The backups are not encrypted and hold all tenant data: use a target you control, or encrypt it (restic or borg
# instead of rsync, see OPERATIONS.md §4.4).
set -uo pipefail

cd "$(dirname "$0")/../.."
envval() { # NAME: environment first, then the last NAME= line of deploy/.env (no shell evaluation)
  local v="${!1-}"
  if [ -z "$v" ] && [ -f deploy/.env ]; then
    v="$(grep -E "^$1=" deploy/.env | tail -n 1 | cut -d= -f2-)"
  fi
  printf '%s' "$v"
}

target="$(envval TVT_OFFSITE_RSYNC_TARGET)"
opts="$(envval TVT_OFFSITE_RSYNC_OPTS)"; opts="${opts:--a --delete --partial}"
max_age="$(envval TVT_OFFSITE_MAX_AGE_HOURS)"; max_age="${max_age:-30}"
backups="$(envval TVT_BACKUP_DIR)"; backups="${backups:-./backups}"
case "$backups" in ./*) backups="deploy/${backups#./}" ;; /*) ;; *) backups="deploy/$backups" ;; esac

if [ -z "$target" ]; then
  echo "tvt-offsite: TVT_OFFSITE_RSYNC_TARGET is not set; no off-site copy is made" >&2
  exit 2
fi
if [ ! -d "$backups/dumps" ]; then
  echo "tvt-offsite: $backups/dumps not found" >&2
  exit 1
fi

if [ "${1:-}" != "--check" ]; then
  # WAL segments being written end in .part and are skipped; the next run picks them up.
  # shellcheck disable=SC2086
  if ! rsync $opts --exclude '*.part' "$backups/" "$target"; then
    echo "tvt-offsite: rsync to $target failed" >&2
    exit 1
  fi
fi

# Check: the newest dump on the target is recent enough (listing through rsync works for local and SSH targets).
newest="$(rsync --list-only "${target%/}/dumps/" 2>/dev/null | awk '/tvt-.*\.dump$/ { print $NF }' | sort | tail -n 1)"
if [ -z "$newest" ]; then
  echo "tvt-offsite: no dump found at ${target%/}/dumps/" >&2
  exit 1
fi
# Dump names carry their UTC time: tvt-<db>-YYYYMMDDTHHMMSSZ.dump
stamp="$(printf '%s' "$newest" | sed -E 's/.*-([0-9]{4})([0-9]{2})([0-9]{2})T([0-9]{2})([0-9]{2})([0-9]{2})Z\.dump$/\1-\2-\3 \4:\5:\6/')"
age_h=$(( ( $(date -u +%s) - $(date -u -d "$stamp" +%s 2>/dev/null || echo 0) ) / 3600 ))
if [ "$age_h" -gt "$max_age" ]; then
  echo "tvt-offsite: newest off-site dump $newest is ${age_h} h old (limit ${max_age} h)" >&2
  exit 1
fi