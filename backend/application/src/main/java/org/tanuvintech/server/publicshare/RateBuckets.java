// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.publicshare;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Clock;
import java.time.Duration;

/**
 * Continuously refilled token buckets keyed by a string ("capacity:seconds", e.g. "300:60" = 300 per minute).
 * In memory, which is exact for the single-node monolith.
 */
public final class RateBuckets {

    private final int capacity;
    private final long periodMs;
    private final Clock clock;
    private final Cache<String, Bucket> buckets;

    public RateBuckets(String spec, Clock clock) {
        String[] p = spec.trim().split(":");
        if (p.length != 2) {
            throw new IllegalArgumentException("Rate limit must be capacity:seconds, got " + spec);
        }
        this.capacity = Integer.parseInt(p[0].trim());
        long seconds = Long.parseLong(p[1].trim());
        if (capacity < 1 || seconds < 1) {
            throw new IllegalArgumentException("Rate limit must be positive, got " + spec);
        }
        this.periodMs = seconds * 1000;
        this.clock = clock;
        this.buckets = Caffeine.newBuilder().maximumSize(100_000).expireAfterAccess(Duration.ofMinutes(30)).build();
    }

    /** Takes one token for the key. Returns 0 if allowed, otherwise the seconds until a token is available. */
    public long tryTake(String key) {
        long now = clock.millis();
        long waitMs = buckets.get(key, k -> new Bucket(now)).tryTake(now);
        return waitMs <= 0 ? 0 : Math.max(1, (waitMs + 999) / 1000);
    }

    public void reset() {
        buckets.invalidateAll();
    }

    private final class Bucket {
        private double tokens;
        private long last;

        Bucket(long now) {
            this.tokens = capacity;
            this.last = now;
        }

        synchronized long tryTake(long now) {
            double ratePerMs = (double) capacity / periodMs;
            tokens = Math.min(capacity, tokens + (now - last) * ratePerMs);
            last = now;
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            return (long) Math.ceil((1 - tokens) / ratePerMs);
        }
    }
}
