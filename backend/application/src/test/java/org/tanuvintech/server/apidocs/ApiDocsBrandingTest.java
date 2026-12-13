// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.apidocs;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiDocsBrandingTest {

    @Test
    void replacesTheProductNameInTexts() {
        assertThat(ApiDocsBranding.rewrite("Base export container for ThingsBoard entities")).isEqualTo("Base export container for Tanuvintech entities");
        assertThat(ApiDocsBranding.rewrite("true means use default Thingsboard app")).isEqualTo("true means use default Tanuvintech app");
        assertThat(ApiDocsBranding.rewrite("comment was created by TB. OTHER")).isEqualTo("comment was created by Tanuvintech. OTHER");
        assertThat(ApiDocsBranding.rewrite("otpauth://totp/TB%202FA:tenant@thingsboard.org?issuer=TB+2FA&s"))
                .isEqualTo("otpauth://totp/Tanuvintech%202FA:tenant@example.com?issuer=Tanuvintech+2FA&s");
    }

    @Test
    void replacesLinksAndAddresses() {
        assertThat(ApiDocsBranding.rewrite("the [docs](https://thingsboard.io/docs/user-guide/device-profiles/#transport) for")).isEqualTo("the [docs](/docs/) for");
        assertThat(ApiDocsBranding.rewrite("\"example\":\"http://thingsboard.org/fw/1\"")).isEqualTo("\"example\":\"http://example.com/fw/1\"");
        assertThat(ApiDocsBranding.rewrite("\"example\":\"thingsboard.io\"")).isEqualTo("\"example\":\"tanuvintech\"");
    }

    @Test
    void renamesSchemasTogetherWithTheirReferences() {
        assertThat(ApiDocsBranding.rewrite("{\"$ref\":\"#/components/schemas/ThingsboardErrorCode\"},\"ThingsboardErrorCode\":{"))
                .isEqualTo("{\"$ref\":\"#/components/schemas/TanuvintechErrorCode\"},\"TanuvintechErrorCode\":{");
    }

    @Test
    void renamesTags() {
        assertThat(ApiDocsBranding.rewrite("\"tags\":[\"thingsboard-error-response-handler\"]")).isEqualTo("\"tags\":[\"tanuvintech-error-response-handler\"]");
        assertThat(ApiDocsBranding.rewrite("\"tags\":[\"tb-resource-controller\"]")).isEqualTo("\"tags\":[\"resource-controller\"]");
    }

    @Test
    void keepsValuesTheApiAccepts() {
        String values = "[\"TB-RULE-ENGINE\",\"TB-CORE\"] org.thingsboard.rule.engine.filter.TbJsFilterNode org.thingsboard.x.ThingsboardThing";
        assertThat(ApiDocsBranding.rewrite(values)).isEqualTo(values);
    }

}
