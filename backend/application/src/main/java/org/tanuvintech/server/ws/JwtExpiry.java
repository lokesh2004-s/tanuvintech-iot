// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.ws;

import com.fasterxml.jackson.databind.JsonNode;
import org.thingsboard.common.util.JacksonUtil;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Reads the {@code exp} claim of a JWT that has already been verified (the signature is not checked here).
 * The WebSocket handler keeps it per session so that a command arriving after the access token expired is answered
 * with error 2 and the socket is closed (docs/WEBSOCKET.md "Error codes").
 */
public final class JwtExpiry {

    private JwtExpiry() {
    }

    /** Expiry in epoch milliseconds, or {@link Long#MAX_VALUE} if the token has no readable exp claim. */
    public static long expiresAtMillis(String verifiedJwt) {
        if (verifiedJwt == null) {
            return Long.MAX_VALUE;
        }
        String[] parts = verifiedJwt.split("\\.");
        if (parts.length < 2) {
            return Long.MAX_VALUE;
        }
        try {
            byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode claims = JacksonUtil.toJsonNode(new String(payload, StandardCharsets.UTF_8));
            JsonNode exp = claims == null ? null : claims.get("exp");
            return exp != null && exp.canConvertToLong() ? exp.asLong() * 1000L : Long.MAX_VALUE;
        } catch (RuntimeException e) {
            return Long.MAX_VALUE;
        }
    }
}
