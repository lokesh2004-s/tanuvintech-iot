# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech certbot image: Let's Encrypt issuance/renewal (run.sh) and the one-shot cert-init step.
# Build context: repository root.
FROM certbot/certbot:v5.11.0

COPY --chmod=0755 deploy/certbot/cert-init.sh deploy/certbot/deploy-hook.sh deploy/certbot/run.sh /opt/tvt/
ENTRYPOINT ["/opt/tvt/run.sh"]
