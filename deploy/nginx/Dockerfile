# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech web image: serves the built UI and proxies the API. Build context: repository root.
# Expects the UI build from: (cd ui && yarn build:prod)
# TVT_NGINX_MODE=local (default, plain HTTP, M0) or production (TLS, see deploy/docker-compose.prod.yml).
FROM nginx:1.30.9-alpine

# Security fixes released after the base image was built (M9)
RUN apk upgrade --no-cache
RUN rm -f /etc/nginx/conf.d/default.conf
COPY deploy/nginx/tvt-log.conf /etc/nginx/conf.d/00-tvt-log.conf
COPY deploy/nginx/tvt.conf /etc/nginx/conf.d/tvt.conf
COPY deploy/nginx/tvt-prod.conf.template /etc/nginx/templates/tvt-prod.conf.template
COPY deploy/nginx/snippets /etc/nginx/snippets
COPY --chmod=0755 deploy/nginx/tvt-mode.sh /docker-entrypoint.d/05-tvt-mode.sh
COPY deploy/nginx/docs /usr/share/nginx/docs
COPY deploy/nginx/errors /usr/share/nginx/tvt-errors
COPY ui/target/generated-resources/public /usr/share/nginx/html
# Compressed copies for gzip_static (snippets/tvt-static.conf)
RUN find /usr/share/nginx/html -type f -size +1k \( -name '*.js' -o -name '*.css' -o -name '*.json' -o -name '*.svg' -o -name '*.html' \) -exec gzip -9 -k {} +
# Licence and origin of the code served to browsers (library notices: /3rdpartylicenses.txt, fonts: /assets/fonts/*-OFL.txt)
COPY LICENSE /usr/share/nginx/html/LICENSE.txt
COPY NOTICE /usr/share/nginx/html/NOTICE.txt
