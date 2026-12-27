// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: Tencent tiles only when the operator enables them, else OpenStreetMap (tvt/map-keys.ts).
import L from 'leaflet';
import { tvtLayerAllowed, tvtMapKeys, tvtTileLayer } from '@app/tvt/map-keys';
import LeafletMap from '../leaflet-map';
import { DEFAULT_ZOOM_LEVEL, WidgetUnitedMapSettings } from '../map-models';
import { WidgetContext } from '@home/models/widget-component.models';

export class TencentMap extends LeafletMap {
  constructor(ctx: WidgetContext, $container: HTMLElement, options: WidgetUnitedMapSettings) {
    super(ctx, $container, options);
    const txUrl = 'https://rt{s}.map.gtimg.com/realtimerender?z={z}&x={x}&y={y}&type=vector&style=0';
    const map = L.map($container, {
      doubleClickZoom: !this.options.disableDoubleClickZooming,
      zoomControl: !this.options.disableZoomControl
    }).setView(options?.parsedDefaultCenterPosition, options?.defaultZoomLevel || DEFAULT_ZOOM_LEVEL);
    tvtMapKeys(ctx.http).subscribe(keys => {
      if (tvtLayerAllowed(keys, 'Tencent.Normal')) {
        L.tileLayer(txUrl, {
          subdomains: '0123',
          tms: true,
          attribution: '&copy;2024 Tencent - GS(2023)1171号'
        }).addTo(map);
      } else {
        tvtTileLayer(ctx.http, 'OpenStreetMap.Mapnik').subscribe(layer => layer.addTo(map));
      }
    });
    super.setMap(map);
  }
}
