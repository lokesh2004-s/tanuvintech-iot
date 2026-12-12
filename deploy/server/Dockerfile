# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech server image (monolith). Build context: repository root.
# Expects the boot jar from: mvn -f backend/pom.xml -pl application -am package
FROM eclipse-temurin:17-jre-noble

RUN apt-get update \
 && apt-get upgrade -y \
 && apt-get install -y --no-install-recommends postgresql-client curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd -r -g 799 tvt && useradd -r -u 799 -g tvt -d /data tvt \
 && mkdir -p /usr/share/tvt/bin /usr/share/tvt/data /var/log/tvt /data \
 && chown -R tvt:tvt /var/log/tvt /data

COPY LICENSE NOTICE /usr/share/tvt/
COPY backend/application/src/main/data /usr/share/tvt/data
# Same as the upstream copy-data step: installer SQL from dao/ goes into data/sql
COPY backend/dao/src/main/resources/sql /usr/share/tvt/data/sql
COPY backend/application/target/thingsboard-*-boot.jar /usr/share/tvt/bin/tvt-server.jar
COPY deploy/server/sql /usr/share/tvt/data/sql/tvt
COPY --chmod=0755 deploy/server/entrypoint.sh /usr/share/tvt/bin/entrypoint.sh

USER tvt
# Server state (calculated-field RocksDB store under ${user.home}) lives on the tvtdata volume; /data is the tvt home
WORKDIR /data
EXPOSE 8080 1883
ENTRYPOINT ["/usr/share/tvt/bin/entrypoint.sh"]
