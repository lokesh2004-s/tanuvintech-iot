// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.rule;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.thingsboard.rule.engine.api.RuleNode;
import org.thingsboard.server.service.component.AnnotationComponentDiscoveryService;

import static org.assertj.core.api.Assertions.assertThat;

/** M8 branding: rule-node help links served by /api/components point at the local /docs pages. */
class TvtRuleNodeDocUrlTest {

    @Test
    void upstreamDocLinksBecomeLocal() {
        assertThat(AnnotationComponentDiscoveryService.localDocUrl("https://thingsboard.io/docs/user-guide/rule-engine-2-0/nodes/filter/#script"))
                .isEqualTo("/docs/user-guide/rule-engine-2-0/nodes/filter/#script");
        assertThat(AnnotationComponentDiscoveryService.localDocUrl("http://www.thingsboard.io/docs/x")).isEqualTo("/docs/x");
        assertThat(AnnotationComponentDiscoveryService.localDocUrl("")).isEmpty();
        assertThat(AnnotationComponentDiscoveryService.localDocUrl("/docs/already-local")).isEqualTo("/docs/already-local");
    }

    @Test
    void everyRuleNodeDocLinkIsLocalAfterRewrite() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RuleNode.class));
        int checked = 0;
        for (var bd : scanner.findCandidateComponents("org.thingsboard.rule.engine")) {
            RuleNode node = Class.forName(bd.getBeanClassName()).getAnnotation(RuleNode.class);
            String url = AnnotationComponentDiscoveryService.localDocUrl(node.docUrl());
            assertThat(url).as(bd.getBeanClassName()).doesNotContainIgnoringCase("thingsboard.io");
            checked++;
        }
        assertThat(checked).isGreaterThan(50);
    }
}