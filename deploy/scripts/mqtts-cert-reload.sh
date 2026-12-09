#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Host cron job (docs/OPERATIONS.md "Certificates"): the MQTTS listener reads its certificate only at server
# start. If the certificate it serves differs from the current one in the certs directory (certbot renewed
# it), restart tvt-server. MQTT devices reconnect; HTTPS is unaffected (nginx reloads by itself).
#
#   deploy/scripts/mqtts-cert-reload.sh            # run daily, e.g. 15 4 * * * from the repository root
#
# Overridable: TVT_COMPOSE_ARGS (default: -f deploy/docker-compose.prod.yml), TVT_CERT_FILE
# (default: deploy/certs/live/fullchain.pem), TVT_MQTTS_HOST (127.0.0.1), TVT_MQTTS_PORT (8883), TVT_DOMAIN (SNI).
set -euo pipefail

cd "$(dirname "$0")/../.."
read -r -a compose_args <<< "${TVT_COMPOSE_ARGS:--f deploy/docker-compose.prod.yml}"
cert="${TVT_CERT_FILE:-deploy/certs/live/fullchain.pem}"
host="${TVT_MQTTS_HOST:-127.0.0.1}"
port="${TVT_MQTTS_PORT:-8883}"

fp() { openssl x509 -noout -fingerprint -sha256 | cut -d= -f2; }

want="$(fp < "$cert")"
have="$(openssl s_client -connect "$host:$port" ${TVT_DOMAIN:+-servername "$TVT_DOMAIN"} </dev/null 2>/dev/null | fp || true)"

if [ -z "$have" ]; then
  echo "mqtts-cert-reload: no TLS answer on $host:$port; is tvt-server running?" >&2
  exit 1
fi
if [ "$want" = "$have" ]; then
  echo "mqtts-cert-reload: MQTTS certificate is current"
  exit 0
fi
echo "mqtts-cert-reload: MQTTS serves an old certificate, restarting tvt-server"
docker compose "${compose_args[@]}" restart tvt-server
