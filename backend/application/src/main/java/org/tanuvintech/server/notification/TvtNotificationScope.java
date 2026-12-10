// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.notification.NotificationDeliveryMethod;
import org.thingsboard.server.common.data.notification.targets.NotificationTargetType;
import org.thingsboard.server.common.data.notification.template.DeliveryMethodNotificationTemplate;
import org.thingsboard.server.common.data.notification.template.NotificationTemplate;
import org.thingsboard.server.exception.DataValidationException;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Notification scope (ARCHITECTURE.md §4 "notifications": minimal, in-app and email). The CE notification centre
 * keeps only the WEB (in-app, the bell) and EMAIL channels; SMS, Slack, Microsoft Teams and mobile-app delivery are
 * OUT and cannot be enabled. {@code tvt.notifications.delivery-methods} can switch EMAIL off, never add others.
 * Recipients (targets) are platform users only.
 */
@Component
public class TvtNotificationScope {

    public static final Set<NotificationDeliveryMethod> SUPPORTED =
            Collections.unmodifiableSet(EnumSet.of(NotificationDeliveryMethod.WEB, NotificationDeliveryMethod.EMAIL));

    private final Set<NotificationDeliveryMethod> enabled;

    public TvtNotificationScope(@Value("${tvt.notifications.delivery-methods:WEB,EMAIL}") String methods) {
        EnumSet<NotificationDeliveryMethod> set = EnumSet.of(NotificationDeliveryMethod.WEB); // the bell is always on
        if (methods != null) {
            Arrays.stream(methods.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .forEach(s -> {
                        NotificationDeliveryMethod m;
                        try {
                            m = NotificationDeliveryMethod.valueOf(s.toUpperCase());
                        } catch (IllegalArgumentException e) {
                            throw new IllegalArgumentException("Unknown notification delivery method in tvt.notifications.delivery-methods: " + s);
                        }
                        if (!SUPPORTED.contains(m)) {
                            throw new IllegalArgumentException("Notification delivery method " + m + " is not available in Tanuvintech (WEB and EMAIL only)");
                        }
                        set.add(m);
                    });
        }
        this.enabled = Collections.unmodifiableSet(set);
    }

    public Set<NotificationDeliveryMethod> getEnabled() {
        return enabled;
    }

    public boolean isEnabled(NotificationDeliveryMethod method) {
        return method != null && enabled.contains(method);
    }

    /** Refuses a template that turns on a delivery method outside the scope. */
    public void validate(NotificationTemplate template) {
        if (template == null || template.getConfiguration() == null || template.getConfiguration().getDeliveryMethodsTemplates() == null) {
            return;
        }
        for (Map.Entry<NotificationDeliveryMethod, DeliveryMethodNotificationTemplate> e :
                template.getConfiguration().getDeliveryMethodsTemplates().entrySet()) {
            if (e.getValue() != null && e.getValue().isEnabled() && !isEnabled(e.getKey())) {
                throw new DataValidationException("Delivery method " + e.getKey() + " is not available (in-app and email only)");
            }
        }
    }

    /** Refuses a recipient group that is not a set of platform users (Slack and Teams channels are OUT). */
    public void validate(NotificationTargetType type) {
        if (type != null && type != NotificationTargetType.PLATFORM_USERS) {
            throw new DataValidationException("Recipient type " + type + " is not available (platform users only)");
        }
    }

}
