// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import { HttpClient } from '@angular/common/http';
import { Observable, of } from 'rxjs';
import { catchError, map, shareReplay } from 'rxjs/operators';

/**
 * Map provider keys configured by the operator (TVT_MAP_GOOGLE_API_KEY / TVT_MAP_HERE_API_KEY, docs/WIDGETS.md).
 * The upstream UI shipped shared public keys; they are removed. A widget's own key wins, then the operator's key;
 * with neither, Google and HERE layers fall back to OpenStreetMap, which needs no key.
 */
export interface TvtMapKeys {
  google: string;
  here: string;
}

const NO_KEYS: TvtMapKeys = {google: '', here: ''};

let keys$: Observable<TvtMapKeys>;

export function tvtMapKeys(http: HttpClient): Observable<TvtMapKeys> {
  if (!keys$) {
    keys$ = http.get<TvtMapKeys>('/api/noauth/tvt/map-keys').pipe(
      map(k => ({google: k?.google || '', here: k?.here || ''})),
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
