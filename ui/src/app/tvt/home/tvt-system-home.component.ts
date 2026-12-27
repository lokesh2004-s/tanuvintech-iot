// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Home page of the system administrator (docs/HOME.md): how the server is doing, what is on it, the messages of
// the last 30 days, the newest tenants and which optional features are set up.
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, NgZone, OnDestroy, OnInit } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { EMPTY, forkJoin, fromEvent, merge, Observable, of, Subject, timer } from 'rxjs';
import { catchError, exhaustMap, filter, map, startWith, takeUntil, timeout } from 'rxjs/operators';
import { AdminService } from '@core/http/admin.service';
import { TenantService } from '@core/http/tenant.service';
import { defaultHttpOptionsFromConfig, RequestConfig } from '@core/http/http-utils';
import { TelemetryWebsocketService } from '@core/ws/telemetry-websocket.service';
import { AliasFilterType } from '@shared/models/alias.models';
import { EntityFilter } from '@shared/models/query/query.models';
import { AggregationType } from '@shared/models/time/time.models';
import { IntervalType } from '@shared/models/telemetry/telemetry.models';
import { EntityDataCmd, TelemetrySubscriber } from '@shared/models/telemetry/telemetry.models';
import { EntityType } from '@shared/models/entity-type.models';
import { PageLink } from '@shared/models/page/page-link';
import { Direction } from '@shared/models/page/sort-order';
import { TenantInfo } from '@shared/models/tenant.model';
import { errorSection, loadingSection, readySection, Section } from './tvt-home-core';
import { BUSY_PERCENT, DayBar, dayBars, dayStarts, Health, health, latest, linePoints, points } from './tvt-system-core';

const QUIET: RequestConfig = { ignoreLoading: true, ignoreErrors: true };
/** The server writes its CPU, memory and disk values once a minute. */
const REFRESH_MS = 30 * 1000;
const HOUR_MS = 60 * 60 * 1000;
/** No answer on the WebSocket within this time counts as a failed read. */
const ANSWER_MS = 15 * 1000;
const DAYS = 30;
const NEWEST = 5;

interface Gauge { label: string; value: number | null; busy: boolean; line: string; }
interface Server { health: Health; gauges: Gauge[]; readAt: number; }
interface Count { label: string; count: number; link?: string; }
interface Messages { bars: DayBar[]; total: number; }
interface Feature { label: string; on: boolean; }

const GAUGES = [
  { key: 'cpuUsage', label: 'tvt-system.cpu' },
  { key: 'memoryUsage', label: 'tvt-system.memory' },
  { key: 'discUsage', label: 'tvt-system.disk' }
];

const COUNTS: Array<{ type: EntityType; label: string; link?: string }> = [
  { type: EntityType.TENANT, label: 'tvt-system.tenants', link: '/tenants' },
  { type: EntityType.TENANT_PROFILE, label: 'tvt-system.tenant-profiles', link: '/tenantProfiles' },
  { type: EntityType.CUSTOMER, label: 'tvt-system.customers' },
  { type: EntityType.USER, label: 'tvt-system.users' },
  { type: EntityType.DEVICE, label: 'tvt-system.devices' },
  { type: EntityType.ASSET, label: 'tvt-system.assets' }
];

