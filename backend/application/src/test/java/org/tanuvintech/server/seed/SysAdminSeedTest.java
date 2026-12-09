// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.seed;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SysAdminSeedTest {

    @Test
    void acceptsValidSeed() {
        SysAdminSeed seed = SysAdminSeed.resolve("  admin@example.test ", "a-long-password");
        assertThat(seed.email()).isEqualTo("admin@example.test");
        assertThat(seed.password()).isEqualTo("a-long-password");
    }

    @Test
    void rejectsMissingValues() {
        assertThatThrownBy(() -> SysAdminSeed.resolve(null, "a-long-password")).hasMessageContaining("TVT_SEED_SYSADMIN_EMAIL");
        assertThatThrownBy(() -> SysAdminSeed.resolve("admin@example.test", "")).hasMessageContaining("TVT_SEED_SYSADMIN_PASSWORD");
    }

    @Test
    void rejectsInvalidEmail() {
        assertThatThrownBy(() -> SysAdminSeed.resolve("not-an-email", "a-long-password")).hasMessageContaining("valid email");
    }

    @Test
    void rejectsUpstreamDefaults() {
        assertThatThrownBy(() -> SysAdminSeed.resolve("sysadmin@thingsboard.org", "a-long-password")).hasMessageContaining("upstream default");
        assertThatThrownBy(() -> SysAdminSeed.resolve("admin@example.test", "sysadmin")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsShortPassword() {
        assertThatThrownBy(() -> SysAdminSeed.resolve("admin@example.test", "short")).hasMessageContaining("at least 12");
    }

    @Test
    void toStringHidesPassword() {
        assertThat(SysAdminSeed.resolve("admin@example.test", "a-long-password").toString())
                .doesNotContain("a-long-password").contains("<redacted>");
    }
}
