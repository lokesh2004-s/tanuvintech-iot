// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import { HttpClient } from '@angular/common/http';
import L from 'leaflet';
import { Observable, of } from 'rxjs';
import { catchError, map, shareReplay } from 'rxjs/operators';

/**
 * Map provider keys configured by the operator (TVT_MAP_GOOGLE_API_KEY / TVT_MAP_HERE_API_KEY, docs/WIDGETS.md).
 * The upstream UI shipped shared public keys; they are removed. A widget's own key wins, then the operator's key;
 * with neither, Google and HERE layers fall back to OpenStreetMap, which needs no key.
 *
 * tileUrl / tileAttribution (TVT_MAP_TILE_URL / TVT_MAP_TILE_ATTRIBUTION) replace the public tile.openstreetmap.org
 * for every OpenStreetMap layer: its usage policy does not allow heavy or commercial use (docs/WIDGETS.md "Map tiles").
 *
 * extraProviders (TVT_MAP_EXTRA_PROVIDERS) lists the providers the operator has an agreement with: esri, carto, tencent.
 * Their layers were usable without a key or a contract upstream; here they stay off until the operator lists them.
 */
export interface TvtMapKeys {
  google: string;
  here: string;
  tileUrl: string;
  tileAttribution: string;
  extraProviders: string;
}

const NO_KEYS: TvtMapKeys = {google: '', here: '', tileUrl: '', tileAttribution: '', extraProviders: ''};

let keys$: Observable<TvtMapKeys>;

export function tvtMapKeys(http: HttpClient): Observable<TvtMapKeys> {
  if (!keys$) {
    keys$ = http.get<TvtMapKeys>('/api/noauth/tvt/map-keys').pipe(
      map(k => ({google: k?.google || '', here: k?.here || '', tileUrl: k?.tileUrl || '',
        tileAttribution: k?.tileAttribution || '', extraProviders: k?.extraProviders || ''})),
      catchError(() => of(NO_KEYS)),
      shareReplay(1)
    );
  }
  return keys$;
}

/** The widget's own key if set, otherwise the operator's key for the provider ('' if none). */
export function tvtMapKey(http: HttpClient, provider: keyof TvtMapKeys, widgetKey: string): Observable<string> {
  if (widgetKey) {
    return of(widgetKey);
  }
  return tvtMapKeys(http).pipe(map(k => k[provider]));
}

const OSM_LAYER_PREFIX = 'OpenStreetMap.';
const OSM_DEFAULT_LAYER = 'OpenStreetMap.Mapnik';

/** Leaflet-providers name prefix -> the name used in TVT_MAP_EXTRA_PROVIDERS. */
const CONTRACT_PROVIDERS: {[prefix: string]: string} = {Esri: 'esri', CartoDB: 'carto', Tencent: 'tencent'};

/** False for a layer of a provider that needs an agreement the operator has not declared. */
export function tvtLayerAllowed(keys: TvtMapKeys, providerName: string): boolean {
  const provider = CONTRACT_PROVIDERS[(providerName || '').split('.')[0]];
  return !provider || (keys || NO_KEYS).extraProviders.split(',').includes(provider);
}

/** Leaflet renders attribution as HTML; the operator's credit is plain text. */
export function tvtEscapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c]));
}

/**
 * The layer for a leaflet-providers name. OpenStreetMap.* layers use the operator's tile server when one is set
 * (with its credit); a provider the operator has not enabled becomes the OpenStreetMap layer; everything else is the
 * provider's own layer with its credit.
 */
export function tvtTileLayer(http: HttpClient, providerName: string): Observable<L.TileLayer> {
  return tvtMapKeys(http).pipe(
    map(k => {
      const name = tvtLayerAllowed(k, providerName) ? providerName : OSM_DEFAULT_LAYER;
      return k.tileUrl && name.startsWith(OSM_LAYER_PREFIX)
        ? L.tileLayer(k.tileUrl, {attribution: tvtEscapeHtml(k.tileAttribution), maxZoom: 19})
        : L.tileLayer.provider(name);
    })
  );
}
