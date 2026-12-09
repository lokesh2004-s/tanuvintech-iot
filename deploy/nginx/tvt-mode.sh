#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Runs from /docker-entrypoint.d before the envsubst step. TVT_NGINX_MODE=production selects the TLS config
# (rendered from /etc/nginx/templates) and drops the local-development config; anything else keeps M0's
# plain-HTTP local config and renders no template.
set -eu

if [ "${TVT_NGINX_MODE:-local}" = "production" ]; then
  : "${TVT_DOMAIN:?TVT_DOMAIN is required in production mode}"
  rm -f /etc/nginx/conf.d/tvt.conf
  if [ ! -s /certs/tvt/fullchain.pem ] || [ ! -s /certs/tvt/privkey.pem ]; then
    echo "tvt-nginx: no certificate in /certs/tvt (cert-init should have created one)" >&2
    exit 1
  fi
  # Reload nginx when certbot's deploy hook replaces the certificate (checked every 5 minutes by default).
  interval="${TVT_CERT_WATCH_INTERVAL:-300}"
  (
    last="$(cat /certs/tvt/fullchain.pem /certs/tvt/privkey.pem | md5sum)"
    while sleep "$interval"; do
      now="$(cat /certs/tvt/fullchain.pem /certs/tvt/privkey.pem 2>/dev/null | md5sum)"
      if [ "$now" != "$last" ] && nginx -t -q; then
        echo "tvt-nginx: certificate changed, reloading"
        nginx -s reload && last="$now"
      fi
    done
  ) &
else
  rm -rf /etc/nginx/templates
fi
