#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Wraps the image's docker-entrypoint.sh: makes the mounted WAL archive directory writable by the postgres
# user (archive_command copies finished WAL segments there), then hands over unchanged.
set -eu
mkdir -p /wal-archive
chown postgres:postgres /wal-archive
chmod 0700 /wal-archive
exec docker-entrypoint.sh "$@"
