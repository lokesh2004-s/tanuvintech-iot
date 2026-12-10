// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.cf;

import org.junit.jupiter.api.Test;
import org.tanuvintech.common.cf.TvtCalculatedFieldScope;
import org.thingsboard.server.common.data.cf.CalculatedFieldType;

import static org.assertj.core.api.Assertions.assertThat;

class TvtCalculatedFieldScopeTest {

    @Test
    void simpleScriptAndAlarmAreIn() {
        assertThat(TvtCalculatedFieldScope.IN)
                .containsExactlyInAnyOrder(CalculatedFieldType.SIMPLE, CalculatedFieldType.SCRIPT, CalculatedFieldType.ALARM);
        for (CalculatedFieldType t : TvtCalculatedFieldScope.IN) {
            assertThat(TvtCalculatedFieldScope.refusalReason(t)).isNull();
        }
    }

    @Test
    void everyOtherCeTypeIsRefusedWithAReason() {
        for (CalculatedFieldType t : CalculatedFieldType.values()) {
            if (!TvtCalculatedFieldScope.IN.contains(t)) {
                assertThat(TvtCalculatedFieldScope.isAllowed(t)).isFalse();
                assertThat(TvtCalculatedFieldScope.refusalReason(t)).contains(t.getDisplayName()).contains("not available");
            }
        }
    }

    @Test
    void missingTypeIsRefused() {
        assertThat(TvtCalculatedFieldScope.isAllowed(null)).isFalse();
        assertThat(TvtCalculatedFieldScope.refusalReason(null)).contains("required");
    }

}
