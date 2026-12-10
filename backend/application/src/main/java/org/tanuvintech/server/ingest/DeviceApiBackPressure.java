// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.ingest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.tanuvintech.server.transport.IngestGate;

import java.nio.charset.StandardCharsets;

/**
 * HTTP half of the transport back-pressure (ARCHITECTURE.md §6, DEVICE_API.md "Back-pressure"): while the ingest
 * queue is full, device uploads ({@code POST /api/v1/{token}/telemetry}, {@code /attributes} and {@code /rpc}) are
 * answered with 429 and a {@code Retry-After} header before the token is looked up, so an overloaded server spends
 * nothing on them. Reads, RPC replies and provisioning are not gated.
 */
@Configuration
@RequiredArgsConstructor
public class DeviceApiBackPressure implements WebMvcConfigurer {

    static final String BODY = "{\"status\":429,\"errorCode\":\"INGEST_QUEUE_FULL\",\"message\":\"Ingest queue is full, retry later\"}";

    private final IngestGate gate;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new Interceptor(gate))
                .addPathPatterns("/api/v1/*/telemetry", "/api/v1/*/attributes", "/api/v1/*/rpc");
    }

    @RequiredArgsConstructor
    static final class Interceptor implements HandlerInterceptor {

        private final IngestGate gate;

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
            if (!"POST".equalsIgnoreCase(request.getMethod()) || !gate.isFull()) {
                return true;
            }
            gate.onHttpRejected();
            response.setStatus(429);
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(gate.getRetryAfterSeconds()));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getOutputStream().write(BODY.getBytes(StandardCharsets.UTF_8));
            return false;
        }
    }

}
