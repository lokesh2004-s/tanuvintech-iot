// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.tanuvintech.common.rule.TvtRuleNodeScope;
import org.thingsboard.common.util.JacksonUtil;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M6 rule-engine node subset (docs/ARCHITECTURE.md §7, docs/RULE_NODES.md): the palette offers exactly the IN nodes,
 * OUT and other hidden nodes are refused on save, scripts are TBEL only, and the TBEL time and memory limits hold.
 * The runtime path (TBEL filter → create / clear alarm) is in TvtAlarmLifecycleIT and TvtNotificationsIT (F3).
 */
public class TvtRuleNodeSubsetIT extends TvtIntegrationTestBase {

    @Before
    public void asTenantAdmin() throws Exception {
        loginTenantAdmin();
    }

    private ResultActions saveWith(ObjectNode extraNode) throws Exception {
        ObjectNode md = ruleChainMetadata(rootRuleChainId());
        md.withArray("nodes").add(extraNode);
        return doPost("/api/ruleChain/metadata", md);
    }

    private JsonNode testScript(String lang, String type, String script) throws Exception {
        ObjectNode req = JacksonUtil.newObjectNode();
        req.put("script", script);
        req.put("scriptType", type);
        req.putArray("argNames").add("msg").add("metadata").add("msgType");
        req.put("msg", "{\"temperature\":42}");
        req.set("metadata", JacksonUtil.newObjectNode().put("deviceName", "d1"));
        req.put("msgType", "POST_TELEMETRY_REQUEST");
        return body(doPost("/api/ruleChain/testScript?scriptLang=" + lang, req).andExpect(status().isOk()));
    }

    @Test
    public void paletteOffersExactlyTheSubset() throws Exception {
        Set<String> offered = new HashSet<>();
        for (JsonNode c : palette()) {
            offered.add(c.path("clazz").asText());
        }
        assertThat(offered).containsExactlyInAnyOrderElementsOf(TvtRuleNodeScope.IN.keySet());
        assertThat(offered).doesNotContainAnyElementsOf(TvtRuleNodeScope.OUT);
        // A single descriptor of a hidden node is not served either.
        doGet("/api/component/" + NODE + "kafka.TbKafkaNode").andExpect(status().isNotFound());
        doGet("/api/component/" + NODE + "filter.TbJsFilterNode").andExpect(status().isOk());
    }

    @Test
    public void outAndHiddenNodesAreRefusedOnSave() throws Exception {
        String rootId = rootRuleChainId();
        int before = ruleChainMetadata(rootId).withArray("nodes").size();
        for (String type : new String[]{
                "kafka.TbKafkaNode", "rabbitmq.TbRabbitMqNode", "ai.TbAiNode", "aws.sqs.TbSqsNode", "gcp.pubsub.TbPubSubNode",
                "notification.TbSlackNode", "sms.TbSendSmsNode", "edge.TbMsgPushToEdgeNode",
                "action.TbSaveToCustomCassandraTableNode", "geo.TbGpsGeofencingFilterNode"}) {
            ResultActions r = saveWith(node(NODE + type, "probe " + type, JacksonUtil.newObjectNode())).andExpect(status().isBadRequest());
            assertThat(getErrorMessage(r)).as(type).contains("is not available in Tanuvintech");
        }
        assertThat(ruleChainMetadata(rootId).withArray("nodes").size()).as("nothing saved").isEqualTo(before);
    }

    @Test
    public void javaScriptIsRefusedAndTbelAccepted() throws Exception {
        ObjectNode js = defaultConfig(NODE + "filter.TbJsFilterNode");
        js.put("scriptLang", "JS");
        js.put("jsScript", "return msg.temperature > 30;");
        assertThat(getErrorMessage(saveWith(node(NODE + "filter.TbJsFilterNode", "js filter", js)).andExpect(status().isBadRequest())))
                .contains("JavaScript is disabled");

        ObjectNode legacy = JacksonUtil.newObjectNode().put("jsScript", "return true;");
        saveWith(node(NODE + "filter.TbJsFilterNode", "legacy filter", legacy)).andExpect(status().isBadRequest());

        ObjectNode tbel = defaultConfig(NODE + "filter.TbJsFilterNode");
        assertThat(tbel.path("scriptLang").asText()).as("palette default").isEqualTo("TBEL");
        tbel.put("tbelScript", "return msg.temperature > 30;");
        saveWith(node(NODE + "filter.TbJsFilterNode", "tbel filter", tbel)).andExpect(status().isOk());
    }

    @Test
    public void sendEmailNodeCannotCarryItsOwnSmtpServer() throws Exception {
        String type = NODE + "mail.TbSendEmailNode";
        ObjectNode custom = defaultConfig(type);
        assertThat(custom.path("useSystemSmtpSettings").asBoolean()).as("palette default").isTrue();
        saveWith(node(type, "send email", custom.deepCopy())).andExpect(status().isOk());
        custom.put("useSystemSmtpSettings", false);
        custom.put("smtpHost", "smtp.example.test");
        assertThat(getErrorMessage(saveWith(node(type, "own smtp", custom)).andExpect(status().isBadRequest())))
                .contains("TVT_MAIL_");
    }

    @Test
    public void scriptTestRefusesJavaScript() throws Exception {
        JsonNode js = testScript("JS", "filter", "return msg.temperature > 30;");
        assertThat(js.path("error").asText()).contains("JavaScript is disabled");
        assertThat(js.path("output").asText()).isEmpty();

        JsonNode tbel = testScript("TBEL", "filter", "return msg.temperature > 30;");
        assertThat(tbel.path("error").asText()).isEmpty();
        assertThat(tbel.path("output").asText()).isEqualTo("true");
    }

    @Test
    public void tbelTimeAndMemoryLimitsHold() throws Exception {
        long t0 = System.currentTimeMillis();
        JsonNode loop = testScript("TBEL", "filter", "var i = 0; while (true) { i = i + 1; } return true;");
        assertThat(loop.path("error").asText()).as("endless loop is stopped").isNotBlank();
        assertThat(System.currentTimeMillis() - t0).as("stopped by the time limit, not the 20 s test timeout").isLessThan(15_000);

        JsonNode mem = testScript("TBEL", "filter",
                "var a = []; for (var i = 0; i < 5000000; i++) { a.add('0123456789abcdef' + i); } return true;");
        assertThat(mem.path("error").asText()).as("memory hog is stopped").isNotBlank();
        assertThat(mem.path("error").asText().toLowerCase()).containsAnyOf("memory", "timeout", "time");
    }

}
