// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.entity;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DashboardInfo;
import org.thingsboard.server.common.data.DeviceInfo;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.asset.AssetInfo;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.controller.AssetController;
import org.thingsboard.server.controller.CustomerController;
import org.thingsboard.server.controller.DashboardController;
import org.thingsboard.server.controller.DeviceController;
import org.thingsboard.server.controller.UserController;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.model.SecurityUser;

/**
 * The "all entities" list and info endpoints the reference UI calls (LEDGER L066-L079, L084, L089-L090, L124, L128;
 * observed on the reference, absent from the CE 4.3 base). Ownership is Tenant -> Customer only (D11), so each one
 * delegates to the CE endpoint that lists the caller's own scope: the tenant's entities for a tenant admin, the
 * customer's for a customer user. The CE controller beans are called through their Spring proxies, so their
 * {@code @PreAuthorize} rules and per-entity permission checks still apply. Responses use the CE models (no owner
 * or entity-group fields). Designed, not observed: see LEDGER tvt_m3_info_endpoints.
 */
@RestController
@TbCoreComponent
@RequestMapping("/api")
@RequiredArgsConstructor
public class TvtEntityInfoController {

    private final DeviceController deviceController;
    private final AssetController assetController;
    private final CustomerController customerController;
    private final UserController userController;
    private final DashboardController dashboardController;

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/dashboards/all")
    public PageData<DashboardInfo> getAllDashboards(@RequestParam int pageSize,
                                                    @RequestParam int page,
                                                    @RequestParam(required = false) String textSearch,
                                                    @RequestParam(required = false) String sortProperty,
                                                    @RequestParam(required = false) String sortOrder) throws ThingsboardException {
        SecurityUser user = currentUser();
        if (user.getAuthority() == Authority.TENANT_ADMIN) {
            return dashboardController.getTenantDashboards(pageSize, page, null, textSearch, sortProperty, sortOrder);
        }
        return dashboardController.getCustomerDashboards(user.getCustomerId().getId().toString(), pageSize, page, null, textSearch,
                sortProperty, sortOrder);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/deviceInfos/all")
    public PageData<DeviceInfo> getAllDeviceInfos(@RequestParam int pageSize,
                                                  @RequestParam int page,
                                                  @RequestParam(required = false) String type,
                                                  @RequestParam(required = false) String deviceProfileId,
                                                  @RequestParam(required = false) Boolean active,
                                                  @RequestParam(required = false) String textSearch,
                                                  @RequestParam(required = false) String sortProperty,
                                                  @RequestParam(required = false) String sortOrder) throws ThingsboardException {
        SecurityUser user = currentUser();
        if (user.getAuthority() == Authority.TENANT_ADMIN) {
            return deviceController.getTenantDeviceInfos(pageSize, page, type, deviceProfileId, active, textSearch, sortProperty, sortOrder);
        }
        return deviceController.getCustomerDeviceInfos(user.getCustomerId().getId().toString(), pageSize, page, type, deviceProfileId,
                active, textSearch, sortProperty, sortOrder);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/assetInfos/all")
    public PageData<AssetInfo> getAllAssetInfos(@RequestParam int pageSize,
                                                @RequestParam int page,
                                                @RequestParam(required = false) String type,
                                                @RequestParam(required = false) String assetProfileId,
                                                @RequestParam(required = false) String textSearch,
                                                @RequestParam(required = false) String sortProperty,
                                                @RequestParam(required = false) String sortOrder) throws ThingsboardException {
        SecurityUser user = currentUser();
        if (user.getAuthority() == Authority.TENANT_ADMIN) {
            return assetController.getTenantAssetInfos(pageSize, page, type, assetProfileId, textSearch, sortProperty, sortOrder);
        }
        return assetController.getCustomerAssetInfos(user.getCustomerId().getId().toString(), pageSize, page, type, assetProfileId,
                textSearch, sortProperty, sortOrder);
    }

    /** Customers of the tenant. A customer user has no sub-customers under D11, so this is tenant-admin only. */
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @GetMapping("/customerInfos/all")
    public PageData<Customer> getAllCustomerInfos(@RequestParam int pageSize,
                                                  @RequestParam int page,
                                                  @RequestParam(required = false) String textSearch,
                                                  @RequestParam(required = false) String sortProperty,
                                                  @RequestParam(required = false) String sortOrder) throws ThingsboardException {
        return customerController.getCustomers(pageSize, page, textSearch, sortProperty, sortOrder);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/customer/info/{customerId}")
    public Customer getCustomerInfoById(@PathVariable("customerId") String strCustomerId) throws ThingsboardException {
        return customerController.getCustomerById(strCustomerId);
    }

    /** All users the caller may manage: the tenant's admins and customer users, or a customer user's own customer. */
    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/userInfos/all")
    public PageData<User> getAllUserInfos(@RequestParam int pageSize,
                                          @RequestParam int page,
                                          @RequestParam(required = false) String textSearch,
                                          @RequestParam(required = false) String sortProperty,
                                          @RequestParam(required = false) String sortOrder) throws ThingsboardException {
        return userController.getUsers(pageSize, page, textSearch, sortProperty, sortOrder);
    }

    @PreAuthorize("hasAnyAuthority('SYS_ADMIN', 'TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/user/info/{userId}")
    public User getUserInfoById(@PathVariable("userId") String strUserId) throws ThingsboardException {
        return userController.getUserById(strUserId);
    }

    private static SecurityUser currentUser() throws ThingsboardException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof SecurityUser user) {
            return user;
        }
        throw new ThingsboardException("You aren't authorized to perform this operation!", ThingsboardErrorCode.AUTHENTICATION);
    }
}
