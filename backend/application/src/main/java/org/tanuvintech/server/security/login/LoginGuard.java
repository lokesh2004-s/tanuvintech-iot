// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.login;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.LockedException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Brute-force protection for {@code POST /api/auth/login} (docs/SECURITY.md "Login limits"):
 * <ul>
 *   <li><b>Rate limits</b> (token buckets) on every attempt, per client IP and per username.</li>
 *   <li><b>User lockout</b>: {@code max-failures} failed logins within {@code window} lock the username for
 *       {@code duration}; the lock ends by itself. Keyed by the normalised username, existing or not, so the
 *       answer never tells whether an account exists.</li>
 *   <li><b>IP lockout</b>: {@code ip-max-failures} failed logins from one IP within {@code window} block that IP
 *       for {@code duration}.</li>
 * </ul>
 * State is in memory (one node, ARCHITECTURE.md §1) and is lost on restart. This replaces CE's permanent
 * "disable after N failures" lock, which let anyone disable any account (see SecurityBaseline).
 */
@Slf4j
@Component
public class LoginGuard {

    private final int maxFailures;
    private final int ipMaxFailures;
    private final long windowMs;
    private final long lockMs;
    private final Limit perIp;
    private final Limit perUser;
    private final Set<String> exemptIps;
    private final Clock clock;

    private final Cache<String, Bucket> ipBuckets;
    private final Cache<String, Bucket> userBuckets;
    private final Cache<String, Failures> userFailures;
    private final Cache<String, Failures> ipFailures;

    @Autowired
    public LoginGuard(@Value("${tvt.security.lockout.max-failures:5}") int maxFailures,
                      @Value("${tvt.security.lockout.ip-max-failures:20}") int ipMaxFailures,
                      @Value("${tvt.security.lockout.window-seconds:900}") long windowSeconds,
                      @Value("${tvt.security.lockout.duration-seconds:900}") long lockSeconds,
                      @Value("${tvt.security.login-rate-limit.per-ip:30:60}") String perIp,
                      @Value("${tvt.security.login-rate-limit.per-user:10:60}") String perUser,
                      @Value("${tvt.security.login-rate-limit.exempt-ips:}") String exemptIps) {
        this(maxFailures, ipMaxFailures, Duration.ofSeconds(windowSeconds), Duration.ofSeconds(lockSeconds), perIp, perUser, exemptIps, Clock.systemUTC());
    }

