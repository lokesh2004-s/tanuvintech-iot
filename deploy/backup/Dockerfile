# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech backup image. Built on the same TimescaleDB image as the database so pg_dump, pg_basebackup and
# the TimescaleDB extension always match the server version. Build context: repository root.
FROM timescale/timescaledb:2.32.3-pg16

# Security fixes released after the base image was built (M9)
RUN apk upgrade --no-cache

COPY --chmod=0755 deploy/backup/common.sh deploy/backup/backup-dump.sh deploy/backup/backup-base.sh \
     deploy/backup/restore-dump.sh deploy/backup/pitr-prepare.sh deploy/backup/entrypoint.sh /opt/tvt/
ENV PATH="/opt/tvt:${PATH}"
HEALTHCHECK --interval=5m --timeout=10s --start-period=30m \
  CMD find /backups/last-dump.ok -mmin -1560 | grep -q . || exit 1
ENTRYPOINT ["/opt/tvt/entrypoint.sh"]
CMD []
