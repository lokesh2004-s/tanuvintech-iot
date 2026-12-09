# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech web image: serves the built UI and proxies the API. Build context: repository root.
# Expects the UI build from: (cd ui && yarn build:prod)
FROM nginx:1.29-alpine

RUN rm -f /etc/nginx/conf.d/default.conf
COPY deploy/nginx/tvt.conf /etc/nginx/conf.d/tvt.conf
COPY deploy/nginx/docs /usr/share/nginx/docs
COPY ui/target/generated-resources/public /usr/share/nginx/html
