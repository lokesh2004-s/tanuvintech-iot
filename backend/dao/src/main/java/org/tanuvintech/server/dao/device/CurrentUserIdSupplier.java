// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.dao.device;

import java.util.UUID;

/**
 * The id of the user behind the current request, or {@code null} when there is none (transport, provisioning,
 * background jobs). Implemented by the application module, which owns the security context.
 */
public interface CurrentUserIdSupplier {

    UUID currentUserId();

}
