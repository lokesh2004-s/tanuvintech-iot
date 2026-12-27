// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: no shared upstream HERE key; the widget's key, then the operator's, else OpenStreetMap
// (from the operator's tile server when set).
import L from 'leaflet';
import LeafletMap from '../leaflet-map';
import { DEFAULT_ZOOM_LEVEL, WidgetUnitedMapSettings } from '../map-models';
import { tvtMapKey, tvtTileLayer } from '@app/tvt/map-keys';
import { WidgetContext } from '@home/models/widget-component.models';
import { hereV3Provider } from '@shared/models/widget/maps/map.models';
import { Observable, of } from 'rxjs';
import { switchMap } from 'rxjs/operators';

export class HEREMap extends LeafletMap {
    constructor(ctx: WidgetContext, $container: HTMLElement, options: WidgetUnitedMapSettings) {
        super(ctx, $container, options);
        const map = L.map($container, {
          doubleClickZoom: !this.options.disableDoubleClickZooming,
          zoomControl: !this.options.disableZoomControl
        }).setView(options?.parsedDefaultCenterPosition, options?.defaultZoomLevel || DEFAULT_ZOOM_LEVEL);
        tvtMapKey(ctx.http, 'here', options.credentials?.apiKey).pipe(
          switchMap((apiKey): Observable<L.TileLayer> => apiKey
            ? of(L.tileLayer.provider(hereV3Provider(options.mapProviderHere), {apiKey}))
            : tvtTileLayer(ctx.http, 'OpenStreetMap.Mapnik'))
        ).subscribe(tileLayer => tileLayer.addTo(map));
        super.setMap(map);
    }
}
