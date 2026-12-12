// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.HasName;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.id.AdminSettingsId;
import org.thingsboard.server.dao.audit.AuditLogService;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Audit entries for settings changes (M9, docs/SECURITY.md "Audit log"). CE writes none when the system administrator
 * saves general, security, JWT or two-factor settings. Each save (success or refusal) becomes an {@code UPDATED}
 * entry on an ADMIN_SETTINGS id that is fixed per settings key, with the new value. Secret-looking fields (password,
 * secret, token, signing key, private key, API key, credentials) are replaced by {@code "***"} before logging.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TvtSettingsAudit {

    static final Pattern SECRET = Pattern.compile("(?i).*(password|secret|token|signingkey|privatekey|apikey|api_key|credential).*");

    private final AuditLogService auditLogService;

    /** A stable entity id per settings key, so the history of one settings object can be queried. */
    public static AdminSettingsId settingsId(String key) {
        return new AdminSettingsId(UUID.nameUUIDFromBytes(("tvt-settings:" + key).getBytes(StandardCharsets.UTF_8)));
    }

    public void log(SecurityUser user, String key, Object settings, Exception failure) {
        if (user == null) {
            return;
        }
        try {
            SettingsChange change = new SettingsChange(key, redact(settings == null ? null : JacksonUtil.valueToTree(settings)));
            auditLogService.logEntityAction(user.getTenantId(), user.getCustomerId(), user.getId(), user.getName(),
                    settingsId(key), change, ActionType.UPDATED, failure);
        } catch (Exception e) {
            log.warn("Audit: could not log the change of settings {}: {}", key, e.getMessage());
        }
    }

    /** A copy of the JSON with secret-looking fields masked, at any depth. */
    public static JsonNode redact(JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        JsonNode copy = node.deepCopy();
        mask(copy);
        return copy;
    }

    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            List<String> names = new ArrayList<>();
            obj.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                JsonNode child = obj.get(name);
                if (SECRET.matcher(name).matches() && child != null && !child.isContainerNode() && !child.isNull()
                        && !child.isBoolean() && !child.isNumber()) {
                    obj.put(name, "***");
                } else {
                    mask(child);
                }
            }
        } else if (node != null && node.isArray()) {
            node.forEach(TvtSettingsAudit::mask);
        }
    }

    /** What the audit entry shows: the settings key as the entity name and the redacted value. */
    @Getter
    public static class SettingsChange implements HasName {
        private final String name;
        private final JsonNode settings;

        SettingsChange(String name, JsonNode settings) {
            this.name = name;
            this.settings = settings;
        }
    }
}
