// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.transport;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.server.queue.memory.InMemoryStorage;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;

/**
 * Back-pressure for the device transports (docs/ARCHITECTURE.md §6, docs/DEVICE_API.md "Back-pressure").
 * <p>
 * The monolith's in-process queue (CE {@code InMemoryStorage}) is unbounded. This gate bounds it: when the total
 * backlog of the in-process topics reaches {@code tvt.ingest.queue-capacity} the gate closes, the MQTT transport stops
 * reading from its sockets (Netty auto-read off, so TCP slows the device down) and the HTTP device API answers 429.
 * The gate opens again once the backlog drops below {@code capacity * resume-ratio} (hysteresis, so it does not
 * flap at the boundary). Messages already read from a socket are never dropped: they wait in the session's queue.
 * <p>
 * Designed for Tanuvintech (not observed on the reference, LEDGER unk_f1ac963e).
 */
@Slf4j
@Component
public class IngestGate {

    private final int capacity;
    private final int resumeBelow;
    private final int retryAfterSeconds;
    private final long resumeCheckMillis;
    private final IntSupplier backlog;

    private volatile boolean closed;
    private final AtomicLong closedEvents = new AtomicLong();
    private final AtomicLong httpRejected = new AtomicLong();
    private final AtomicLong mqttPauses = new AtomicLong();

    @Autowired
    public IngestGate(@Autowired(required = false) InMemoryStorage storage,
                      @Value("${tvt.ingest.queue-capacity:50000}") int capacity,
                      @Value("${tvt.ingest.resume-ratio:0.8}") double resumeRatio,
                      @Value("${tvt.ingest.retry-after-seconds:1}") int retryAfterSeconds,
                      @Value("${tvt.ingest.resume-check-ms:50}") long resumeCheckMillis) {
        this(storage == null ? () -> 0 : storage::getLagTotal, capacity, resumeRatio, retryAfterSeconds, resumeCheckMillis);
    }

    public IngestGate(IntSupplier backlog, int capacity, double resumeRatio, int retryAfterSeconds, long resumeCheckMillis) {
        if (capacity < 1) {
            throw new IllegalArgumentException("tvt.ingest.queue-capacity must be at least 1");
        }
        if (resumeRatio <= 0 || resumeRatio > 1) {
            throw new IllegalArgumentException("tvt.ingest.resume-ratio must be in (0, 1]");
        }
        this.backlog = backlog;
        this.capacity = capacity;
        this.resumeBelow = Math.max(1, (int) Math.floor(capacity * resumeRatio));
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
        this.resumeCheckMillis = Math.max(1, resumeCheckMillis);
    }

    /** True while the ingest queue is full. Cheap: one size() per in-process topic. */
    public boolean isFull() {
        int lag = backlog.getAsInt();
        if (closed) {
            if (lag < resumeBelow) {
                closed = false;
                log.info("Ingest queue below {} ({}), device transports resume", resumeBelow, lag);
            }
        } else if (lag >= capacity) {
            closed = true;
            closedEvents.incrementAndGet();
            log.warn("Ingest queue full ({} >= {}), MQTT reads paused and HTTP device API answers 429", lag, capacity);
        }
        return closed;
    }

    /** True while the gate is closed, without re-evaluating it (for the M9 metric tvt_ingest_gate_closed). */
    public boolean isClosed() {
        return closed;
    }

    public int getBacklog() {
        return backlog.getAsInt();
    }

    public int getCapacity() {
        return capacity;
    }

    public int getResumeBelow() {
        return resumeBelow;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public long getResumeCheckMillis() {
        return resumeCheckMillis;
    }

    public void onHttpRejected() {
        httpRejected.incrementAndGet();
    }

    public void onMqttPaused() {
        mqttPauses.incrementAndGet();
    }

    public long getClosedEvents() {
        return closedEvents.get();
    }

    public long getHttpRejected() {
        return httpRejected.get();
    }

    public long getMqttPauses() {
        return mqttPauses.get();
    }

}
