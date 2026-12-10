// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: no shared upstream HERE key; the widget's key, then the operator's, else OpenStreetMap.
import L from 'leaflet';
import LeafletMap from '../leaflet-map';
import { DEFAULT_ZOOM_LEVEL, WidgetUnitedMapSettings } from '../map-models';
import { tvtMapKey } from '@app/tvt/map-keys';
import { WidgetContext } from '@home/models/widget-component.models';
import { hereV3Provider } from '@shared/models/widget/maps/map.models';

export class HEREMap extends LeafletMap {
    constructor(ctx: WidgetContext, $container: HTMLElement, options: WidgetUnitedMapSettings) {
        super(ctx, $container, options);
        const map = L.map($container, {
          doubleClickZoom: !this.options.disableDoubleClickZooming,
          zoomControl: !this.options.disableZoomControl
        }).setView(options?.parsedDefaultCenterPosition, options?.defaultZoomLevel || DEFAULT_ZOOM_LEVEL);
        tvtMapKey(ctx.http, 'here', options.credentials?.apiKey).subscribe((apiKey) => {
          const tileLayer = apiKey
            ? L.tileLayer.provider(hereV3Provider(options.mapProviderHere), {apiKey})
            : L.tileLayer.provider('OpenStreetMap.Mapnik');
          tileLayer.addTo(map);
        });
        super.setMap(map);
    }
}
