// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.rule;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.tanuvintech.common.rule.TvtRuleNodeScope;

/**
 * Applies {@code tvt.scripts.js-enabled} (D13: TBEL only, JavaScript off) to {@link TvtRuleNodeScope}, which the
 * rule-chain save validator, the rule-node actor, the rule-node script factory and the script test endpoint read.
 */
@Slf4j
@Component
public class TvtScriptPolicy {

    private final boolean jsEnabled;

    public TvtScriptPolicy(@Value("${tvt.scripts.js-enabled:false}") boolean jsEnabled) {
        this.jsEnabled = jsEnabled;
    }

    @PostConstruct
    public void apply() {
        TvtRuleNodeScope.setJsEnabled(jsEnabled);
        if (jsEnabled) {
            log.warn("tvt.scripts.js-enabled=true: rule nodes may run JavaScript (D13 default is TBEL only)");
        }
    }

    public boolean isJsEnabled() {
        return jsEnabled;
    }

}
