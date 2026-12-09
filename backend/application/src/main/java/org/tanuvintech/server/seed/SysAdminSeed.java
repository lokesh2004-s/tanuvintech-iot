// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.seed;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The first system administrator created by the installer.
 * <p>
 * The values come only from the seed configuration (environment variables
 * {@code TVT_SEED_SYSADMIN_EMAIL} and {@code TVT_SEED_SYSADMIN_PASSWORD}); nothing is hard-coded,
 * so the upstream default login is never created.
 */
public record SysAdminSeed(String email, String password) {

    public static final int MIN_PASSWORD_LENGTH = 12;

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    /** Validates the configured values and returns the seed, or fails with a message naming the variable to fix. */
    public static SysAdminSeed resolve(String email, String password) {
        String e = email == null ? "" : email.trim();
        String p = password == null ? "" : password;
        if (e.isEmpty()) {
            throw new IllegalStateException("TVT_SEED_SYSADMIN_EMAIL is not set. Set it in the seed config (deploy/seed/demo.env).");
        }
        if (!EMAIL.matcher(e).matches()) {
            throw new IllegalStateException("TVT_SEED_SYSADMIN_EMAIL is not a valid email address.");
        }
        if (e.toLowerCase(Locale.ROOT).endsWith("@thingsboard.org")) {
            throw new IllegalStateException("TVT_SEED_SYSADMIN_EMAIL must not use the upstream default domain.");
        }
        if (p.isBlank()) {
            throw new IllegalStateException("TVT_SEED_SYSADMIN_PASSWORD is not set. Set it in the seed config (deploy/seed/demo.env).");
        }
        if (p.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException("TVT_SEED_SYSADMIN_PASSWORD must be at least " + MIN_PASSWORD_LENGTH + " characters.");
        }
        if (p.equalsIgnoreCase("sysadmin")) {
            throw new IllegalStateException("TVT_SEED_SYSADMIN_PASSWORD must not be the upstream default.");
        }
        return new SysAdminSeed(e, p);
    }

    @Override
    public String toString() {
        return "SysAdminSeed[email=" + email + ", password=<redacted>]";
    }
}
