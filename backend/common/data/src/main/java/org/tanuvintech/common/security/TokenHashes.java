// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.common.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * One-way hashes for high-entropy bearer secrets (refresh tokens, activation and password-reset tokens).
 * <p>
 * These secrets are random (at least 30 characters from a secure generator, or signed JWTs), so a single
 * SHA-256 is enough: there is nothing to brute-force, and lookups by hash stay index-friendly. Passwords
 * are NOT hashed here; they use BCrypt (cost 12). See docs/SECURITY.md "Secrets at rest".
 * <p>
 * Stored values carry the {@value #PREFIX} prefix so a stored hash is never mistaken for a plaintext token
 * (and so tokens written before M2, which were plaintext, simply stop matching).
 */
public final class TokenHashes {

    public static final String PREFIX = "h1$";

    private TokenHashes() {
    }

    public static String hash(String token) {
        if (token == null) {
            return null;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public static boolean isHashed(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /** Hashes {@code value} unless it is already a stored hash. */
    public static String hashIfPlain(String value) {
        return value == null || isHashed(value) ? value : hash(value);
    }

}
