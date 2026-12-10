// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.notification;

import org.junit.jupiter.api.Test;
import org.tanuvintech.server.mail.TvtMailSettings;
import org.thingsboard.server.common.data.notification.NotificationDeliveryMethod;
import org.thingsboard.server.common.data.notification.targets.NotificationTargetType;
import org.thingsboard.server.common.data.notification.template.EmailDeliveryMethodNotificationTemplate;
import org.thingsboard.server.common.data.notification.template.NotificationTemplate;
import org.thingsboard.server.common.data.notification.template.NotificationTemplateConfig;
import org.thingsboard.server.common.data.notification.template.SmsDeliveryMethodNotificationTemplate;
import org.thingsboard.server.exception.DataValidationException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** In-app + email only (M6) and the environment-only mail settings. */
class TvtNotificationScopeTest {

    private static NotificationTemplate template(Map<NotificationDeliveryMethod, org.thingsboard.server.common.data.notification.template.DeliveryMethodNotificationTemplate> methods) {
        NotificationTemplateConfig config = new NotificationTemplateConfig();
        config.setDeliveryMethodsTemplates(methods);
        NotificationTemplate t = new NotificationTemplate();
        t.setConfiguration(config);
        return t;
    }

    @Test
    void onlyWebAndEmailCanBeEnabled() {
        assertThat(new TvtNotificationScope("WEB,EMAIL").getEnabled())
                .containsExactlyInAnyOrder(NotificationDeliveryMethod.WEB, NotificationDeliveryMethod.EMAIL);
        assertThat(new TvtNotificationScope("WEB").getEnabled()).containsExactly(NotificationDeliveryMethod.WEB);
        assertThat(new TvtNotificationScope("").getEnabled()).as("the bell is always on").containsExactly(NotificationDeliveryMethod.WEB);
        assertThatThrownBy(() -> new TvtNotificationScope("WEB,SLACK")).hasMessageContaining("not available");
        assertThatThrownBy(() -> new TvtNotificationScope("PIGEON")).hasMessageContaining("Unknown");
    }

    @Test
    void templatesAndTargetsOutsideTheScopeAreRefused() {
        TvtNotificationScope scope = new TvtNotificationScope("WEB,EMAIL");
        SmsDeliveryMethodNotificationTemplate sms = new SmsDeliveryMethodNotificationTemplate();
        sms.setEnabled(true);
        sms.setBody("x");
        assertThatThrownBy(() -> scope.validate(template(Map.of(NotificationDeliveryMethod.SMS, sms))))
                .isInstanceOf(DataValidationException.class).hasMessageContaining("SMS");
        sms.setEnabled(false);
        scope.validate(template(Map.of(NotificationDeliveryMethod.SMS, sms))); // disabled entries are ignored

        EmailDeliveryMethodNotificationTemplate email = new EmailDeliveryMethodNotificationTemplate();
        email.setEnabled(true);
        scope.validate(template(Map.of(NotificationDeliveryMethod.EMAIL, email)));
        assertThatThrownBy(() -> new TvtNotificationScope("WEB").validate(template(Map.of(NotificationDeliveryMethod.EMAIL, email))))
                .isInstanceOf(DataValidationException.class);

        scope.validate(NotificationTargetType.PLATFORM_USERS);
        assertThatThrownBy(() -> scope.validate(NotificationTargetType.SLACK)).isInstanceOf(DataValidationException.class);
        assertThatThrownBy(() -> scope.validate(NotificationTargetType.MICROSOFT_TEAMS)).isInstanceOf(DataValidationException.class);
    }

    @Test
    void mailSettingsComeFromTheEnvironmentAndHideThePassword() {
        TvtMailSettings none = new TvtMailSettings("", 25, "smtp", "", "", "", false, "TLSv1.2", 10000);
        assertThat(none.isConfigured()).isFalse();

        TvtMailSettings s = new TvtMailSettings("mail.example.test", 587, "smtp", "alerts", "example-pass", "alerts@example.test",
                true, "TLSv1.3", 5000);
        assertThat(s.isConfigured()).isTrue();
        assertThat(s.toCeJson().path("password").asText()).isEqualTo("example-pass");
        assertThat(s.toCeJson().path("smtpHost").asText()).isEqualTo("mail.example.test");
        assertThat(s.toCeJson().path("smtpPort").asText()).isEqualTo("587");
        assertThat(s.toCeJson().path("enableTls").asBoolean()).isTrue();
        assertThat(s.toPublicJson().has("password")).isFalse();
        assertThat(s.toPublicJson().toString()).doesNotContain("example-pass");
        assertThat(s.getFrom()).isEqualTo("alerts@example.test");
        assertThat(new TvtMailSettings("h", 25, "SMTPS", "u@h", "", "", false, null, 1).toCeJson().path("smtpProtocol").asText())
                .isEqualTo("smtps");
    }

}
