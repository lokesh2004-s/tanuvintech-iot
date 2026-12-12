# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech certbot image: Let's Encrypt issuance/renewal (run.sh) and the one-shot cert-init step.
# Build context: repository root.
FROM certbot/certbot:v5.11.0

# Security fixes released after the base image was built (M9). setuptools and wheel (build tools, CVE-2025-47273) are not needed
# at run time
RUN apk upgrade --no-cache && pip uninstall -y setuptools wheel

COPY --chmod=0755 deploy/certbot/cert-init.sh deploy/certbot/deploy-hook.sh deploy/certbot/run.sh /opt/tvt/
ENTRYPOINT ["/opt/tvt/run.sh"]
