// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: no shared upstream Google/HERE keys; the widget's key, then the operator's key
// (tvt/map-keys.ts), else an OpenStreetMap layer; OpenStreetMap layers use the operator's tile server when set;
// Esri, CARTO and Tencent layers only when the operator enables them (a CARTO layer also with its own key).
import {
  CartoMapLayerSettings,
  CustomMapLayerSettings,
  defaultCartoMapLayerSettings,
  defaultCustomMapLayerSettings,
  defaultGoogleMapLayerSettings,
  defaultHereMapLayerSettings,
  defaultLayerTitle,
  defaultOpenStreetMapLayerSettings,
  defaultTencentMapLayerSettings,
  GoogleMapLayerSettings,
  HereMapLayerSettings,
  hereV3Provider,
  MapLayerSettings,
  MapProvider,
  normalizeMapLayerSettings,
  OpenStreetMapLayerSettings,
  ReferenceLayerType,
  TencentMapLayerSettings, WEBGL_ERROR_EVENT
} from '@shared/models/widget/maps/map.models';
import { WidgetContext } from '@home/models/widget-component.models';
import { DeepPartial } from '@shared/models/common';
import { mergeDeep } from '@core/utils';
import { Observable, of, shareReplay, switchMap } from 'rxjs';
import { CustomTranslatePipe } from '@shared/pipe/custom-translate.pipe';
import L, { LeafletEvent } from 'leaflet';
import { catchError, map } from 'rxjs/operators';
import { ResourcesService } from '@core/services/resources.service';
import { StyleSpecification } from '@maplibre/maplibre-gl-style-spec';
import { tvtLayerAllowed, tvtMapKey, tvtMapKeys, tvtTileLayer } from '@app/tvt/map-keys';

/** Tanuvintech: OpenStreetMap layer used when a Google or HERE layer has no key. */
function tvtKeylessFallbackLayer(ctx: WidgetContext, provider: string): Observable<L.Layer> {
  console.warn(`No ${provider} map key configured; showing OpenStreetMap instead (docs/WIDGETS.md).`);
  return tvtTileLayer(ctx.http, defaultOpenStreetMapLayerSettings.layerType);
}

/** Tanuvintech: null (the map leaves the layer out) unless the operator enabled the layer's provider. */
function tvtEnabledLayer(ctx: WidgetContext, layerType: string, create: () => Observable<L.Layer>): Observable<L.Layer> {
  return tvtMapKeys(ctx.http).pipe(
    switchMap(keys => tvtLayerAllowed(keys, layerType) ? create() : of(null as L.Layer))
  );
}

const referenceLayerStyleUrlMap = new Map<ReferenceLayerType, string>(
  [
    [ReferenceLayerType.openstreetmap_hybrid, '/assets/map/openstreetmap_hybrid_reference_style.json'],
    [ReferenceLayerType.world_edition_hybrid, '/assets/map/world_edition_hybrid_reference_style.json'],
    [ReferenceLayerType.enhanced_contrast_hybrid, '/assets/map/enhanced_contrast_hybrid_reference_style.json']
  ]
);

const referenceLayerCache = new Map<ReferenceLayerType, Observable<StyleSpecification>>();

interface TbMapLayerData {
  layer: L.Layer;
  attribution: boolean;
}

export abstract class TbMapLayer<S extends MapLayerSettings> {

  static fromSettings(ctx: WidgetContext,
                      inputSettings: DeepPartial<MapLayerSettings>) {

    inputSettings = normalizeMapLayerSettings(inputSettings as MapLayerSettings);
    switch (inputSettings.provider) {
      case MapProvider.openstreet:
        return new TbOpenStreetMapLayer(ctx, inputSettings);
      case MapProvider.carto:
        return new TbCartoMapLayer(ctx, inputSettings);
      case MapProvider.google:
        return new TbGoogleMapLayer(ctx, inputSettings);
      case MapProvider.tencent:
        return new TbTencentMapLayer(ctx, inputSettings);
      case MapProvider.here:
        return new TbHereMapLayer(ctx, inputSettings);
      case MapProvider.custom:
        return new TbCustomMapLayer(ctx, inputSettings);
    }
  }

  protected settings: S;

  protected constructor(protected ctx: WidgetContext,
                        protected inputSettings: DeepPartial<MapLayerSettings>) {
    this.settings = mergeDeep({} as S, this.defaultSettings(), this.inputSettings as S);
  }

