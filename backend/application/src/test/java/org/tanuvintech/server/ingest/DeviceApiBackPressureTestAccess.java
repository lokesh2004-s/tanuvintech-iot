// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.ingest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.tanuvintech.server.transport.IngestGate;

/** Lets unit tests in other packages call the package-private interceptor. */
public final class DeviceApiBackPressureTestAccess {

    private DeviceApiBackPressureTestAccess() {
    }

    public static boolean preHandle(IngestGate gate, HttpServletRequest request, HttpServletResponse response) throws Exception {
        return new DeviceApiBackPressure.Interceptor(gate).preHandle(request, response, null);
    }

}
