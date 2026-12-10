// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.dao.device;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** "Shown once" rules for device access tokens (docs/SECURITY.md "Device credentials"). */
class DeviceTokenRevealStoreTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final AtomicReference<UUID> currentUser = new AtomicReference<>();
    private DeviceTokenRevealStore store;
    private final UUID device = UUID.randomUUID();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<CurrentUserIdSupplier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(currentUser::get);
        store = new DeviceTokenRevealStore(provider, 300, now::get);
    }

    @Test
    void onlyTheUserWhoSetTheTokenCanSeeIt() {
        currentUser.set(alice);
        store.put(device, "plain-token-123456");
        assertThat(store.peek(device, alice)).isEqualTo("plain-token-123456");
        assertThat(store.peek(device, bob)).isNull();
        assertThat(store.peek(device, null)).isNull();
    }

    @Test
    void expiresAfterTheWindow() {
        currentUser.set(alice);
        store.put(device, "plain-token-123456");
        now.addAndGet(299_000);
        assertThat(store.peek(device, alice)).isNotNull();
        now.addAndGet(1_000);
        assertThat(store.peek(device, alice)).isNull();
        assertThat(store.size()).isZero();
    }

    @Test
    void acknowledgeByOwnerEndsItOthersCannot() {
        currentUser.set(alice);
        store.put(device, "plain-token-123456");
        assertThat(store.acknowledge(device, bob)).isFalse();
        assertThat(store.peek(device, alice)).isNotNull();
        assertThat(store.acknowledge(device, alice)).isTrue();
        assertThat(store.peek(device, alice)).isNull();
    }

    @Test
    void takeIsForServerSideFlowsAndRemoves() {
        currentUser.set(null);
        store.put(device, "provisioned-token-1");
        assertThat(store.take(device)).isEqualTo("provisioned-token-1");
        assertThat(store.take(device)).isNull();
    }

    @Test
    void forgetAndReplace() {
        currentUser.set(alice);
        store.put(device, "first-token-1234567");
        store.put(device, "second-token-123456");
        assertThat(store.peek(device, alice)).isEqualTo("second-token-123456");
        store.forget(device);
        assertThat(store.peek(device, alice)).isNull();
    }

    @Test
    void zeroWindowDisablesReveal() {
        @SuppressWarnings("unchecked")
        ObjectProvider<CurrentUserIdSupplier> provider = mock(ObjectProvider.class);
        DeviceTokenRevealStore off = new DeviceTokenRevealStore(provider, 0, now::get);
        off.put(device, "plain-token-123456");
        assertThat(off.size()).isZero();
    }

}
