#!/usr/bin/env bash
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Production compose smoke test (M1) with a self-signed certificate (no public domain needed). Starts
# deploy/docker-compose.prod.yml as a throwaway project on high host ports and checks:
#   production seed guard; TLS, redirect and security headers; seed login; TLS 1.2+ on 443 and 8883; MQTTS with
#   the same certificate; PostgreSQL tuning, WAL archiving and TimescaleDB policies on the installed schema;
#   JVM heap; backup container; certificate renewal (nginx reload + MQTTS reload script); published host ports.
#   M9: container hardening (no capabilities, no-new-privileges, read-only server), continuous aggregates, the
#   token-protected metrics endpoint, and the optional monitoring profile (Prometheus scrape + Grafana dashboard).
#
#   bash tests/deploy/smoke-tls.sh          (KEEP=1 leaves the stack running; needs the server jar and UI build)
set -euo pipefail
. "$(dirname "$0")/lib.sh"

P=tvt-smoke
DOMAIN=tvt-smoke.test
ENV_FILE="$SMOKE_DIR/smoke.env"
SMOKE_EMAIL="admin@tvt-smoke.test"
SMOKE_PASSWORD="$(rand_secret)"
HTTP_PORT=18080; HTTPS_PORT=18443; MQTT_PORT=11883; MQTTS_PORT=18883
mkdir -p "$SMOKE_DIR"
cat > "$ENV_FILE" <<EOF
TVT_STACK_NAME=$P
COMPOSE_PROFILES=
TVT_IMAGE_TAG=${TVT_IMAGE_TAG:-prod}
TVT_DOMAIN=$DOMAIN
TVT_DB_NAME=tanuvintech
TVT_DB_USER=tanuvintech
TVT_DB_PASSWORD=$(rand_secret)
TVT_SEED_SYSADMIN_EMAIL=$SMOKE_EMAIL
TVT_SEED_SYSADMIN_PASSWORD=$SMOKE_PASSWORD
TVT_HTTP_PORT=$HTTP_PORT
TVT_HTTPS_PORT=$HTTPS_PORT
TVT_MQTT_PORT=$MQTT_PORT
TVT_MQTTS_PORT=$MQTTS_PORT
TVT_CERTS_DIR=./.smoke/certs
TVT_BACKUP_DIR=./.smoke/backups
TVT_CERT_WATCH_INTERVAL=3
TVT_METRICS_TOKEN=$(rand_secret)
TVT_GRAFANA_ADMIN_PASSWORD=$(rand_secret)
TVT_GRAFANA_PORT=13000
EOF
DC=(docker compose -p "$P" --env-file "$ENV_FILE" -f "$REPO/deploy/docker-compose.prod.yml")
DCM=("${DC[@]}" --profile monitoring)
METRICS_TOKEN="$(grep '^TVT_METRICS_TOKEN=' "$ENV_FILE" | cut -d= -f2)"
GRAFANA_PASSWORD="$(grep '^TVT_GRAFANA_ADMIN_PASSWORD=' "$ENV_FILE" | cut -d= -f2)"
U=tanuvintech; D=tanuvintech

# Containers, volumes and files of an earlier run (also one left by KEEP=1): old WAL or an old Grafana volume would
# make the new run fail.
purge() {
  "${DC[@]}" run --rm --no-deps --entrypoint sh backup -c 'rm -rf /backups/* /backups/.[!.]*' >/dev/null 2>&1 || true
  "${DC[@]}" run --rm --no-deps --entrypoint sh cert-init -c 'rm -rf /certs/tvt/* /certs/tvt/.[!.]* /etc/letsencrypt/*' >/dev/null 2>&1 || true
  "${DCM[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$SMOKE_DIR/certs" "$SMOKE_DIR/backups"
}
cleanup() {
  if [ "${KEEP:-0}" = "1" ]; then echo "KEEP=1: leaving project $P running (env: $ENV_FILE)"; return; fi
  purge
  rm -f "$ENV_FILE"
}
trap cleanup EXIT

psql_main() { "${DC[@]}" exec -T postgres psql -U "$U" -d "${2:-$D}" -v ON_ERROR_STOP=1 -qtA -c "$1"; }
checks() {
  "${DC[@]}" run --rm --no-deps -T --entrypoint python3 \
    -e TVT_DOMAIN="$DOMAIN" -e SMOKE_EMAIL="$SMOKE_EMAIL" -e SMOKE_PASSWORD="$SMOKE_PASSWORD" \
    -v "$REPO/tests/deploy/smoke_checks.py:/opt/smoke_checks.py:ro" cert-init /opt/smoke_checks.py "$@"
}
server_healthy() { [ "$(docker inspect -f '{{.State.Health.Status}}' "$("${DC[@]}" ps -q tvt-server)")" = "healthy" ]; }

