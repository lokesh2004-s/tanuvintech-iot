// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.config;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * The public address used in every link the server hands out: activation and password-reset mails, login links,
 * device connection commands (docs/SECURITY.md "Activation and reset links").
 * <p>
 * CE built it from the request, so a password reset requested with a forged {@code Host} header mailed the victim a
 * link, with a valid token, to the attacker's site. The address now comes from configuration only:
 * <ol>
 *   <li>the base URL in the general settings, if the administrator ticked "prohibit to use hostname from client
 *       request headers";</li>
 *   <li>{@code tvt.base-url} ({@code TVT_BASE_URL}; both compose files set it);</li>
 *   <li>the base URL in the general settings.</li>
 * </ol>
 */
@Component
public class TvtLinkBaseUrl {

    static final String DEFAULT = "http://localhost:8080";

    private final String configured;

    public TvtLinkBaseUrl(@Value("${tvt.base-url:}") String baseUrl) {
        this.configured = isBlank(baseUrl) ? null : checked(baseUrl.trim());
    }

    /** @param general the stored general settings, may be null */
    public String resolve(JsonNode general) {
        String stored = general == null ? "" : general.path("baseUrl").asText("").trim();
        boolean storedWins = general != null && general.path("prohibitDifferentUrl").asBoolean(false);
        if (configured != null && !(storedWins && !stored.isEmpty())) {
            return configured;
        }
        return stored.isEmpty() ? DEFAULT : withoutTrailingSlash(stored);
    }

    private static String checked(String url) {
        try {
            URI uri = new URI(url);
            boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            if (http && uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null) {
                return withoutTrailingSlash(url);
            }
        } catch (URISyntaxException e) {
            // reported below
        }
        throw new IllegalStateException("TVT_BASE_URL must be the public address of the server, like https://iot.example.com (was " + url + ")");
    }

    private static String withoutTrailingSlash(String url) {
        return url.replaceAll("/+$", "");
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
