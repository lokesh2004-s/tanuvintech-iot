// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.common.security;

import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;

import java.security.SecureRandom;

/**
 * Device access tokens at rest (M3, LEDGER tvt_m2_device_token_hashing, docs/SECURITY.md "Device credentials").
 * <ul>
 *     <li>The database keeps only {@link TokenHashes#hash(String)} of an access token in
 *     {@code device_credentials.credentials_id}; lookups by the transports hash the presented token first.</li>
 *     <li>The API never returns a stored hash. It returns a short {@linkplain #mask(String) mask} instead, which
 *     a client may send back unchanged to mean "keep the current token".</li>
 *     <li>A token chosen by a user must be {@value #MIN_LENGTH}–{@value #MAX_LENGTH} characters of
 *     {@code A-Z a-z 0-9 - _ . ~} (safe in URLs, shell commands, JSON and YAML); generated tokens are {@value #GENERATED_LENGTH} characters from a secure generator.</li>
 * </ul>
 */
public final class DeviceAccessTokens {

    public static final String MASK_PREFIX = "tvt-hidden:";
    public static final int MIN_LENGTH = 16;
    public static final int MAX_LENGTH = 256;
    public static final int GENERATED_LENGTH = 24;

    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private DeviceAccessTokens() {
    }

    public static String hash(String token) {
        return TokenHashes.hash(token);
    }

    public static boolean isHashed(String value) {
        return TokenHashes.isHashed(value);
    }

    /** The value the API shows instead of a stored hash: a fixed prefix and 8 characters of the hash. */
    public static String mask(String storedHash) {
        if (!isHashed(storedHash)) {
            return null;
        }
        String body = storedHash.substring(TokenHashes.PREFIX.length());
        return MASK_PREFIX + body.substring(0, Math.min(8, body.length()));
    }

    public static boolean isMask(String value) {
        return value != null && value.startsWith(MASK_PREFIX);
    }

    /**
     * Stands in for a hashed token inside generated connection text (commands, docker-compose). Only characters
     * that need no escaping in shell, JSON, YAML or URLs, so the API layer can replace it reliably.
     */
    public static final String SENTINEL = "TVTxACCESSxTOKENxSENTINEL";

    /** A copy of {@code credentials} whose hashed access token is replaced by {@link #SENTINEL}. */
    public static DeviceCredentials withSentinel(DeviceCredentials credentials) {
        if (credentials == null || credentials.getCredentialsType() != DeviceCredentialsType.ACCESS_TOKEN
                || !isHashed(credentials.getCredentialsId())) {
            return credentials;
        }
        DeviceCredentials copy = new DeviceCredentials(credentials);
        copy.setCredentialsId(SENTINEL);
        return copy;
    }

    public static String generate() {
        char[] out = new char[GENERATED_LENGTH];
        for (int i = 0; i < out.length; i++) {
            out[i] = ALPHABET[RANDOM.nextInt(ALPHABET.length)];
        }
        return new String(out);
    }

    /** Returns an error message for a token a user chose, or {@code null} when it is acceptable. */
    public static String validatePlain(String token) {
        if (token == null || token.isEmpty()) {
            return "Access token should be specified!";
        }
        if (isHashed(token) || isMask(token)) {
            return "Access token must not start with '" + TokenHashes.PREFIX + "' or '" + MASK_PREFIX + "'!";
        }
        if (token.length() < MIN_LENGTH || token.length() > MAX_LENGTH) {
            return "Access token must be " + MIN_LENGTH + " to " + MAX_LENGTH + " characters long!";
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~';
            if (!ok) {
                return "Access token may only contain letters, digits and - _ . ~";
            }
        }
        return null;
    }

}