say "build images and start postgres ($P)"
[ "${SKIP_BUILD:-0}" = 1 ] || "${DC[@]}" build   # SKIP_BUILD=1: images of TVT_IMAGE_TAG already built
purge
"${DC[@]}" up -d postgres
# Over TCP: the image's temporary init server listens only on the socket and is stopped after init
pg_tcp_ready() { "${DC[@]}" exec -T postgres sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" psql -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -qtAc "select 1"'; }
wait_until 120 pg_tcp_ready || die "postgres did not start"

say "production seed guard (empty database, server never starts)"
psql_main "create database tvt_guard" postgres
out="$("${DC[@]}" run --rm --no-deps -T -e TVT_DB_NAME=tvt_guard -e TVT_SEED_SYSADMIN_EMAIL=sysadmin@tanuvintech.local \
  -e TVT_SEED_SYSADMIN_PASSWORD=not-used-here tvt-server 2>&1)" && rc=0 || rc=$?
check "demo sysadmin is refused in production (exit $rc)" test "$rc" -ne 0 -a -n "$(echo "$out" | grep 'refusing to seed production')"
out="$("${DC[@]}" run --rm --no-deps -T -e TVT_DB_NAME=tvt_guard -e TVT_SEED_SYSADMIN_EMAIL= tvt-server 2>&1)" && rc=0 || rc=$?
check "missing seed credentials are refused (exit $rc)" test "$rc" -ne 0 -a -n "$(echo "$out" | grep 'must be set in deploy/.env')"
expect_eq "guard database untouched" "0" "$(psql_main "select count(*) from pg_tables where schemaname = 'public'" tvt_guard)"
psql_main "drop database tvt_guard" postgres

say "start the full stack (first start installs the schema)"
"${DC[@]}" up -d
"${DC[@]}" logs cert-init | sed 's/^/  /'
wait_until 600 server_healthy || { "${DC[@]}" logs --tail 60 tvt-server; die "tvt-server did not become healthy"; }
ok "tvt-server healthy"
wait_until 60 checks fingerprints || die "nginx/MQTTS not answering"

say "in-network checks"
checks all && ok "in-network checks passed" || bad "in-network checks failed (see above)"

say "published host ports"
expect_eq "host HTTP redirect" "301" "$(curl -s -o /dev/null -w '%{http_code}' -H "Host: $DOMAIN" "http://localhost:$HTTP_PORT/")"
expect_eq "host HTTPS" "200" "$(curl -sk -o /dev/null -w '%{http_code}' "https://localhost:$HTTPS_PORT/")"
host_mqtts="$(openssl s_client -connect "localhost:$MQTTS_PORT" -servername "$DOMAIN" </dev/null 2>/dev/null | openssl x509 -noout -subject 2>/dev/null || true)"
check "host MQTTS port presents the certificate ($host_mqtts)" test -n "$(echo "$host_mqtts" | grep "$DOMAIN")"

say "PostgreSQL tuning and TimescaleDB policies"
expect_eq "shared_buffers" "2GB" "$(psql_main 'show shared_buffers')"
expect_eq "effective_cache_size" "4GB" "$(psql_main 'show effective_cache_size')"
expect_eq "work_mem" "16MB" "$(psql_main 'show work_mem')"
expect_eq "wal_level" "replica" "$(psql_main 'show wal_level')"
expect_eq "archive_mode" "on" "$(psql_main 'show archive_mode')"
expect_eq "data checksums" "on" "$(psql_main 'show data_checksums')"
expect_eq "server version" "16" "$(psql_main 'show server_version' | cut -d. -f1)"
expect_eq "ts_kv chunk interval (ms)" "86400000" "$(psql_main "select integer_interval from timescaledb_information.dimensions where hypertable_name = 'ts_kv'")"
expect_eq "ts_kv compression enabled" "t" "$(psql_main "select compression_enabled from timescaledb_information.hypertables where hypertable_name = 'ts_kv'")"
expect_eq "compression policy (ms)" "604800000" "$(psql_main "select config->>'compress_after' from timescaledb_information.jobs where proc_name = 'policy_compression' and hypertable_name = 'ts_kv'")"
expect_eq "retention policy (ms)" "31536000000" "$(psql_main "select config->>'drop_after' from timescaledb_information.jobs where proc_name = 'policy_retention' and hypertable_name = 'ts_kv'")"
expect_eq "platform installed with one sysadmin" "1" "$(psql_main "select count(*) from tb_user where authority = 'SYS_ADMIN'")"
archived_before="$(psql_main 'select archived_count from pg_stat_archiver')"
psql_main "select pg_switch_wal()" >/dev/null
wal_archived() { test "$(psql_main 'select archived_count from pg_stat_archiver')" -gt "$archived_before"; }
check "WAL segment archived to the backup volume" wait_until 60 wal_archived

say "server JVM, memory limits, backup container"
cmdline="$("${DC[@]}" exec -T tvt-server sh -c 'tr "\0" " " < /proc/1/cmdline')"
check "JVM runs with -Xmx2560m" test -n "$(echo "$cmdline" | grep -- '-Xmx2560m')"
expect_eq "tvt-server memory limit" "3758096384" "$(docker inspect -f '{{.HostConfig.Memory}}' "$("${DC[@]}" ps -q tvt-server)")"
expect_eq "postgres memory limit" "3758096384" "$(docker inspect -f '{{.HostConfig.Memory}}' "$("${DC[@]}" ps -q postgres)")"
backup_ready() { "${DC[@]}" exec -T backup sh -c 'test -f /backups/last-dump.ok && test -f /backups/last-base.ok'; }
check "backup container took the first dump and base backup" wait_until 120 backup_ready
"${DC[@]}" exec -T backup sh -c 'ls /backups/dumps /backups/base; cat /etc/crontabs/root' | sed 's/^/  /'
check "restore script verifies the newest dump" "${DC[@]}" exec -T backup sh -c 'f=$(ls -1 /backups/dumps/*.dump | tail -n 1); cd /backups/dumps && sha256sum -c "$(basename "$f").sha256"'

say "certificate renewal (simulated certbot deploy hook)"
old_fp="$(checks fingerprints | tr -d '\r')"
"${DC[@]}" run --rm --no-deps -T --entrypoint sh cert-init -c "
  set -e; d=/etc/letsencrypt/live/$DOMAIN; mkdir -p \$d
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 30 -subj /CN=$DOMAIN \
    -addext subjectAltName=DNS:$DOMAIN -keyout \$d/privkey.pem -out \$d/fullchain.pem 2>/dev/null
  RENEWED_LINEAGE=\$d /opt/tvt/deploy-hook.sh"
nginx_renewed() { f="$(checks fingerprints | tr -d '\r')"; [ "${f%% *}" != "${old_fp%% *}" ]; }
check "nginx reloaded the renewed certificate by itself" wait_until 30 nginx_renewed
new_fp="$(checks fingerprints | tr -d '\r')"
check "MQTTS still serves the old certificate before the reload script" test "${new_fp##* }" = "${old_fp##* }"
TVT_COMPOSE_ARGS="-p $P --env-file $ENV_FILE -f $REPO/deploy/docker-compose.prod.yml" \
  TVT_CERT_FILE="$SMOKE_DIR/certs/live/fullchain.pem" TVT_MQTTS_HOST=localhost TVT_MQTTS_PORT=$MQTTS_PORT TVT_DOMAIN=$DOMAIN \
  bash "$REPO/deploy/scripts/mqtts-cert-reload.sh"
sleep 5
wait_until 300 server_healthy || die "tvt-server did not come back after the MQTTS reload"
mqtts_renewed() { f="$(checks fingerprints | tr -d '\r')"; [ "nginx=${f##*mqtts=}" = "${f%% *}" ]; }
check "after mqtts-cert-reload.sh, MQTTS serves the renewed certificate" wait_until 120 mqtts_renewed
"${DC[@]}" logs tvt-server | grep -c "applying TimescaleDB policies" | xargs -I{} echo "  info policy step ran {} times (idempotent restart)"
expect_eq "policies still in place after restart" "2" "$(psql_main "select count(*) from timescaledb_information.jobs where hypertable_name = 'ts_kv'")"
check "mqtts-cert-reload.sh is a no-op when current" env TVT_COMPOSE_ARGS="-p $P --env-file $ENV_FILE -f $REPO/deploy/docker-compose.prod.yml" \
  TVT_CERT_FILE="$SMOKE_DIR/certs/live/fullchain.pem" TVT_MQTTS_HOST=localhost TVT_MQTTS_PORT=$MQTTS_PORT TVT_DOMAIN=$DOMAIN \
  bash "$REPO/deploy/scripts/mqtts-cert-reload.sh"

say "container hardening (M9)"
for s in postgres tvt-server nginx backup; do
  cid="$("${DC[@]}" ps -q "$s")"
  expect_eq "$s drops all capabilities" "[ALL]" "$(docker inspect -f '{{.HostConfig.CapDrop}}' "$cid")"
  check "$s has no-new-privileges" test -n "$(docker inspect -f '{{.HostConfig.SecurityOpt}}' "$cid" | grep 'no-new-privileges:true')"
  expect_eq "$s is not privileged" "false" "$(docker inspect -f '{{.HostConfig.Privileged}}' "$cid")"
done
sid="$("${DC[@]}" ps -q tvt-server)"
expect_eq "tvt-server root filesystem is read-only" "true" "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}}' "$sid")"
expect_eq "tvt-server has no added capabilities" "[]" "$(docker inspect -f '{{.HostConfig.CapAdd}}' "$sid")"
expect_eq "tvt-server runs as uid 799" "799" "$("${DC[@]}" exec -T tvt-server id -u | tr -d '\r')"
ro_probe() { ! "${DC[@]}" exec -T tvt-server sh -c 'touch /var/log/tvt/probe'; }   # tvt owns it, but the root fs is read-only
check "tvt-server cannot write outside /tmp and /data" ro_probe
check "tvt-server can write /tmp" "${DC[@]}" exec -T tvt-server sh -c 'touch /tmp/tvt-probe && rm /tmp/tvt-probe'

say "continuous aggregates and metrics endpoint (M9)"
expect_eq "continuous aggregates ts_kv_1h and ts_kv_1d" "ts_kv_1d,ts_kv_1h" "$(psql_main "select string_agg(view_name, ',' order by view_name) from timescaledb_information.continuous_aggregates")"
expect_eq "aggregate policy jobs (refresh + compression + retention, x2)" "6" "$(psql_main "select count(*) from timescaledb_information.jobs where hypertable_name in ('ts_kv_1h', 'ts_kv_1d')")"
expect_eq "nginx hides /actuator" "404" "$(curl -sk -o /dev/null -w '%{http_code}' "https://localhost:$HTTPS_PORT/actuator/prometheus")"
expect_eq "nginx hides /actuator with the token" "404" "$(curl -sk -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $METRICS_TOKEN" "https://localhost:$HTTPS_PORT/actuator/prometheus")"
metrics_status() { "${DC[@]}" exec -T nginx sh -c "wget -S -q -O /dev/null $1 http://tvt-server:8080/actuator/prometheus 2>&1 | awk '/^ *HTTP\\//{print \$2}' | tail -n 1"; }
expect_eq "metrics without the token (internal network)" "401" "$(metrics_status '' | tr -d '\r')"
expect_eq "metrics with the token (internal network)" "200" "$(metrics_status "--header='Authorization: Bearer $METRICS_TOKEN'" | tr -d '\r')"

