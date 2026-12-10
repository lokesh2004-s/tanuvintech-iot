// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.rule;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.tanuvintech.common.rule.TvtRuleNodeScope;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.api.RuleNode;

import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** The §7 node subset and the TBEL-only rule (docs/RULE_NODES.md). */
class TvtRuleNodeScopeTest {

    private static final String P = "org.thingsboard.rule.engine.";

    @AfterEach
    void resetJs() {
        TvtRuleNodeScope.setJsEnabled(false);
    }

    private static Set<String> allRuleNodeClasses() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RuleNode.class));
        return scanner.findCandidateComponents("org.thingsboard.rule.engine").stream()
                .map(d -> d.getBeanClassName()).collect(Collectors.toCollection(TreeSet::new));
    }

    @Test
    void everyListedNodeExistsInTheCeBase() {
        Set<String> all = allRuleNodeClasses();
        assertThat(all).containsAll(TvtRuleNodeScope.IN.keySet());
        assertThat(all).containsAll(TvtRuleNodeScope.OUT);
        assertThat(TvtRuleNodeScope.IN.keySet()).doesNotContainAnyElementsOf(TvtRuleNodeScope.OUT);
        assertThat(TvtRuleNodeScope.IN).hasSize(46);
    }

    @Test
    void hiddenNodesAreExactlyTheDocumentedOnes() {
        Set<String> hidden = new TreeSet<>(allRuleNodeClasses());
        hidden.removeAll(TvtRuleNodeScope.IN.keySet());
        hidden.removeAll(TvtRuleNodeScope.OUT);
        // docs/RULE_NODES.md "Hidden nodes": CE nodes that §7 does not list. Keep the two in step.
        assertThat(hidden).containsExactlyInAnyOrder(
                P + "action.TbAssignToCustomerNode",
                P + "action.TbUnassignFromCustomerNode",
                P + "action.TbCopyAttributesToEntityViewNode",
                P + "delay.TbMsgDelayNode",
                P + "filter.TbCheckRelationNode",
                P + "filter.TbMsgTypeFilterNode",
                P + "filter.TbOriginatorTypeFilterNode",
                P + "geo.TbGpsGeofencingActionNode",
                P + "geo.TbGpsGeofencingFilterNode",
                P + "metadata.TbFetchDeviceCredentialsNode",
                P + "metadata.TbGetCustomerDetailsNode",
                P + "metadata.TbGetDeviceAttrNode",
                P + "metadata.TbGetTenantDetailsNode",
                P + "profile.TbDeviceProfileNode",
                P + "rest.TbSendRestApiCallReplyNode",
                P + "transaction.TbSynchronizationBeginNode",
                P + "transaction.TbSynchronizationEndNode",
                P + "transform.TbSplitArrayMsgNode");
    }

    @Test
    void outAndHiddenNodesAreRefused() {
        assertThat(TvtRuleNodeScope.refusal(P + "kafka.TbKafkaNode", JacksonUtil.newObjectNode())).contains("§7 OUT");
        assertThat(TvtRuleNodeScope.refusal(P + "ai.TbAiNode", null)).contains("TbAiNode");
        assertThat(TvtRuleNodeScope.refusal(P + "geo.TbGpsGeofencingFilterNode", null)).contains("not in the §7 node subset");
        assertThat(TvtRuleNodeScope.refusal("com.example.CustomNode", null)).isNotNull();
        assertThat(TvtRuleNodeScope.refusal(null, null)).isNotNull();
        assertThat(TvtRuleNodeScope.refusal(P + "telemetry.TbMsgTimeseriesNode", JacksonUtil.newObjectNode())).isNull();
    }

    @Test
    void javaScriptIsRefusedUnlessEnabled() {
        String filter = P + "filter.TbJsFilterNode";
        ObjectNode js = JacksonUtil.newObjectNode().put("scriptLang", "JS").put("jsScript", "return true;");
        ObjectNode tbel = JacksonUtil.newObjectNode().put("scriptLang", "TBEL").put("tbelScript", "return true;");
        ObjectNode legacy = JacksonUtil.newObjectNode().put("jsScript", "return true;");
        assertThat(TvtRuleNodeScope.refusal(filter, js)).contains("JavaScript is disabled");
        assertThat(TvtRuleNodeScope.refusal(filter, legacy)).as("no scriptLang = CE runs it as JavaScript").contains("JavaScript");
        assertThat(TvtRuleNodeScope.refusal(filter, tbel)).isNull();
        // a non-script node without scriptLang is fine
        assertThat(TvtRuleNodeScope.refusal(P + "transform.TbRenameKeysNode", JacksonUtil.newObjectNode())).isNull();

        TvtRuleNodeScope.setJsEnabled(true);
        assertThat(TvtRuleNodeScope.refusal(filter, js)).isNull();
        assertThat(TvtRuleNodeScope.refusal(P + "kafka.TbKafkaNode", js)).as("OUT stays OUT").isNotNull();
    }

    @Test
    void sendEmailNodeUsesThePlatformMailServerOnly() {
        String node = P + "mail.TbSendEmailNode";
        assertThat(TvtRuleNodeScope.refusal(node, JacksonUtil.newObjectNode().put("useSystemSmtpSettings", true))).isNull();
        assertThat(TvtRuleNodeScope.refusal(node, JacksonUtil.newObjectNode().put("useSystemSmtpSettings", false)
                .put("smtpHost", "smtp.example.test"))).contains("TVT_MAIL_");
    }

    @Test
    void policyBeanAppliesTheFlag() {
        new TvtScriptPolicy(true).apply();
        assertThat(TvtRuleNodeScope.isJsEnabled()).isTrue();
        new TvtScriptPolicy(false).apply();
        assertThat(TvtRuleNodeScope.isJsEnabled()).isFalse();
    }

}
