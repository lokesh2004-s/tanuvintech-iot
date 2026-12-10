// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.transport;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.tanuvintech.server.ingest.DeviceApiBackPressureTestAccess;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Bounded ingest queue (ARCHITECTURE.md §6): closes at capacity, opens below capacity * resume-ratio. */
class IngestGateTest {

    @Test
    void closesAtCapacityAndOpensOnlyBelowTheResumeMark() {
        AtomicInteger lag = new AtomicInteger();
        IngestGate gate = new IngestGate(lag::get, 100, 0.8, 1, 50);
        assertThat(gate.getResumeBelow()).isEqualTo(80);

        lag.set(99);
        assertThat(gate.isFull()).isFalse();
        lag.set(100);
        assertThat(gate.isFull()).isTrue();
        assertThat(gate.getClosedEvents()).isEqualTo(1);

        // hysteresis: still closed between the resume mark and capacity
        lag.set(90);
        assertThat(gate.isFull()).isTrue();
        lag.set(80);
        assertThat(gate.isFull()).isTrue();
        lag.set(79);
        assertThat(gate.isFull()).isFalse();
        lag.set(95);
        assertThat(gate.isFull()).isFalse();
        lag.set(150);
        assertThat(gate.isFull()).isTrue();
        assertThat(gate.getClosedEvents()).isEqualTo(2);
    }

    @Test
    void rejectsNonsenseSettings() {
        assertThatThrownBy(() -> new IngestGate(() -> 0, 0, 0.8, 1, 50)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IngestGate(() -> 0, 10, 0, 1, 50)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IngestGate(() -> 0, 10, 1.5, 1, 50)).isInstanceOf(IllegalArgumentException.class);
        IngestGate g = new IngestGate(() -> 0, 1, 0.1, 0, 0);
        assertThat(g.getResumeBelow()).isEqualTo(1);
        assertThat(g.getRetryAfterSeconds()).isEqualTo(1);
        assertThat(g.getResumeCheckMillis()).isEqualTo(1);
    }

    @Test
    void httpUploadsGet429WithRetryAfterOnlyWhileFull() throws Exception {
        AtomicInteger lag = new AtomicInteger();
        IngestGate gate = new IngestGate(lag::get, 10, 0.5, 2, 50);

        MockHttpServletResponse ok = new MockHttpServletResponse();
        assertThat(DeviceApiBackPressureTestAccess.preHandle(gate, new MockHttpServletRequest("POST", "/api/v1/t/telemetry"), ok)).isTrue();

        lag.set(10);
        MockHttpServletResponse full = new MockHttpServletResponse();
        assertThat(DeviceApiBackPressureTestAccess.preHandle(gate, new MockHttpServletRequest("POST", "/api/v1/t/telemetry"), full)).isFalse();
        assertThat(full.getStatus()).isEqualTo(429);
        assertThat(full.getHeader("Retry-After")).isEqualTo("2");
        assertThat(full.getContentAsString()).contains("INGEST_QUEUE_FULL");
        assertThat(gate.getHttpRejected()).isEqualTo(1);

        // reads are never gated
        assertThat(DeviceApiBackPressureTestAccess.preHandle(gate, new MockHttpServletRequest("GET", "/api/v1/t/attributes"), new MockHttpServletResponse())).isTrue();
    }

}