  public loadLayer(theMap: L.Map): Observable<L.TB.LayerData> {
    return this.generateLayer().pipe(
      switchMap((layerData) => {
        if (layerData) {
          return this.generateLayer().pipe(
            map((miniLayerData) => {
              if (miniLayerData) {
                const attributionPrefix = layerData.attribution ? theMap.attributionControl.options.prefix as string : null;
                return {
                  title: this.title(),
                  attributionPrefix: attributionPrefix,
                  layer: layerData.layer,
                  mini: miniLayerData.layer
                };
              } else {
                return null;
              }
            })
          );
        } else {
          return of(null);
        }
      })
    );
  }

  private generateLayer(): Observable<TbMapLayerData> {
    return this.createLayer().pipe(
      switchMap((baseLayer) => {
        if (baseLayer) {
          if (this.settings.referenceLayer) {
            return this.loadReferenceLayer(this.settings.referenceLayer).pipe(
              map((referenceLayer) => {
                  if (referenceLayer) {
                    const layer = L.featureGroup();
                    let baseLayerLoaded = false;
                    let referenceLayerLoaded = false;
                    baseLayer.addTo(layer);
                    referenceLayer.addTo(layer);
                    // Forwarding is needed only here: when a reference layer is present the base layer is
                    // wrapped in this featureGroup, and geo-map listens for WEBGL_ERROR_EVENT on the
                    // returned layer (the group). In the other branches the MapLibreGLLayer is returned
                    // directly and fires WEBGL_ERROR_EVENT itself, so no forwarding is required.
                    baseLayer.once(WEBGL_ERROR_EVENT, (e: LeafletEvent) => {
                      layer.fire(WEBGL_ERROR_EVENT, e);
                    });
                    baseLayer.once('load', () => {
                      baseLayerLoaded = true;
                      if (referenceLayerLoaded) {
                        layer.fire('load');
                      }
                    });
                    referenceLayer.once('load', () => {
                      referenceLayerLoaded = true;
                      if (baseLayerLoaded) {
                        layer.fire('load');
                      }
                    });
                    return {
                      layer,
                      attribution: !!baseLayer.getAttribution() || !!referenceLayer.getAttribution()
                    };
                  } else {
                    return {
                      layer: baseLayer,
                      attribution: !!baseLayer.getAttribution()
                    };
                  }
              }));
          } else {
            return of({
              layer: baseLayer,
              attribution: !!baseLayer.getAttribution()
            });
          }
        } else {
          return of(null);
        }
      }
    ));
  }

  private loadReferenceLayer(referenceLayer: ReferenceLayerType): Observable<L.Layer> {
    let spec$ = referenceLayerCache.get(referenceLayer);
    if (!spec$) {
      const styleUrl = referenceLayerStyleUrlMap.get(referenceLayer);
      spec$ = this.ctx.http.get<StyleSpecification>(styleUrl).pipe(
        shareReplay({
          bufferSize: 1,
          refCount: true
        })
      );
      referenceLayerCache.set(referenceLayer, spec$);
    }
    // Tanuvintech: the reference styles load Esri vector tiles
    return tvtEnabledLayer(this.ctx, 'Esri.', () => spec$.pipe(
      map(spec => {
        return L.TB.MapLibreGL.mapLibreGLLayer({
          style: spec,
        });
      })
    ));
  }

  private title(): string {
    const customTranslate = this.ctx.$injector.get(CustomTranslatePipe);
    if (this.settings.label) {
      return customTranslate.transform(this.settings.label);
    } else {
      return this.generateTitle();
    }
  }

  private generateTitle(): string {
    const translationKey = defaultLayerTitle(this.settings);
    if (translationKey) {
      return this.ctx.translate.instant(translationKey);
    } else {
      return 'Unknown';
    }
  };

  protected abstract defaultSettings(): S;

  protected abstract createLayer(): Observable<L.Layer>;

}

class TbOpenStreetMapLayer extends TbMapLayer<OpenStreetMapLayerSettings> {

  constructor(protected ctx: WidgetContext,
              protected inputSettings: DeepPartial<MapLayerSettings>) {
    super(ctx, inputSettings);
  }

  protected defaultSettings(): OpenStreetMapLayerSettings {
    return defaultOpenStreetMapLayerSettings;
  }

  protected createLayer(): Observable<L.Layer> {
    // Tanuvintech: the operator's tile server replaces tile.openstreetmap.org (docs/WIDGETS.md "Map tiles")
    return tvtEnabledLayer(this.ctx, this.settings.layerType,
      () => tvtTileLayer(this.ctx.http, this.settings.layerType));
  }

}

