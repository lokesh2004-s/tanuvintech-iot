// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.widget;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Map settings for the map widgets (docs/WIDGETS.md "Maps"). Upstream shipped shared public Google and HERE keys
 * inside the UI bundle and the system widget JSON; Tanuvintech removed them. The owner sets
 * {@code TVT_MAP_GOOGLE_API_KEY} / {@code TVT_MAP_HERE_API_KEY}; without them the widgets fall back to OpenStreetMap,
 * which needs no key.
 * <p>
 * OpenStreetMap layers load tiles from the volunteer-run {@code tile.openstreetmap.org} by default. Its usage policy
 * does not allow heavy or commercial use, so a production site sets {@code TVT_MAP_TILE_URL} (and
 * {@code TVT_MAP_TILE_ATTRIBUTION}) to its own tile server or a paid provider; every OpenStreetMap layer then uses it.
 * <p>
 * Esri, CARTO and Tencent layers need an agreement with the provider for commercial use. They stay off until the owner
 * lists the provider in {@code TVT_MAP_EXTRA_PROVIDERS} (comma-separated: esri, carto, tencent).
 * <p>
 * These are browser settings (the map scripts and tiles are requested by the viewer's browser), so they are served
 * without authentication: public dashboards need them before any login, and the values are visible in the browser
 * anyway. Restrict each key to the platform's domain in the provider's console.
 */
@Slf4j
@Hidden
@RestController
public class TvtMapKeysController {

    static final String DEFAULT_ATTRIBUTION = "© OpenStreetMap contributors";

    /** https only (the CSP allows https images), with the {z}/{x}/{y} placeholders Leaflet fills in. */
    private static final Pattern TILE_URL = Pattern.compile("^https://[^\\s\"'<>]+$");

    static final List<String> EXTRA_PROVIDERS = List.of("esri", "carto", "tencent");

    private final String googleApiKey;
    private final String hereApiKey;
    private final String tileUrl;
    private final String tileAttribution;
    private final String extraProviders;

    public TvtMapKeysController(@Value("${tvt.map.google-api-key:}") String googleApiKey,
                                @Value("${tvt.map.here-api-key:}") String hereApiKey,
                                @Value("${tvt.map.tile-url:}") String tileUrl,
                                @Value("${tvt.map.tile-attribution:}") String tileAttribution,
                                @Value("${tvt.map.extra-providers:}") String extraProviders) {
        this.googleApiKey = trim(googleApiKey);
        this.hereApiKey = trim(hereApiKey);
        this.tileUrl = validTileUrl(trim(tileUrl));
        String attribution = trim(tileAttribution);
        this.tileAttribution = this.tileUrl.isEmpty() ? "" : (attribution.isEmpty() ? DEFAULT_ATTRIBUTION : attribution);
        this.extraProviders = validExtraProviders(extraProviders);
        if (this.tileUrl.isEmpty()) {
            log.warn("TVT_MAP_TILE_URL is not set: OpenStreetMap map layers use the public tile.openstreetmap.org, "
                    + "which does not allow heavy or commercial use. Set your own tile server (docs/WIDGETS.md \"Map tiles\").");
        }
    }

    @GetMapping("/api/noauth/tvt/map-keys")
    public ResponseEntity<Map<String, String>> getMapKeys() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
                .body(Map.of("google", googleApiKey, "here", hereApiKey,
                        "tileUrl", tileUrl, "tileAttribution", tileAttribution,
                        "extraProviders", extraProviders));
    }

    static String validTileUrl(String url) {
        if (url.isEmpty()) {
            return "";
        }
        if (!TILE_URL.matcher(url).matches() || !url.contains("{z}") || !url.contains("{x}") || !url.contains("{y}")) {
            log.error("TVT_MAP_TILE_URL ignored: it must start with https:// and contain {z}, {x} and {y} "
                    + "(docs/WIDGETS.md \"Map tiles\"). OpenStreetMap layers keep the public tile server.");
            return "";
        }
        return url;
    }

    /** The known names from the list, lower case; unknown names are logged and ignored. */
    static String validExtraProviders(String value) {
        return Arrays.stream(trim(value).toLowerCase(Locale.ROOT).split(","))
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .distinct()
                .filter(name -> {
                    boolean known = EXTRA_PROVIDERS.contains(name);
                    if (!known) {
                        log.error("TVT_MAP_EXTRA_PROVIDERS: unknown provider ignored; allowed: {}", EXTRA_PROVIDERS);
                    }
                    return known;
                })
                .collect(Collectors.joining(","));
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
