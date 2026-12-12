// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.ratelimit;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.tenant.profile.DefaultTenantProfileConfiguration;
import org.thingsboard.server.common.data.tenant.profile.TenantProfileData;
import org.thingsboard.server.dao.tenant.TbTenantProfileCache;
import org.thingsboard.server.dao.tenant.TenantProfileService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * REST and device-API rate limits of the default tenant profile from the environment (M9, docs/SECURITY.md
 * "Rate limits"). CE enforces these per tenant profile, but its default profile ships with them empty, so a
 * signed-in user or a device could send without limit. On start, in mode:
 * <ul>
 *   <li>{@code fill} (default): every limit that is empty on the default tenant profile gets the configured value;
 *       limits an administrator set on the Tenant profiles page stay as they are;</li>
 *   <li>{@code force}: the configured values overwrite the default profile's limits;</li>
 *   <li>{@code off}: nothing is changed.</li>
 * </ul>
 * Values use CE's format {@code capacity:seconds[,capacity:seconds...]}; an empty value leaves the limit off.
 * Other tenant profiles are not touched.
 */
@Slf4j
@Component
public class TvtRateLimitBaseline {

    private static final Pattern FORMAT = Pattern.compile("\\d+:\\d+(,\\d+:\\d+)*");
    /** Suffix of the second profile field a message limit sets (telemetry messages). */
    static final String TELEMETRY = " (telemetry messages)";

    private final TenantProfileService tenantProfileService;
    private final TbTenantProfileCache tenantProfileCache;
    private final String mode;
    private final Map<String, Limit> limits = new LinkedHashMap<>();

    record Limit(String value, Function<DefaultTenantProfileConfiguration, String> getter,
                 BiConsumer<DefaultTenantProfileConfiguration, String> setter) {
    }

    public TvtRateLimitBaseline(TenantProfileService tenantProfileService,
                                TbTenantProfileCache tenantProfileCache,
                                @Value("${tvt.rate-limits.apply-on-start:fill}") String mode,
                                @Value("${tvt.rate-limits.rest-per-tenant:}") String restPerTenant,
                                @Value("${tvt.rate-limits.rest-per-customer:}") String restPerCustomer,
                                @Value("${tvt.rate-limits.device-msg-per-tenant:}") String tenantMsg,
                                @Value("${tvt.rate-limits.device-datapoints-per-tenant:}") String tenantDataPoints,
                                @Value("${tvt.rate-limits.device-msg-per-device:}") String deviceMsg,
                                @Value("${tvt.rate-limits.device-datapoints-per-device:}") String deviceDataPoints) {
        this.tenantProfileService = tenantProfileService;
        this.tenantProfileCache = tenantProfileCache;
        this.mode = mode == null ? "fill" : mode.trim().toLowerCase(Locale.ROOT);
        if (!List.of("fill", "force", "off").contains(this.mode)) {
            throw new IllegalStateException("TVT_RATE_LIMITS_APPLY_ON_START must be fill, force or off (was " + mode + ")");
        }
        put("TVT_RATE_REST_PER_TENANT", restPerTenant, DefaultTenantProfileConfiguration::getTenantServerRestLimitsConfiguration,
                DefaultTenantProfileConfiguration::setTenantServerRestLimitsConfiguration);
        put("TVT_RATE_REST_PER_CUSTOMER", restPerCustomer, DefaultTenantProfileConfiguration::getCustomerServerRestLimitsConfiguration,
                DefaultTenantProfileConfiguration::setCustomerServerRestLimitsConfiguration);
        // CE counts telemetry messages and other messages (attributes, RPC, claims) in separate buckets; one message
        // limit sets both.
        put("TVT_RATE_DEVICE_MSG_PER_TENANT", tenantMsg, DefaultTenantProfileConfiguration::getTransportTenantMsgRateLimit,
                DefaultTenantProfileConfiguration::setTransportTenantMsgRateLimit);
        put("TVT_RATE_DEVICE_MSG_PER_TENANT" + TELEMETRY, tenantMsg, DefaultTenantProfileConfiguration::getTransportTenantTelemetryMsgRateLimit,
                DefaultTenantProfileConfiguration::setTransportTenantTelemetryMsgRateLimit);
        put("TVT_RATE_DEVICE_DATAPOINTS_PER_TENANT", tenantDataPoints, DefaultTenantProfileConfiguration::getTransportTenantTelemetryDataPointsRateLimit,
                DefaultTenantProfileConfiguration::setTransportTenantTelemetryDataPointsRateLimit);
        put("TVT_RATE_DEVICE_MSG_PER_DEVICE", deviceMsg, DefaultTenantProfileConfiguration::getTransportDeviceMsgRateLimit,
                DefaultTenantProfileConfiguration::setTransportDeviceMsgRateLimit);
        put("TVT_RATE_DEVICE_MSG_PER_DEVICE" + TELEMETRY, deviceMsg, DefaultTenantProfileConfiguration::getTransportDeviceTelemetryMsgRateLimit,
                DefaultTenantProfileConfiguration::setTransportDeviceTelemetryMsgRateLimit);
        put("TVT_RATE_DEVICE_DATAPOINTS_PER_DEVICE", deviceDataPoints, DefaultTenantProfileConfiguration::getTransportDeviceTelemetryDataPointsRateLimit,
                DefaultTenantProfileConfiguration::setTransportDeviceTelemetryDataPointsRateLimit);
    }

    private void put(String env, String value, Function<DefaultTenantProfileConfiguration, String> getter,
                     BiConsumer<DefaultTenantProfileConfiguration, String> setter) {
        String v = value == null ? "" : value.replace(" ", "");
        if (!v.isEmpty() && !FORMAT.matcher(v).matches()) {
            throw new IllegalStateException(env + " must look like capacity:seconds[,capacity:seconds] (was " + value + ")");
        }
        limits.put(env, new Limit(v, getter, setter));
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(20)
    public void onStart() {
        if (!"off".equals(mode)) {
            apply();
        }
    }

    /** Applies the configured limits to the default tenant profile. Returns the names of the limits it changed. */
    public List<String> apply() {
        List<String> changed = new ArrayList<>();
        TenantProfile profile = tenantProfileService.findDefaultTenantProfile(TenantId.SYS_TENANT_ID);
        if (profile == null) {
            log.warn("Rate limits: no default tenant profile yet, nothing applied");
            return changed;
        }
        TenantProfileData data = profile.getProfileData();
        if (data == null || !(data.getConfiguration() instanceof DefaultTenantProfileConfiguration cfg)) {
            log.warn("Rate limits: default tenant profile has no default configuration, nothing applied");
            return changed;
        }
        boolean force = "force".equals(mode);
        limits.forEach((env, l) -> {
            String current = l.getter().apply(cfg);
            boolean empty = current == null || current.isBlank();
            if (!l.value().isEmpty() && (empty || (force && !l.value().equals(current)))) {
                l.setter().accept(cfg, l.value());
                changed.add(env);
            }
        });
        if (!changed.isEmpty()) {
            TenantProfile saved = tenantProfileService.saveTenantProfile(TenantId.SYS_TENANT_ID, profile);
            tenantProfileCache.put(saved);
            log.info("Rate limits ({}): set {} on the default tenant profile", mode, changed);
        } else {
            log.info("Rate limits ({}): default tenant profile already has its limits", mode);
        }
        return changed;
    }

    /** The configured value for an environment variable name, for tests and the SECURITY.md table. */
    public String configured(String env) {
        Limit l = limits.get(env);
        return l == null ? null : l.value();
    }
}
