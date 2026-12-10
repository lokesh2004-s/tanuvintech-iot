// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.widget;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/**
 * Map provider keys for the map widgets (docs/WIDGETS.md "Maps"). Upstream shipped shared public Google and HERE keys
 * inside the UI bundle and the system widget JSON; Tanuvintech removed them. The owner sets
 * {@code TVT_MAP_GOOGLE_API_KEY} / {@code TVT_MAP_HERE_API_KEY}; without them the widgets fall back to OpenStreetMap,
 * which needs no key.
 * <p>
 * These are browser keys (the map scripts and tiles are requested by the viewer's browser), so they are served without
 * authentication: public dashboards need them before any login, and the key is visible in the browser anyway. Restrict
 * each key to the platform's domain in the provider's console.
 */
@Hidden
@RestController
public class TvtMapKeysController {

    private final String googleApiKey;
    private final String hereApiKey;

    public TvtMapKeysController(@Value("${tvt.map.google-api-key:}") String googleApiKey,
                                @Value("${tvt.map.here-api-key:}") String hereApiKey) {
        this.googleApiKey = googleApiKey == null ? "" : googleApiKey.trim();
        this.hereApiKey = hereApiKey == null ? "" : hereApiKey.trim();
    }

    @GetMapping("/api/noauth/tvt/map-keys")
    public ResponseEntity<Map<String, String>> getMapKeys() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
                .body(Map.of("google", googleApiKey, "here", hereApiKey));
    }
}
