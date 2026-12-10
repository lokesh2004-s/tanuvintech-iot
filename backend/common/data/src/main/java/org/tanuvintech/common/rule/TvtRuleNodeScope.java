// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.common.rule;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The rule-engine node subset (docs/ARCHITECTURE.md §7, docs/RULE_NODES.md) and the script policy (D13).
 * <p>
 * Only the nodes listed in {@link #IN} are offered in the rule-chain editor palette, accepted when a rule chain is
 * saved or imported, and started at runtime. Everything else in the CE code base is hidden: the §7 OUT nodes
 * ({@link #OUT}: AI, cloud connectors, Kafka/RabbitMQ, Twilio/SMS, Slack, edge, custom table) can never be enabled;
 * the other CE nodes that §7 does not list are hidden as well (see RULE_NODES.md "Hidden nodes").
 * <p>
 * Scripts are TBEL only: a node configuration that uses JavaScript (scriptLang JS, or a legacy script node without
 * scriptLang, which CE runs as JavaScript) is refused unless {@code tvt.scripts.js-enabled} is true.
 * The flag is static because the CE save-time validator is static; {@code TvtScriptPolicy} sets it at start-up.
 */
public final class TvtRuleNodeScope {

    private static final String P = "org.thingsboard.rule.engine.";

    /** §7 IN nodes, by class name, with the §7 category they belong to. */
    public static final Map<String, String> IN;

    /** §7 OUT nodes present in the CE base: never offered, never started, refused on save. */
    public static final Set<String> OUT = Set.of(
            P + "ai.TbAiNode",
            P + "aws.lambda.TbAwsLambdaNode",
            P + "aws.sns.TbSnsNode",
            P + "aws.sqs.TbSqsNode",
            P + "gcp.pubsub.TbPubSubNode",
            P + "mqtt.azure.TbAzureIotHubNode",
            P + "kafka.TbKafkaNode",
            P + "rabbitmq.TbRabbitMqNode",
            P + "sms.TbSendSmsNode",
            P + "notification.TbSlackNode",
            P + "edge.TbMsgPushToEdgeNode",
            P + "edge.TbMsgPushToCloudNode",
            P + "action.TbSaveToCustomCassandraTableNode"
    );

    /** Node types whose CE configuration carries a script (scriptLang + jsScript/tbelScript or alarm details). */
    public static final Set<String> SCRIPTED = Set.of(
            P + "filter.TbJsFilterNode",
            P + "filter.TbJsSwitchNode",
            P + "transform.TbTransformMsgNode",
            P + "action.TbLogNode",
            P + "debug.TbMsgGeneratorNode",
            P + "action.TbCreateAlarmNode",
            P + "action.TbClearAlarmNode"
    );

    static {
        Map<String, String> in = new LinkedHashMap<>();
        // Filter
        in.put(P + "filter.TbMsgTypeSwitchNode", "Filter");
        in.put(P + "filter.TbJsFilterNode", "Filter");
        in.put(P + "filter.TbJsSwitchNode", "Filter");
        in.put(P + "filter.TbCheckMessageNode", "Filter");
        in.put(P + "filter.TbDeviceTypeSwitchNode", "Filter");
        in.put(P + "filter.TbAssetTypeSwitchNode", "Filter");
        in.put(P + "filter.TbOriginatorTypeSwitchNode", "Filter");
        in.put(P + "filter.TbCheckAlarmStatusNode", "Filter");
        // Enrichment
        in.put(P + "metadata.TbGetAttributesNode", "Enrichment");
        in.put(P + "metadata.TbGetOriginatorFieldsNode", "Enrichment");
        in.put(P + "metadata.TbGetTelemetryNode", "Enrichment");
        in.put(P + "metadata.TbGetCustomerAttributeNode", "Enrichment");
        in.put(P + "metadata.TbGetRelatedAttributeNode", "Enrichment");
        in.put(P + "metadata.TbGetTenantAttributeNode", "Enrichment");
        in.put(P + "metadata.CalculateDeltaNode", "Enrichment");
        // Transformation
        in.put(P + "transform.TbTransformMsgNode", "Transformation");
        in.put(P + "transform.TbChangeOriginatorNode", "Transformation");
        in.put(P + "transform.TbRenameKeysNode", "Transformation");
        in.put(P + "transform.TbCopyKeysNode", "Transformation");
        in.put(P + "transform.TbDeleteKeysNode", "Transformation");
        in.put(P + "deduplication.TbMsgDeduplicationNode", "Transformation");
        in.put(P + "mail.TbMsgToEmailNode", "Transformation");
        in.put(P + "transform.TbJsonPathNode", "Transformation");
        // Action
        in.put(P + "telemetry.TbMsgTimeseriesNode", "Action");
        in.put(P + "telemetry.TbMsgAttributesNode", "Action");
        in.put(P + "telemetry.TbMsgDeleteAttributesNode", "Action");
        in.put(P + "action.TbCreateAlarmNode", "Action");
        in.put(P + "action.TbClearAlarmNode", "Action");
        in.put(P + "action.TbCreateRelationNode", "Action");
        in.put(P + "action.TbDeleteRelationNode", "Action");
        in.put(P + "action.TbLogNode", "Action");
        in.put(P + "rpc.TbSendRPCRequestNode", "Action");
        in.put(P + "rpc.TbSendRPCReplyNode", "Action");
        in.put(P + "math.TbMathNode", "Action");
        in.put(P + "debug.TbMsgGeneratorNode", "Action");
        in.put(P + "action.TbDeviceStateNode", "Action");
        in.put(P + "action.TbMsgCountNode", "Action");
        in.put(P + "telemetry.TbCalculatedFieldsNode", "Action");
        // External
        in.put(P + "mail.TbSendEmailNode", "External");
        in.put(P + "notification.TbNotificationNode", "External");
        in.put(P + "rest.TbRestApiCallNode", "External");
        in.put(P + "mqtt.TbMqttNode", "External");
        // Flow
        in.put(P + "flow.TbRuleChainInputNode", "Flow");
        in.put(P + "flow.TbRuleChainOutputNode", "Flow");
        in.put(P + "flow.TbCheckpointNode", "Flow");
        in.put(P + "flow.TbAckNode", "Flow");
        IN = Collections.unmodifiableMap(in);
    }

    private static volatile boolean jsEnabled = false;

    private TvtRuleNodeScope() {
    }

    public static boolean isAllowed(String nodeType) {
        return nodeType != null && IN.containsKey(nodeType);
    }

    public static boolean isOut(String nodeType) {
        return nodeType != null && OUT.contains(nodeType);
    }

    public static boolean isJsEnabled() {
        return jsEnabled;
    }

    public static void setJsEnabled(boolean enabled) {
        jsEnabled = enabled;
    }

    /** True when CE would run this node configuration as JavaScript. */
    public static boolean usesJavaScript(String nodeType, JsonNode configuration) {
        if (configuration == null || !configuration.isObject()) {
            return false;
        }
        JsonNode lang = configuration.get("scriptLang");
        if (lang != null && !lang.isNull()) {
            return "JS".equalsIgnoreCase(lang.asText());
        }
        // CE treats a missing scriptLang as JavaScript (configurations written before TBEL existed).
        return nodeType != null && SCRIPTED.contains(nodeType);
    }

    /**
     * Why this node may not be saved or started, or null when it may.
     */
    public static String refusal(String nodeType, JsonNode configuration) {
        if (isOut(nodeType)) {
            return "Rule node type " + shortName(nodeType) + " is not available in Tanuvintech (ARCHITECTURE.md §7 OUT)";
        }
        if (!isAllowed(nodeType)) {
            return "Rule node type " + shortName(nodeType) + " is not available in Tanuvintech (not in the §7 node subset)";
        }
        if (!jsEnabled && usesJavaScript(nodeType, configuration)) {
            return "JavaScript is disabled: use TBEL (scriptLang \"TBEL\")";
        }
        if (SEND_EMAIL.equals(nodeType) && configuration != null && configuration.has("useSystemSmtpSettings")
                && !configuration.path("useSystemSmtpSettings").asBoolean(true)) {
            return "The send email node uses the platform mail server (TVT_MAIL_* environment variables): "
                    + "an SMTP server in the node configuration is not available";
        }
        return null;
    }

    /** The send email node: only with the platform (environment) mail server, never its own SMTP settings. */
    public static final String SEND_EMAIL = "org.thingsboard.rule.engine.mail.TbSendEmailNode";

    private static String shortName(String nodeType) {
        if (nodeType == null) {
            return "null";
        }
        int i = nodeType.lastIndexOf('.');
        return i < 0 ? nodeType : nodeType.substring(i + 1);
    }

}
