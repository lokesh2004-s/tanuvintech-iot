// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.metrics;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Protects the Spring Boot actuator ({@code /actuator/**}: the Prometheus endpoint) with a bearer token from the
 * environment (M9, docs/SECURITY.md "Metrics"). CE's web security permits every path outside {@code /api/**}, so
 * without this filter the endpoint would be open on port 8080.
 * <ul>
 *   <li>{@code TVT_METRICS_TOKEN} empty (default): every {@code /actuator} path answers 404, as if absent.</li>
 *   <li>set: requests need {@code Authorization: Bearer <token>}, else 401. The token must be at least 32 characters.</li>
 * </ul>
 * nginx never forwards {@code /actuator} (404 there too), so the endpoint is only reachable inside the Docker network,
 * where the optional Prometheus service scrapes it.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class TvtMetricsAccessFilter extends OncePerRequestFilter {

    public static final int MIN_TOKEN_LENGTH = 32;

    private final byte[] token;

    public TvtMetricsAccessFilter(@Value("${tvt.metrics.token:}") String token) {
        String t = token == null ? "" : token.trim();
        if (!t.isEmpty() && t.length() < MIN_TOKEN_LENGTH) {
            throw new IllegalStateException("TVT_METRICS_TOKEN must be at least " + MIN_TOKEN_LENGTH
                    + " characters (for example: openssl rand -hex 32)");
        }
        this.token = t.isEmpty() ? null : ("Bearer " + t).getBytes(StandardCharsets.UTF_8);
        log.info("Metrics endpoint /actuator: {}", this.token == null ? "off (TVT_METRICS_TOKEN not set)" : "bearer token required");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.equals("/actuator") || path.startsWith("/actuator/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (token == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String auth = request.getHeader("Authorization");
        if (auth == null || !MessageDigest.isEqual(token, auth.trim().getBytes(StandardCharsets.UTF_8))) {
            response.setHeader("WWW-Authenticate", "Bearer realm=\"tvt-metrics\"");
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        chain.doFilter(request, response);
    }
}
