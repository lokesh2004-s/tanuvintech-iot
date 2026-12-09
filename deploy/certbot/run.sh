#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Service certbot (compose profile "letsencrypt"): issues the Let's Encrypt certificate for TVT_DOMAIN through
# nginx's HTTP-01 webroot, then tries a renewal every 12 hours (certbot renews 30 days before expiry).
set -eu

: "${TVT_DOMAIN:?TVT_DOMAIN is required}"
: "${TVT_LETSENCRYPT_EMAIL:?TVT_LETSENCRYPT_EMAIL is required}"
if [ "${TVT_LETSENCRYPT_AGREE_TOS:-}" != "yes" ]; then
  echo "certbot: set TVT_LETSENCRYPT_AGREE_TOS=yes after reading the Let's Encrypt Subscriber Agreement" >&2
  exit 1
fi

staging=""
[ "${TVT_LETSENCRYPT_STAGING:-false}" = "true" ] && staging="--staging"
hook=/opt/tvt/deploy-hook.sh

if [ ! -s "/etc/letsencrypt/live/$TVT_DOMAIN/fullchain.pem" ]; then
  echo "certbot: requesting a certificate for $TVT_DOMAIN"
  # nginx must already answer on port 80; retry for a few minutes while the stack starts.
  n=0
  until certbot certonly --non-interactive --webroot -w /var/www/certbot \
      --cert-name "$TVT_DOMAIN" -d "$TVT_DOMAIN" \
      --email "$TVT_LETSENCRYPT_EMAIL" --agree-tos --no-eff-email \
      --key-type ecdsa --elliptic-curve secp256r1 $staging \
      --deploy-hook "$hook"; do
    n=$((n + 1))
    if [ "$n" -ge 5 ]; then echo "certbot: issuance failed 5 times, see /var/log/letsencrypt" >&2; exit 1; fi
    sleep 60
  done
fi

trap 'exit 0' TERM INT
while :; do
  certbot renew --non-interactive --webroot -w /var/www/certbot --deploy-hook "$hook" $staging || \
    echo "certbot: renewal attempt failed, retrying in 12h" >&2
  sleep 43200 &
  wait $!
done