say "monitoring profile: Prometheus and Grafana (M9)"
"${DCM[@]}" up -d prometheus grafana
prom_q() { "${DCM[@]}" exec -T prometheus wget -q -O - "http://localhost:9090/api/v1/query?query=$1"; }
scraped() { prom_q 'up%7Bjob%3D%22tanuvintech%22%7D' | grep -q '"value":\[[0-9.]*,"1"\]'; }
check "Prometheus scrapes tvt-server with the token (up == 1)" wait_until 120 scraped
check "Prometheus has the ingest queue gauge" test -n "$(prom_q 'tvt_ingest_queue_depth' | grep '"result":\[{')"
check "Prometheus has the WebSocket and DB pool gauges" test -n "$(prom_q 'tvt_ws_sessions' | grep '"result":\[{')" -a -n "$(prom_q 'hikaricp_connections_active' | grep '"result":\[{')"
expect_eq "Prometheus root filesystem is read-only" "true" "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}}' "$("${DCM[@]}" ps -q prometheus)")"
graf() { "${DCM[@]}" exec -T grafana wget -q -O - "http://admin:$GRAFANA_PASSWORD@localhost:3000$1"; }
graf_up() { graf /api/health | grep -q '"database": *"ok"'; }
check "Grafana is up" wait_until 120 graf_up
graf_dash() { graf /api/dashboards/uid/tanuvintech-overview | grep -q '"title":"Tanuvintech overview"'; }   # provisioned just after Grafana is up
check "Grafana provisioned the Tanuvintech overview dashboard" wait_until 60 graf_dash
check "Grafana datasource reaches Prometheus" test -n "$(graf '/api/datasources/uid/tvt-prometheus/health' | grep '"status":"OK"')"
check "Grafana refuses the default admin password" test -z "$("${DCM[@]}" exec -T grafana wget -q -O - http://admin:admin@localhost:3000/api/org 2>/dev/null)"
expect_eq "Grafana port bound to loopback only" "127.0.0.1" "$(docker inspect -f '{{(index (index .HostConfig.PortBindings "3000/tcp") 0).HostIp}}' "$("${DCM[@]}" ps -q grafana)")"
"${DCM[@]}" stop prometheus grafana >/dev/null

say "no container restarted unexpectedly"
for s in postgres nginx backup; do
  expect_eq "$s restarts" "0" "$(docker inspect -f '{{.RestartCount}}' "$("${DC[@]}" ps -q "$s")")"
done

say "result"
if [ "$FAILS" -eq 0 ]; then echo "SMOKE TEST PASSED"; else echo "SMOKE TEST FAILED ($FAILS)"; exit 1; fi
