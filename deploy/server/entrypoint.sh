#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech server entrypoint: waits for PostgreSQL, installs the schema and system data on an empty
# database (first start only), then runs the server. Secrets come only from the environment.
set -eu

: "${TVT_DB_HOST:?TVT_DB_HOST is required}"
: "${TVT_DB_NAME:?TVT_DB_NAME is required}"
: "${TVT_DB_USER:?TVT_DB_USER is required}"
: "${TVT_DB_PASSWORD:?TVT_DB_PASSWORD is required}"
TVT_DB_PORT="${TVT_DB_PORT:-5432}"
JAVA_OPTS="${JAVA_OPTS:-}"
JAR=/usr/share/tvt/bin/tvt-server.jar

export SPRING_DATASOURCE_URL="jdbc:postgresql://${TVT_DB_HOST}:${TVT_DB_PORT}/${TVT_DB_NAME}"
export SPRING_DATASOURCE_USERNAME="${TVT_DB_USER}"
export SPRING_DATASOURCE_PASSWORD="${TVT_DB_PASSWORD}"
export PGHOST="${TVT_DB_HOST}" PGPORT="${TVT_DB_PORT}" PGDATABASE="${TVT_DB_NAME}" PGUSER="${TVT_DB_USER}" PGPASSWORD="${TVT_DB_PASSWORD}"

echo "tvt: waiting for PostgreSQL at ${TVT_DB_HOST}:${TVT_DB_PORT}..."
tries=0
until pg_isready -q; do
  tries=$((tries + 1))
  if [ "$tries" -ge 60 ]; then echo "tvt: PostgreSQL did not become ready" >&2; exit 1; fi
  sleep 2
done

# Installed = the installer got as far as creating the first sysadmin (a half-finished install is retried).
has_users="$(psql -tAc "select to_regclass('public.tb_user') is not null")"
installed=f
if [ "$has_users" = "t" ]; then
  installed="$(psql -tAc "select exists(select 1 from tb_user where authority = 'SYS_ADMIN')")"
fi
if [ "$installed" != "t" ]; then
  echo "tvt: database not installed yet, installing schema and system data (first start)..."
  # shellcheck disable=SC2086
  java $JAVA_OPTS -cp "$JAR" \
    -Dloader.main=org.thingsboard.server.ThingsboardInstallApplication \
    -Dinstall.data_dir=/usr/share/tvt/data \
    -Dinstall.load_demo=false \
    -Dinstall.upgrade=false \
    -Dspring.jpa.hibernate.ddl-auto=none \
    org.springframework.boot.loader.launch.PropertiesLauncher
  echo "tvt: install finished."
fi

echo "tvt: starting server..."
# shellcheck disable=SC2086
exec java $JAVA_OPTS -jar "$JAR"
