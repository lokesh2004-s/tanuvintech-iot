// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.common.cf;

import org.thingsboard.server.common.data.cf.CalculatedFieldType;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * The calculated-field scope (M7, docs/ARCHITECTURE.md §4 "calc-fields" and "alarms", LEDGER tvt_m7_cf_types).
 * <p>
 * The CE 4.3 engine runs every calculated field. Tanuvintech offers three types:
 * <ul>
 *     <li>{@link CalculatedFieldType#SIMPLE}: an arithmetic expression over the arguments;</li>
 *     <li>{@link CalculatedFieldType#SCRIPT}: a TBEL script (CE runs calculated-field scripts in TBEL only, with the
 *     M6 limits {@code TVT_SCRIPT_TIMEOUT_MS}, {@code TVT_SCRIPT_MAX_MEMORY_MB} and {@code TVT_SCRIPT_MAX_ERRORS});</li>
 *     <li>{@link CalculatedFieldType#ALARM}: alarm rules ({@code /api/alarm/rule}), whose conditions are simple
 *     argument filters or TBEL expressions.</li>
 * </ul>
 * Geofencing, propagation and the two aggregation types are not in the ARCHITECTURE.md scope ("script/simple"). They
 * are refused when a calculated field is saved and are not offered in the UI. Widening the set is an owner decision.
 */
public final class TvtCalculatedFieldScope {

    /** Types that can be saved. */
    public static final Set<CalculatedFieldType> IN =
            Collections.unmodifiableSet(EnumSet.of(CalculatedFieldType.SIMPLE, CalculatedFieldType.SCRIPT, CalculatedFieldType.ALARM));

    private TvtCalculatedFieldScope() {
    }

    public static boolean isAllowed(CalculatedFieldType type) {
        return type != null && IN.contains(type);
    }

    /** Why {@code type} cannot be saved, or {@code null} when it can. */
    public static String refusalReason(CalculatedFieldType type) {
        if (type == null) {
            return "Calculated field type is required.";
        }
        if (isAllowed(type)) {
            return null;
        }
        return "Calculated field type '" + type.getDisplayName() + "' is not available in Tanuvintech. "
                + "Available types: Simple, Script (TBEL) and Alarm rules.";
    }

}
