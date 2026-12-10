// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.device;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.tanuvintech.server.dao.device.DeviceTokenRevealStore;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.permission.AccessControlService;
import org.thingsboard.server.service.security.permission.Operation;
import org.thingsboard.server.service.security.permission.Resource;

import java.util.UUID;

/**
 * Ends the "shown once" window of a device access token (docs/SECURITY.md "Device credentials"). The UI calls it
 * when the dialog that showed the token closes; afterwards the API returns only the mask and placeholder.
 * Answers 204 whether or not a token was pending (so it reveals nothing), 404 for an unknown or other-tenant
 * device and 403 without the READ_CREDENTIALS permission, like the CE credentials endpoint.
 */
@RestController
@TbCoreComponent
@RequestMapping("/api")
@RequiredArgsConstructor
public class TvtDeviceTokenController {

    private final DeviceTokenRevealStore revealStore;
    private final DeviceService deviceService;
    private final AccessControlService accessControlService;

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @DeleteMapping("/device/{deviceId}/credentials/reveal")
    public ResponseEntity<Void> acknowledgeDeviceToken(@PathVariable("deviceId") String strDeviceId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof SecurityUser user)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(strDeviceId);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        DeviceId deviceId = new DeviceId(uuid);
        Device device = deviceService.findDeviceById(user.getTenantId(), deviceId);
        if (device == null || !device.getTenantId().equals(user.getTenantId())) {
            return ResponseEntity.notFound().build();
        }
        try {
            accessControlService.checkPermission(user, Resource.DEVICE, Operation.READ_CREDENTIALS, deviceId, device);
        } catch (ThingsboardException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        revealStore.acknowledge(uuid, user.getId().getId());
        return ResponseEntity.noContent().build();
    }

}
