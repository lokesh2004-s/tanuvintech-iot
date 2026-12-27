#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Packs what a production server needs (built jar, built UI, deploy files) into one file, so that nothing has to be
# compiled on the server. Settings, certificates and backups of this PC are left out.
#
#   bash deploy/scripts/make-release.sh [output.tar.gz]     (default: ../tanuvintech-release.tar.gz)
set -euo pipefail
cd "$(dirname "$0")/../.."
out="${1:-../tanuvintech-release.tar.gz}"
jars=(backend/application/target/thingsboard-*-boot.jar)
[ -f "${jars[0]}" ] || { echo "make-release: the server jar is missing (docs/OPERATIONS.md 2.2)" >&2; exit 1; }
[ "${#jars[@]}" -eq 1 ] || { echo "make-release: more than one server jar in backend/application/target" >&2; exit 1; }
ui=ui/target/generated-resources/public
[ -f "$ui/index.html" ] || { echo "make-release: the UI build is missing (docs/OPERATIONS.md 2.2)" >&2; exit 1; }
tar --exclude='deploy/.env' --exclude='deploy/.env.local' --exclude='deploy/certs' --exclude='deploy/.smoke' --exclude='deploy/seed' --exclude='deploy/backups' \
  --transform='s,^,tanuvintech/,' --owner=0 --group=0 -czf "$out" \
  .dockerignore LICENSE NOTICE README.md docs/OPERATIONS.md docs/SECURITY.md deploy "${jars[0]}" \
  backend/application/src/main/data backend/dao/src/main/resources/sql "$ui"
if tar -tzf "$out" | grep -E '^tanuvintech/deploy/.*\.(env|pem|key|dump)$'; then
  rm -f "$out"; echo "make-release: a secret file was in the package; it was removed" >&2; exit 1
fi
echo "make-release: $out ($(du -h "$out" | cut -f1))"