class TbCartoMapLayer extends TbMapLayer<CartoMapLayerSettings> {

  constructor(protected ctx: WidgetContext,
              protected inputSettings: DeepPartial<MapLayerSettings>) {
    super(ctx, inputSettings);
  }

  protected defaultSettings(): CartoMapLayerSettings {
    return defaultCartoMapLayerSettings;
  }

  protected createLayer(): Observable<L.Layer> {
    const create = () => of(L.tileLayer.provider(this.settings.layerType, {apikey: this.settings.apiKey || ''}) as L.Layer);
    return this.settings.apiKey ? create() : tvtEnabledLayer(this.ctx, this.settings.layerType, create);
  }

}

class TbGoogleMapLayer extends TbMapLayer<GoogleMapLayerSettings> {

  static loadedApiKeysGlobal: {[key: string]: boolean} = {};

  constructor(protected ctx: WidgetContext,
              protected inputSettings: DeepPartial<MapLayerSettings>) {
    super(ctx, inputSettings);
  }

  protected defaultSettings(): GoogleMapLayerSettings {
    return defaultGoogleMapLayerSettings;
  }

  protected createLayer(): Observable<L.Layer> {
    return tvtMapKey(this.ctx.http, 'google', this.settings.apiKey).pipe(
      switchMap((apiKey) => {
        if (!apiKey) {
          return tvtKeylessFallbackLayer(this.ctx, 'Google');
        }
        return this.loadGoogle(apiKey).pipe(
          map((loaded) => {
            if (loaded) {
              return (L.gridLayer as any).googleMutant({
                type: this.settings.layerType
              });
            } else {
              return null;
            }
          })
        );
      })
    );
  }

  private loadGoogle(apiKey: string): Observable<boolean> {
    if (TbGoogleMapLayer.loadedApiKeysGlobal[apiKey]) {
      return of(true);
    } else {
      const resourceService = this.ctx.$injector.get(ResourcesService);
      return resourceService.loadResource(`https://maps.googleapis.com/maps/api/js?key=${apiKey}&loading=async`).pipe(
        map(() => {
          TbGoogleMapLayer.loadedApiKeysGlobal[apiKey] = true;
          return true;
        }),
        catchError((e) => {
          TbGoogleMapLayer.loadedApiKeysGlobal[apiKey] = false;
          console.error(`Google map api load failed!`, e);
          return of(false);
        })
      );
    }
  }
}

class TbTencentMapLayer extends TbMapLayer<TencentMapLayerSettings> {

  constructor(protected ctx: WidgetContext,
              protected inputSettings: DeepPartial<MapLayerSettings>) {
    super(ctx, inputSettings);
  }

  protected defaultSettings(): TencentMapLayerSettings {
    return defaultTencentMapLayerSettings;
  }

  protected createLayer(): Observable<L.Layer> {
    const layer = L.TB.tileLayer.chinaProvider(this.settings.layerType, {
      attribution: '&copy;2024 Tencent - GS(2023)1171号'
    });
    return tvtEnabledLayer(this.ctx, 'Tencent.Normal', () => of(layer));
  }

}

class TbHereMapLayer extends TbMapLayer<HereMapLayerSettings> {

  constructor(protected ctx: WidgetContext,
              protected inputSettings: DeepPartial<MapLayerSettings>) {
    super(ctx, inputSettings);
  }

  protected defaultSettings(): HereMapLayerSettings {
    return defaultHereMapLayerSettings;
  }

  protected createLayer(): Observable<L.Layer> {
    return tvtMapKey(this.ctx.http, 'here', this.settings.apiKey).pipe(
      switchMap((apiKey): Observable<L.Layer> => apiKey
        ? of(L.tileLayer.provider(hereV3Provider(this.settings.layerType), {apiKey}))
        : tvtKeylessFallbackLayer(this.ctx, 'HERE'))
    );
  }

}

class TbCustomMapLayer extends TbMapLayer<CustomMapLayerSettings> {

  constructor(protected ctx: WidgetContext,
              protected inputSettings: DeepPartial<MapLayerSettings>) {
    super(ctx, inputSettings);
  }

  protected defaultSettings(): CustomMapLayerSettings {
    return defaultCustomMapLayerSettings;
  }

  protected createLayer(): Observable<L.Layer> {
    const layer = L.tileLayer(this.settings.tileUrl, this.settings.customAttribution ? {
      attribution: this.settings.customAttribution
    } : undefined);
    return of(layer);
  }

}
