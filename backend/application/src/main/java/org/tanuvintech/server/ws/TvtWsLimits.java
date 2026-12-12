// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.ws;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * WebSocket limits from docs/WEBSOCKET.md "Limits" (designed, not observed on the reference):
 * <ul>
 *   <li>sessions per signed-in user (every role, unlike the CE tenant-profile limits, which only cover customer users
 *   and are off by default);</li>
 *   <li>sessions per public customer (all anonymous viewers of one tenant's public dashboards share it);</li>
 *   <li>live subscriptions per session, counted by cmdId.</li>
 * </ul>
 * State is in memory, which is exact for the single-node monolith (ARCHITECTURE.md §3).
 */
@Slf4j
@Component
public class TvtWsLimits {

    @Getter
    private final int maxSessionsPerUser;
    @Getter
    private final int maxSessionsPerPublicCustomer;
    @Getter
    private final int maxSubscriptionsPerSession;
    @Getter
    private final int maxEntitiesPerPage;

    /** owner key (user id, or "public:" + customer id) -> open session ids */
    private final ConcurrentMap<String, Set<String>> sessionsByOwner = new ConcurrentHashMap<>();
    /** session id -> cmdIds with a live subscription */
    private final ConcurrentMap<String, Set<Integer>> subscriptionsBySession = new ConcurrentHashMap<>();

    public TvtWsLimits(@Value("${tvt.ws.max-sessions-per-user:10}") int maxSessionsPerUser,
                       @Value("${tvt.ws.max-sessions-per-public-customer:100}") int maxSessionsPerPublicCustomer,
                       @Value("${tvt.ws.max-subscriptions-per-session:200}") int maxSubscriptionsPerSession,
                       @Value("${tvt.ws.max-entities-per-page:1024}") int maxEntitiesPerPage) {
        this.maxSessionsPerUser = maxSessionsPerUser;
        this.maxSessionsPerPublicCustomer = maxSessionsPerPublicCustomer;
        this.maxSubscriptionsPerSession = maxSubscriptionsPerSession;
        this.maxEntitiesPerPage = maxEntitiesPerPage;
    }

    public static boolean isPublic(SecurityUser user) {
        return user != null && user.getUserPrincipal() != null
                && user.getUserPrincipal().getType() == UserPrincipal.Type.PUBLIC_ID;
    }

    static String ownerKey(SecurityUser user) {
        return isPublic(user) ? "public:" + user.getCustomerId().getId() : "user:" + user.getId().getId();
    }

    /**
     * Registers a new authenticated session. Returns null if it is allowed, otherwise the refusal message.
     * Idempotent for the same session id.
     */
    public String tryOpenSession(SecurityUser user, String sessionId) {
        boolean pub = isPublic(user);
        int max = pub ? maxSessionsPerPublicCustomer : maxSessionsPerUser;
        if (max <= 0) {
            return null;
        }
        Set<String> sessions = sessionsByOwner.computeIfAbsent(ownerKey(user), k -> ConcurrentHashMap.newKeySet());
        synchronized (sessions) {
            if (sessions.contains(sessionId) || sessions.size() < max) {
                sessions.add(sessionId);
                return null;
            }
        }
        String msg = pub
                ? "Max public sessions limit reached (" + max + " per public customer)"
                : "Max sessions per user limit reached (" + max + ")";
        log.info("[{}] WebSocket session refused: {}", user.getTenantId(), msg);
        return msg;
    }

    /** Session ids here are the handler's internal ids; subscriptions use the external ids (see clearSubscriptions). */
    public void closeSession(SecurityUser user, String sessionId) {
        if (user == null) {
            return;
        }
        sessionsByOwner.computeIfPresent(ownerKey(user), (k, sessions) -> {
            sessions.remove(sessionId);
            return sessions.isEmpty() ? null : sessions;
        });
    }

    /** Counts a subscribing command. Returns false (and counts nothing) if the session is at its limit. */
    public boolean trySubscribe(String sessionId, int cmdId) {
        if (maxSubscriptionsPerSession <= 0) {
            return true;
        }
        Set<Integer> subs = subscriptionsBySession.computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet());
        synchronized (subs) {
            if (subs.contains(cmdId) || subs.size() < maxSubscriptionsPerSession) {
                subs.add(cmdId);
                return true;
            }
        }
        return false;
    }

    public void unsubscribe(String sessionId, int cmdId) {
        Set<Integer> subs = subscriptionsBySession.get(sessionId);
        if (subs != null) {
            synchronized (subs) {
                subs.remove(cmdId);
            }
        }
    }

    public void clearSubscriptions(String sessionId) {
        subscriptionsBySession.remove(sessionId);
    }

    public int subscriptionCount(String sessionId) {
        Set<Integer> subs = subscriptionsBySession.get(sessionId);
        return subs == null ? 0 : subs.size();
    }

    public int sessionCount(SecurityUser user) {
        Set<String> sessions = sessionsByOwner.get(ownerKey(user));
        return sessions == null ? 0 : sessions.size();
    }

    /** Open authenticated WebSocket sessions, all users and public viewers (M9 metric tvt_ws_sessions). */
    public int totalSessions() {
        return sessionsByOwner.values().stream().mapToInt(Set::size).sum();
    }

    /** Active subscriptions over all sessions (M9 metric tvt_ws_subscriptions). */
    public int totalSubscriptions() {
        return subscriptionsBySession.values().stream().mapToInt(Set::size).sum();
    }

    /** For tests. */
    public void reset() {
        sessionsByOwner.clear();
        subscriptionsBySession.clear();
    }

}
