// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: OpenStreetMap layers use the operator's tile server when set (tvt/map-keys.ts).
import L from 'leaflet';
import { tvtTileLayer } from '@app/tvt/map-keys';
import LeafletMap from '../leaflet-map';
import { DEFAULT_ZOOM_LEVEL, WidgetUnitedMapSettings } from '../map-models';
import { WidgetContext } from '@home/models/widget-component.models';

export class OpenStreetMap extends LeafletMap {
    constructor(ctx: WidgetContext, $container: HTMLElement, options: WidgetUnitedMapSettings) {
        super(ctx, $container, options);
        const map =  L.map($container, {
          doubleClickZoom: !this.options.disableDoubleClickZooming,
          zoomControl: !this.options.disableZoomControl
        }).setView(options?.parsedDefaultCenterPosition, options?.defaultZoomLevel || DEFAULT_ZOOM_LEVEL);
        if (options.useCustomProvider) {
          L.tileLayer(options.customProviderTileUrl).addTo(map);
        } else {
          tvtTileLayer(ctx.http, options.mapProvider || 'OpenStreetMap.Mapnik').subscribe(layer => layer.addTo(map));
        }
        super.setMap(map);
    }
}
