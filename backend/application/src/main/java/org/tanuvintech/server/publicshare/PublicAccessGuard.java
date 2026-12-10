// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.publicshare;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.permission.Operation;

import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Public dashboard share (ARCHITECTURE.md §9, docs/SECURITY.md "Public dashboards"; designed, not observed on the
 * reference, LEDGER unk_edb4f1ce).
 * <p>
 * CE's "public customer" is kept: a dashboard (and the devices it shows) is made public by assigning it to the tenant's
 * public customer, and anonymous viewers sign in with {@code POST /api/auth/login/public {publicId}}. Tanuvintech adds:
 * <ul>
 *   <li><b>read-only</b>: a public session may only read (READ, READ_ATTRIBUTES, READ_TELEMETRY). CE let it write
 *   attributes and telemetry, send RPC and acknowledge alarms on the public customer's entities. Enforced in the
 *   permission layer and, for any other write, by an HTTP allow-list of read-only POST queries;</li>
 *   <li><b>its own rate limits</b>: per client address and per tenant, separate from the signed-in users' limits, and a
 *   separate limit on the public login.</li>
 * </ul>
 */
@Slf4j
@Component
public class PublicAccessGuard {

    /** Operations a public (anonymous) session may perform. */
    public static final Set<Operation> PUBLIC_OPERATIONS = EnumSet.of(Operation.READ, Operation.READ_ATTRIBUTES, Operation.READ_TELEMETRY);

    /** POST endpoints that only query. Everything else that is not GET/HEAD/OPTIONS is refused for public sessions. */
    private static final List<Pattern> READ_ONLY_POSTS = List.of(
            Pattern.compile("^/api/entitiesQuery/(find|find/keys|count)$"),
            Pattern.compile("^/api/alarmsQuery/(find|count)$"),
            Pattern.compile("^/api/(devices|assets|entityViews|edges)$"),            // find by relation query
            Pattern.compile("^/api/relations(/info)?$"),                              // find by relation query
            Pattern.compile("^/api/auth/logout$")
    );

    /** Reads a dashboard never needs; refused for public sessions even though CE would answer them with empty data. */
    private static final List<Pattern> DENIED_READS = List.of(
            Pattern.compile("^/api/(users|userInfos)(/.*)?$"),
            Pattern.compile("^/api/(customer|tenant)/[^/]+/users(/.*)?$"),
            Pattern.compile("^/api/audit/.*$")
    );

    private final RateBuckets perIp;
    private final RateBuckets perTenant;
    private final RateBuckets loginPerIp;

    public PublicAccessGuard(@Value("${tvt.public.rate-per-ip:300:60}") String ratePerIp,
                             @Value("${tvt.public.rate-per-tenant:3000:60}") String ratePerTenant,
                             @Value("${tvt.public.login-rate-per-ip:60:60}") String loginRatePerIp) {
        Clock clock = Clock.systemUTC();
        this.perIp = new RateBuckets(ratePerIp, clock);
        this.perTenant = new RateBuckets(ratePerTenant, clock);
        this.loginPerIp = new RateBuckets(loginRatePerIp, clock);
    }

    public static boolean isPublic(SecurityUser user) {
        return user != null && user.getUserPrincipal() != null
                && user.getUserPrincipal().getType() == UserPrincipal.Type.PUBLIC_ID;
    }

    /** False if the user is a public session and the operation is not a read. */
    public static boolean allows(SecurityUser user, Operation operation) {
        return !isPublic(user) || PUBLIC_OPERATIONS.contains(operation);
    }

    public static boolean isReadOnlyRequest(String method, String path) {
        if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) {
            if (path != null) {
                for (Pattern p : DENIED_READS) {
                    if (p.matcher(path).matches()) {
                        return false;
                    }
                }
            }
            return true;
        }
        if (!"POST".equals(method) || path == null) {
            return false;
        }
        for (Pattern p : READ_ONLY_POSTS) {
            if (p.matcher(path).matches()) {
                return true;
            }
        }
        return false;
    }

    /** Returns 0 if the public request may proceed, otherwise the Retry-After seconds. */
    public long checkRate(SecurityUser user, String clientIp) {
        String tenant = String.valueOf(user.getTenantId().getId());
        long wait = perIp.tryTake(tenant + "|" + (clientIp == null ? "?" : clientIp));
        if (wait > 0) {
            return wait;
        }
        return perTenant.tryTake(tenant);
    }

    /** Returns 0 if a public login from this address may proceed, otherwise the Retry-After seconds. */
    public long checkLogin(String clientIp) {
        return loginPerIp.tryTake(clientIp == null ? "?" : clientIp);
    }

    /** For tests. */
    public void reset() {
        perIp.reset();
        perTenant.reset();
        loginPerIp.reset();
    }
}