    LoginGuard(int maxFailures, int ipMaxFailures, Duration window, Duration lockDuration, String perIp, String perUser,
               String exemptIps, Clock clock) {
        this.maxFailures = maxFailures;
        this.ipMaxFailures = ipMaxFailures;
        this.windowMs = window.toMillis();
        this.lockMs = lockDuration.toMillis();
        this.perIp = Limit.parse(perIp);
        this.perUser = Limit.parse(perUser);
        this.exemptIps = Arrays.stream(exemptIps == null ? new String[0] : exemptIps.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        this.clock = clock;
        Duration keep = Duration.ofMillis(Math.max(windowMs, lockMs) + Duration.ofMinutes(5).toMillis());
        this.ipBuckets = Caffeine.newBuilder().maximumSize(100_000).expireAfterAccess(Duration.ofMinutes(30)).build();
        this.userBuckets = Caffeine.newBuilder().maximumSize(100_000).expireAfterAccess(Duration.ofMinutes(30)).build();
        this.userFailures = Caffeine.newBuilder().maximumSize(100_000).expireAfterAccess(keep).build();
        this.ipFailures = Caffeine.newBuilder().maximumSize(100_000).expireAfterAccess(keep).build();
    }

    /** Called before the password is checked. Throws if the attempt must be refused. */
    public void checkAllowed(String username, String ip) {
        long now = clock.millis();
        String user = normalise(username);
        boolean exempt = ip != null && exemptIps.contains(ip);
        if (!exempt && ip != null) {
            Failures f = ipFailures.getIfPresent(ip);
            if (f != null && f.lockedUntil(now) > now) {
                throw new LoginThrottledException("Too many failed logins from this address", seconds(f.lockedUntil(now) - now));
            }
            long wait = ipBuckets.get(ip, k -> new Bucket(perIp, now)).tryTake(now);
            if (wait > 0) {
                throw new LoginThrottledException("Too many login attempts from this address", seconds(wait));
            }
        }
        Failures uf = userFailures.getIfPresent(user);
        if (uf != null && uf.lockedUntil(now) > now) {
            throw new LockedException("Authentication Failed. Username was locked due to security policy.");
        }
        if (exempt) {
            return; // exempt addresses skip the rate limits, never the user lockout
        }
        long wait = userBuckets.get(user, k -> new Bucket(perUser, now)).tryTake(now);
        if (wait > 0) {
            throw new LoginThrottledException("Too many login attempts for this user", seconds(wait));
        }
    }

    /** Records a failed password check. Returns true if this failure locked the username. */
    public boolean recordFailure(String username, String ip) {
        long now = clock.millis();
        boolean locked = userFailures.get(normalise(username), k -> new Failures()).add(now, windowMs, maxFailures, lockMs);
        if (locked) {
            log.warn("Login locked for user [{}] for {} s after {} failures", normalise(username), lockMs / 1000, maxFailures);
        }
        if (ip != null && !exemptIps.contains(ip)) {
            if (ipFailures.get(ip, k -> new Failures()).add(now, windowMs, ipMaxFailures, lockMs)) {
                log.warn("Login blocked for address [{}] for {} s after {} failures", ip, lockMs / 1000, ipMaxFailures);
            }
        }
        return locked;
    }

    /** A successful login clears the username's failure history (not the IP's). */
    public void recordSuccess(String username, String ip) {
        userFailures.invalidate(normalise(username));
    }

    /** Clears all state. For tests and for an operator unlock. */
    public void reset() {
        ipBuckets.invalidateAll();
        userBuckets.invalidateAll();
        userFailures.invalidateAll();
        ipFailures.invalidateAll();
    }

    private static String normalise(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private static long seconds(long ms) {
        return Math.max(1, (ms + 999) / 1000);
    }

    /** "capacity:periodSeconds", e.g. "30:60" = 30 attempts per minute (refilled continuously). */
    record Limit(int capacity, long periodMs) {
        static Limit parse(String spec) {
            String[] p = spec.trim().split(":");
            if (p.length != 2) {
                throw new IllegalArgumentException("Rate limit must be capacity:seconds, got " + spec);
            }
            int capacity = Integer.parseInt(p[0].trim());
            long seconds = Long.parseLong(p[1].trim());
            if (capacity < 1 || seconds < 1) {
                throw new IllegalArgumentException("Rate limit must be positive, got " + spec);
            }
            return new Limit(capacity, seconds * 1000);
        }
    }

    static final class Bucket {
        private final Limit limit;
        private double tokens;
        private long last;

        Bucket(Limit limit, long now) {
            this.limit = limit;
            this.tokens = limit.capacity();
            this.last = now;
        }

        /** Takes one token. Returns 0 on success, else the milliseconds until a token is available. */
        synchronized long tryTake(long now) {
            double ratePerMs = (double) limit.capacity() / limit.periodMs();
            tokens = Math.min(limit.capacity(), tokens + (now - last) * ratePerMs);
            last = now;
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            return (long) Math.ceil((1 - tokens) / ratePerMs);
        }
    }

    static final class Failures {
        private final Deque<Long> times = new ArrayDeque<>();
        private long lockedUntil;

        synchronized long lockedUntil(long now) {
            return lockedUntil;
        }

        /** Adds a failure; returns true if it starts a lock. */
        synchronized boolean add(long now, long windowMs, int max, long lockMs) {
            if (max <= 0) {
                return false;
            }
            while (!times.isEmpty() && times.peekFirst() <= now - windowMs) {
                times.pollFirst();
            }
            times.addLast(now);
            if (times.size() >= max && lockedUntil <= now) {
                lockedUntil = now + lockMs;
                times.clear();
                return true;
            }
            return false;
        }
    }

}
