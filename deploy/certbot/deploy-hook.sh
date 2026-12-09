#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# certbot --deploy-hook: runs after a certificate is issued or renewed. Copies it into /certs/tvt, which nginx
# (reloads itself within 5 minutes) and the server's MQTTS listener (reads it at start) mount read-only.
set -eu

: "${RENEWED_LINEAGE:?RENEWED_LINEAGE is set by certbot}"
OUT=/certs/tvt
mkdir -p "$OUT"

cp -L "$RENEWED_LINEAGE/fullchain.pem" "$OUT/.fullchain.pem.new"
cp -L "$RENEWED_LINEAGE/privkey.pem" "$OUT/.privkey.pem.new"
chown 0:799 "$OUT/.fullchain.pem.new" "$OUT/.privkey.pem.new"
chmod 0644 "$OUT/.fullchain.pem.new"
chmod 0640 "$OUT/.privkey.pem.new"
mv "$OUT/.privkey.pem.new" "$OUT/privkey.pem"
mv "$OUT/.fullchain.pem.new" "$OUT/fullchain.pem"
rm -f "$OUT/.self-signed"
date -u +%Y-%m-%dT%H:%M:%SZ > "$OUT/.renewed"
echo "deploy-hook: installed certificate from $RENEWED_LINEAGE"
