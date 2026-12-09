#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# One-shot (service cert-init): makes sure /certs/tvt holds a certificate before nginx and the MQTTS listener
# start. Order of preference:
#   1. a certificate already there (from an earlier run or certbot's deploy hook): left alone;
#   2. an issued Let's Encrypt certificate for TVT_DOMAIN: copied in;
#   3. otherwise a self-signed placeholder (ECDSA P-256) so nginx can start and answer the ACME challenge.
#      With TVT_TLS_MODE=selfsigned this placeholder is the final certificate (local tests, no public domain).
set -eu

: "${TVT_DOMAIN:?TVT_DOMAIN is required}"
OUT=/certs/tvt
mkdir -p "$OUT"

le_live="/etc/letsencrypt/live/$TVT_DOMAIN"
if [ -s "$OUT/fullchain.pem" ] && [ -s "$OUT/privkey.pem" ] && \
   { [ ! -e "$OUT/.self-signed" ] || [ ! -s "$le_live/fullchain.pem" ]; }; then
  echo "cert-init: certificate present in $OUT"
elif [ -s "$le_live/fullchain.pem" ]; then
  echo "cert-init: copying the Let's Encrypt certificate for $TVT_DOMAIN"
  RENEWED_LINEAGE="$le_live" /opt/tvt/deploy-hook.sh
else
  echo "cert-init: creating a self-signed certificate for $TVT_DOMAIN (placeholder until Let's Encrypt issues one)"
  tmp="$(mktemp -d)"
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
    -days "${TVT_SELFSIGNED_DAYS:-90}" -subj "/CN=$TVT_DOMAIN" \
    -addext "subjectAltName=DNS:$TVT_DOMAIN" \
    -addext "basicConstraints=critical,CA:FALSE" \
    -addext "keyUsage=critical,digitalSignature" \
    -addext "extendedKeyUsage=serverAuth" \
    -keyout "$tmp/privkey.pem" -out "$tmp/fullchain.pem" 2>/dev/null
  mv "$tmp/fullchain.pem" "$OUT/fullchain.pem"
  mv "$tmp/privkey.pem" "$OUT/privkey.pem"
  rmdir "$tmp"
  touch "$OUT/.self-signed"
fi

# nginx's master process runs as root; the server JVM runs as uid/gid 799 (deploy/server/Dockerfile).
chown 0:799 "$OUT" "$OUT/fullchain.pem" "$OUT/privkey.pem"
chmod 0750 "$OUT"
chmod 0644 "$OUT/fullchain.pem"
chmod 0640 "$OUT/privkey.pem"
openssl x509 -in "$OUT/fullchain.pem" -noout -subject -enddate
