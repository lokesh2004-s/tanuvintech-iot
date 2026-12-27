// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: no shared upstream Google key; the widget's key, then the operator's, else OpenStreetMap
// (from the operator's tile server when set).
import L from 'leaflet';
import { tvtMapKey, tvtTileLayer } from '@app/tvt/map-keys';
import LeafletMap from '../leaflet-map';
import { DEFAULT_ZOOM_LEVEL, WidgetUnitedMapSettings } from '../map-models';
import 'leaflet.gridlayer.googlemutant';
import { ResourcesService } from '@core/services/resources.service';
import { WidgetContext } from '@home/models/widget-component.models';

const gmGlobals: GmGlobal = {};

interface GmGlobal {
  [key: string]: boolean;
}

export class GoogleMap extends LeafletMap {
  private resource: ResourcesService;

  constructor(ctx: WidgetContext, $container: HTMLElement, options: WidgetUnitedMapSettings) {
    super(ctx, $container, options);
    this.resource = ctx.$injector.get(ResourcesService);
    tvtMapKey(ctx.http, 'google', options.gmApiKey).subscribe((apiKey) => {
      if (!apiKey) {
        // Tanuvintech: no key configured, show OpenStreetMap (docs/WIDGETS.md)
        const osm = L.map($container, {
          doubleClickZoom: !this.options.disableDoubleClickZooming,
          zoomControl: !this.options.disableZoomControl
        }).setView(options?.parsedDefaultCenterPosition, options?.defaultZoomLevel || DEFAULT_ZOOM_LEVEL);
        tvtTileLayer(ctx.http, 'OpenStreetMap.Mapnik').subscribe(layer => layer.addTo(osm));
        super.setMap(osm);
        return;
      }
      this.loadGoogle(() => {
        const map = L.map($container, {
          attributionControl: false,
          doubleClickZoom: !this.options.disableDoubleClickZooming,
          zoomControl: !this.options.disableZoomControl
        }).setView(options?.parsedDefaultCenterPosition, options?.defaultZoomLevel || DEFAULT_ZOOM_LEVEL);
        (L.gridLayer as any).googleMutant({
          type: options?.gmDefaultMapType || 'roadmap'
        }).addTo(map);
        super.setMap(map);
      }, apiKey);
    });
  }

  private loadGoogle(callback: () => void, apiKey: string) {
    if (gmGlobals[apiKey]) {
      callback();
    } else {
      this.resource.loadResource(`https://maps.googleapis.com/maps/api/js?key=${apiKey}`).subscribe({
        next: () => {
          gmGlobals[apiKey] = true;
          callback();
        },
        error: (error) => {
          gmGlobals[apiKey] = false;
          console.error(`Google map api load failed!`, error);
        }
      });
    }
  }
}
