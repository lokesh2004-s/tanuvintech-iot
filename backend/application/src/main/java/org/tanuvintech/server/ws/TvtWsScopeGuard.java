// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.ws;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.query.EntityCountQuery;
import org.thingsboard.server.common.data.query.EntityFilter;
import org.thingsboard.server.common.data.query.EntityListFilter;
import org.thingsboard.server.common.data.query.SingleEntityFilter;
import org.thingsboard.server.service.query.EntityQueryService;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.util.HashSet;

/**
 * Tenant and customer scoping for WebSocket subscriptions that name entities explicitly (docs/WEBSOCKET.md, error 3).
 * <p>
 * CE already runs every entity and alarm query with the caller's tenant (and, for customer users, customer) in the SQL,
 * so a foreign entity simply produces an empty page. That hides data but does not tell the client, and the design asks
 * for error 3. For {@code singleEntity} and {@code entityList} filters this guard counts the named entities through the
 * same scoped query: if any of them is missing from the caller's scope the command is refused. A missing entity and a
 * foreign one get the same answer, so the error does not reveal whether an id exists. Filters that select by type,
 * relation or alias are scoped by the CE query itself and pass through.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TvtWsScopeGuard {

    private final EntityQueryService entityQueryService;

    /** Returns true if the filter only names entities inside the caller's scope (or names none explicitly). */
    public boolean isInScope(SecurityUser user, EntityFilter filter) {
        long expected;
        if (filter instanceof SingleEntityFilter single) {
            if (single.getSingleEntity() == null || single.getSingleEntity().isAliasEntityId()) {
                return true; // "current user / customer / tenant" aliases resolve to the caller's own scope
            }
            expected = 1;
        } else if (filter instanceof EntityListFilter list) {
            if (list.getEntityList() == null || list.getEntityList().isEmpty()) {
                return true;
            }
            expected = new HashSet<>(list.getEntityList()).size();
        } else {
            return true;
        }
        try {
            long found = entityQueryService.countEntitiesByQuery(user, new EntityCountQuery(filter));
            return found >= expected;
        } catch (RuntimeException e) {
            // The CE query would fail the same way; let it report the error.
            log.debug("[{}] Scope check failed for {}: {}", user.getTenantId(), filter, e.getMessage());
            return true;
        }
    }
}
