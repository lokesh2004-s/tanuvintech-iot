// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.device;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.tanuvintech.common.security.DeviceAccessTokens;
import org.tanuvintech.server.dao.device.DeviceTokenRevealStore;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.nio.charset.StandardCharsets;

/**
 * How device access tokens leave the API (M3, docs/SECURITY.md "Device credentials"):
 * the plaintext only to the user who just set it (see {@link DeviceTokenRevealStore}), otherwise a mask in the
 * credentials object and {@value #PLACEHOLDER} in ready-to-copy connection commands. The stored hash never leaves.
 */
@Component
@RequiredArgsConstructor
public class DeviceTokenPresenter {

    /** Shown in connectivity commands once the token can no longer be revealed. */
    public static final String PLACEHOLDER = "YOUR_ACCESS_TOKEN";

    private final DeviceTokenRevealStore revealStore;

    /** A copy of {@code stored} that is safe to return to {@code user}. */
    public DeviceCredentials present(DeviceCredentials stored, SecurityUser user) {
        if (stored == null || stored.getCredentialsType() != DeviceCredentialsType.ACCESS_TOKEN) {
            return stored;
        }
        DeviceCredentials out = new DeviceCredentials(stored);
        String plain = user == null ? null : revealStore.peek(stored.getDeviceId().getId(), user.getId().getId());
        out.setCredentialsId(plain != null ? plain : DeviceAccessTokens.mask(stored.getCredentialsId()));
        out.setCredentialsValue(null);
        return out;
    }

    /**
     * Replaces {@link DeviceAccessTokens#SENTINEL} in generated text (commands, docker-compose) by the plaintext
     * (only for the user who just set it) or {@value #PLACEHOLDER}.
     */
    public String substitute(String text, DeviceId deviceId, SecurityUser user) {
        if (text == null || !text.contains(DeviceAccessTokens.SENTINEL)) {
            return text;
        }
        String plain = revealStore.peek(deviceId.getId(), user.getId().getId());
        return text.replace(DeviceAccessTokens.SENTINEL, plain != null ? plain : PLACEHOLDER);
    }

    public byte[] substitute(byte[] content, DeviceId deviceId, SecurityUser user) {
        return substitute(new String(content, StandardCharsets.UTF_8), deviceId, user).getBytes(StandardCharsets.UTF_8);
    }

}