@Component({
  selector: 'tvt-system-home',
  templateUrl: './tvt-system-home.component.html',
  styleUrls: ['./tvt-home.component.scss', './tvt-system-home.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class TvtSystemHomeComponent implements OnInit, OnDestroy {

  server: Section<Server> = loadingSection();
  counts: Section<Count[]> = loadingSection();
  messages: Section<Messages> = loadingSection();
  tenants: Section<TenantInfo[]> = loadingSection();
  features: Section<Feature[]> = loadingSection();

  private destroy$ = new Subject<void>();

  constructor(private http: HttpClient,
              private cd: ChangeDetectorRef,
              private adminService: AdminService,
              private zone: NgZone,
              private telemetryService: TelemetryWebsocketService,
              private tenantService: TenantService) {
  }

  ngOnInit(): void {
    this.loadServer();
    this.loadCounts();
    this.loadMessages();
    this.loadTenants();
    this.loadFeatures();
    // Later reads skip the loading state; a failed one keeps what is on screen, whose time then stands still.
    merge(timer(REFRESH_MS, REFRESH_MS), fromEvent(document, 'visibilitychange')).pipe(
      filter(() => !document.hidden),
      exhaustMap(() => this.readServer().pipe(catchError(() => EMPTY))),
      takeUntil(this.destroy$)
    ).subscribe((server) => {
      this.server = readySection(server);
      this.cd.markForCheck();
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadServer(): void {
    this.show(this.readServer(), (s) => this.server = s);
  }

  loadCounts(): void {
    this.show(forkJoin(COUNTS.map(({ type, label, link }) =>
      this.http.post<number>('/api/entitiesQuery/count', { entityFilter: { type: 'entityType', entityType: type } },
        defaultHttpOptionsFromConfig(QUIET)).pipe(map((count) => ({ label, link, count }))))), (s) => this.counts = s);
  }

  loadMessages(): void {
    const starts = dayStarts(new Date(), DAYS);
    this.show(this.history(['transportMsgCountHourly'], starts[0], Date.now(), DAYS * 24 + 24).pipe(
      map((data) => dayBars(points(data?.transportMsgCountHourly), starts)),
      map((bars) => ({ bars, total: bars.reduce((sum, b) => sum + b.count, 0) }))
    ), (s) => this.messages = s);
  }

  loadTenants(): void {
    this.show(this.tenantService.getTenantInfos(
      new PageLink(NEWEST, 0, null, { property: 'createdTime', direction: Direction.DESC }), QUIET).pipe(
      map((page) => page.data)), (s) => this.tenants = s);
  }

  loadFeatures(): void {
    this.show(this.adminService.getFeaturesInfo(QUIET).pipe(map((f) => [
      { label: 'tvt-system.email', on: f.emailEnabled },
      { label: 'tvt-system.two-factor', on: f.twoFaEnabled }
    ])), (s) => this.features = s);
  }

  private readServer(): Observable<Server> {
    const to = Date.now();
    const from = to - HOUR_MS;
    return this.history(GAUGES.map((g) => g.key), from, to, 500).pipe(
      map((data) => {
        const gauges = GAUGES.map(({ key, label }) => {
          const series = points(data?.[key]);
          const value = latest(series);
          return { label, value, busy: value !== null && value >= BUSY_PERCENT, line: linePoints(series, from, to, 240, 36) };
        });
        return { health: health(gauges.map((g) => g.value)), gauges, readAt: to };
      })
    );
  }

  /**
   * The platform keeps its own load and message counts as time series of the system's API usage state. The REST telemetry
   * API refuses them to the system administrator; the WebSocket entity query is the way the platform offers them.
   */
  private history(keys: string[], startTs: number, endTs: number, limit: number): Observable<Record<string, any[]>> {
    return new Observable<Record<string, any[]>>((observer) => {
      const cmd = new EntityDataCmd();
      cmd.query = {
        entityFilter: { type: AliasFilterType.apiUsageState } as EntityFilter,
        pageLink: { page: 0, pageSize: 1 }, latestValues: []
      };
      cmd.historyCmd = {
        keys, startTs, endTs, limit, agg: AggregationType.NONE, interval: 0,
        intervalType: IntervalType.MILLISECONDS, timeZoneId: Intl.DateTimeFormat().resolvedOptions().timeZone
      };
      const subscriber = new TelemetrySubscriber(this.telemetryService, this.zone);
      subscriber.subscriptionCommands.push(cmd);
      const answer = subscriber.entityData$.subscribe((message) => {
        if (message.errorCode) {
          observer.error(new Error(message.errorMsg));
          return;
        }
        const row = [...(message.update ?? []), ...(message.data?.data ?? [])].find((r) => keys.some((k) => r.timeseries?.[k]));
        if (row) {
          observer.next(row.timeseries);
          observer.complete();
        }
      });
      subscriber.subscribe();
      return () => {
        answer.unsubscribe();
        subscriber.unsubscribe();
        subscriber.complete();
      };
    }).pipe(timeout(ANSWER_MS));
  }

  private show<T>(source: Observable<T>, set: (s: Section<T>) => void): void {
    source.pipe(
      map((data) => readySection(data)),
      catchError(() => of(errorSection<T>())),
      startWith(loadingSection<T>()),
      takeUntil(this.destroy$)
    ).subscribe((s) => {
      set(s);
      this.cd.markForCheck();
    });
  }
}
