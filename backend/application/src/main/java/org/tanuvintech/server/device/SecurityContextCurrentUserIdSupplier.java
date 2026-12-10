// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.device;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.tanuvintech.server.dao.device.CurrentUserIdSupplier;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.util.UUID;

/** The signed-in user of the current request, for {@code DeviceTokenRevealStore}. */
@Component
public class SecurityContextCurrentUserIdSupplier implements CurrentUserIdSupplier {

    @Override
    public UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof SecurityUser user && user.getId() != null) {
            return user.getId().getId();
        }
        return null;
    }

}
