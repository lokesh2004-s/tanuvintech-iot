// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.widget;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class TvtMapKeysControllerTest {

    private static Map<String, String> body(String tileUrl, String attribution) {
        return new TvtMapKeysController("", "", tileUrl, attribution, "").getMapKeys().getBody();
    }

    @Test
    public void noTileServerMeansThePublicDefault() {
        Map<String, String> b = body("", "My credit");
        assertThat(b.get("tileUrl")).isEmpty();
        assertThat(b.get("tileAttribution")).isEmpty();
    }

    @Test
    public void ownTileServerWithItsCredit() {
        Map<String, String> b = body(" https://tiles.example.com/{z}/{x}/{y}.png?key=k ", " © Example, © OpenStreetMap ");
        assertThat(b.get("tileUrl")).isEqualTo("https://tiles.example.com/{z}/{x}/{y}.png?key=k");
        assertThat(b.get("tileAttribution")).isEqualTo("© Example, © OpenStreetMap");
    }

    @Test
    public void ownTileServerWithoutCreditKeepsTheOpenStreetMapCredit() {
        assertThat(body("https://tiles.example.com/{z}/{x}/{y}.png", "").get("tileAttribution"))
                .isEqualTo(TvtMapKeysController.DEFAULT_ATTRIBUTION);
    }

    @Test
    public void extraProvidersAreOffUnlessListed() {
        assertThat(body("", "").get("extraProviders")).isEmpty();
        assertThat(TvtMapKeysController.validExtraProviders(" Esri, carto,esri ,other,")).isEqualTo("esri,carto");
        assertThat(TvtMapKeysController.validExtraProviders(null)).isEmpty();
    }

    @Test
    public void badTileUrlsAreIgnored() {
        assertThat(TvtMapKeysController.validTileUrl("http://tiles.example.com/{z}/{x}/{y}.png")).isEmpty();
        assertThat(TvtMapKeysController.validTileUrl("https://tiles.example.com/tile.png")).isEmpty();
        assertThat(TvtMapKeysController.validTileUrl("https://tiles.example.com/{z}/{x}.png")).isEmpty();
        assertThat(TvtMapKeysController.validTileUrl("javascript:alert(1)//{z}{x}{y}")).isEmpty();
        assertThat(TvtMapKeysController.validTileUrl("https://x.example/{z}/{x}/{y}\"><img>")).isEmpty();
        assertThat(body("ftp://x/{z}/{x}/{y}", "credit").get("tileAttribution")).isEmpty();
    }
}
