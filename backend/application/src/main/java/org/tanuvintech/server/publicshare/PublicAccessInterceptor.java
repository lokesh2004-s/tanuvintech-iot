// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.publicshare;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.nio.charset.StandardCharsets;

/**
 * HTTP half of the public-share guard ({@link PublicAccessGuard}): for requests made with a public (anonymous) token,
 * refuses anything but reads with 403 and applies the public rate limits (429 with Retry-After). Signed-in users are
 * not affected. Runs after Spring Security has authenticated the request.
 */
@Configuration
@RequiredArgsConstructor
public class PublicAccessInterceptor implements WebMvcConfigurer {

    static final String FORBIDDEN_BODY = "{\"status\":403,\"errorCode\":20,\"message\":\"Public dashboards are read-only\"}";
    static final String LIMIT_BODY = "{\"status\":429,\"errorCode\":33,\"message\":\"Too many requests from public dashboards, retry later\"}";

    private final PublicAccessGuard guard;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new Interceptor(guard)).addPathPatterns("/api/**");
    }

    @RequiredArgsConstructor
    static final class Interceptor implements HandlerInterceptor {

        private final PublicAccessGuard guard;

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
            if (request.getDispatcherType() != jakarta.servlet.DispatcherType.REQUEST) {
                return true; // async re-dispatch of a request that was already checked
            }
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !(auth.getPrincipal() instanceof SecurityUser user) || !PublicAccessGuard.isPublic(user)) {
                return true;
            }
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (!PublicAccessGuard.isReadOnlyRequest(request.getMethod(), path)) {
                write(response, 403, FORBIDDEN_BODY);
                return false;
            }
            long wait = guard.checkRate(user, request.getRemoteAddr());
            if (wait > 0) {
                response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(wait));
                write(response, 429, LIMIT_BODY);
                return false;
            }
            return true;
        }

        private static void write(HttpServletResponse response, int status, String body) throws java.io.IOException {
            response.setStatus(status);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        }
    }
}
