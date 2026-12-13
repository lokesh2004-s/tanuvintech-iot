// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Tanuvintech Home page (M8). Shown at /home for tenant administrators and customer users when no
// home dashboard is configured. Cards follow the observed layout (docs/discovery/NAVIGATION.md, N1);
// AI prompt, IoT Hub, Mobile app, billing/Upgrade and Customize Home are not built (LEDGER tvt_m8_home_skipped).
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, OnDestroy, OnInit } from '@angular/core';
import { Store } from '@ngrx/store';
import { EMPTY, forkJoin, fromEvent, merge, Observable, of, Subject, timer } from 'rxjs';
import { catchError, exhaustMap, filter, map, startWith, takeUntil } from 'rxjs/operators';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { Authority } from '@shared/models/authority.enum';
import { PageLink, TimePageLink } from '@shared/models/page/page-link';
import { Direction } from '@shared/models/page/sort-order';
import { PageData } from '@shared/models/page/page-data';
import { DeviceService } from '@core/http/device.service';
import { DashboardService } from '@core/http/dashboard.service';
import { AlarmService } from '@core/http/alarm.service';
import { AlarmRulesService } from '@core/http/alarm-rules.service';
import { NotificationService } from '@core/http/notification.service';
import { AssetService } from '@core/http/asset.service';
import { CustomerService } from '@core/http/customer.service';
import { UserService } from '@core/http/user.service';
import { AuditLogService } from '@core/http/audit-log.service';
import { UserSettingsService } from '@core/http/user-settings.service';
import { DeviceInfo, DeviceInfoQuery } from '@shared/models/device.models';
import { AlarmInfo, AlarmQueryV2, AlarmSearchStatus, AlarmSeverity, alarmSeverityTranslations } from '@shared/models/alarm.models';
import { Notification } from '@shared/models/notification.models';
import { AuditLog, actionTypeTranslations } from '@shared/models/audit-log.models';
import { UserDashboardsInfo } from '@shared/models/user-settings.models';
import { CustomerId } from '@shared/models/id/customer-id';
import { RequestConfig } from '@core/http/http-utils';
import {
  CardState, displayName, doneCount, errorState, gettingStartedSteps, GettingStartedStep, gettingStartedStorageKey,
  GettingStartedStepId, greetingKey, loadingState, parseMarked, readyState, toggleMarked
} from './tvt-home-core';

const QUIET: RequestConfig = { ignoreLoading: true, ignoreErrors: true };
const DAY = 24 * 60 * 60 * 1000;
/** How often the alarm and inactive-device numbers are read again while the page is visible. */
const LIVE_REFRESH_MS = 10 * 1000;

interface Summary { activeAlarms: number; inactiveDevices: number; }
interface AlarmsCard { alarmRules: number; alarms: AlarmInfo[]; total: number; }
interface DevicesCard { total: number; active: number; inactive: number; rows: DeviceInfo[]; }
interface UsageCard { devices: number; assets: number; users: number; dashboards: number; customers: number; }
interface QuickLink { name: string; icon: string; link: string; external?: boolean; }

@Component({
  selector: 'tvt-home',
  templateUrl: './tvt-home.component.html',
  styleUrls: ['./tvt-home.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class TvtHomeComponent implements OnInit, OnDestroy {

  readonly authUser = getCurrentAuthUser(this.store);
  readonly isTenantAdmin = this.authUser.authority === Authority.TENANT_ADMIN;
  readonly customerId = this.isTenantAdmin ? null : new CustomerId(this.authUser.customerId);

  readonly today = Date.now();
  readonly greeting = greetingKey(new Date().getHours());
  readonly name = displayName(this.authUser.firstName, this.authUser.sub);
  readonly severityTranslations = alarmSeverityTranslations;
  readonly actionTranslations = actionTypeTranslations;

  summary: CardState<Summary> = loadingState();
  alarms: CardState<AlarmsCard> = loadingState();
  dashboards: CardState<UserDashboardsInfo> = loadingState();
  dashboardCount: number | null = null;
  dashboardsView: 'last' | 'starred' = 'last';
  devices: CardState<DevicesCard> = loadingState();
  deviceFilter: 'all' | 'active' | 'inactive' = 'all';
  activity: CardState<AuditLog[]> = loadingState();
  notifications: CardState<PageData<Notification>> = loadingState();
  usage: CardState<UsageCard> = loadingState();
  steps: CardState<GettingStartedStep[]> = loadingState();

  readonly deviceColumns = ['name', 'deviceProfileName', 'active', 'createdTime'];
  readonly quickLinks: QuickLink[] = this.isTenantAdmin ? [
    { name: 'tvt-home.link-assets', icon: 'domain', link: '/entities/assets' },
    { name: 'tvt-home.link-device-profiles', icon: 'mdi:alpha-d-box', link: '/profiles/deviceProfiles' },
    { name: 'tvt-home.link-rule-chains', icon: 'settings_ethernet', link: '/ruleChains' },
    { name: 'tvt-home.link-gateways', icon: 'lan', link: '/entities/gateways' },
    { name: 'tvt-home.link-customers', icon: 'supervisor_account', link: '/customers' },
    { name: 'tvt-home.link-docs', icon: 'menu_book', link: '/docs/', external: true }
  ] : [
    { name: 'tvt-home.link-assets', icon: 'domain', link: '/entities/assets' },
    { name: 'tvt-home.link-devices', icon: 'devices_other', link: '/entities/devices' },
    { name: 'tvt-home.link-dashboards', icon: 'dashboards', link: '/dashboards' },
    { name: 'tvt-home.link-docs', icon: 'menu_book', link: '/docs/', external: true }
  ];

  private marked: string[] = [];
  private facts$ = new Subject<void>();
  private destroy$ = new Subject<void>();

  constructor(private store: Store<AppState>,
              private cd: ChangeDetectorRef,
              private deviceService: DeviceService,
              private dashboardService: DashboardService,
              private alarmService: AlarmService,
              private alarmRulesService: AlarmRulesService,
              private notificationService: NotificationService,
              private assetService: AssetService,
              private customerService: CustomerService,
              private userService: UserService,
              private auditLogService: AuditLogService,
              private userSettingsService: UserSettingsService) {
  }

  ngOnInit(): void {
    this.marked = parseMarked(localStorage.getItem(gettingStartedStorageKey(this.authUser.userId)));
    this.loadAll();
    this.keepLive();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadAll(): void {
    this.loadSummary();
    this.loadAlarms();
    this.loadDashboards();
    this.loadDevices();
    this.loadNotifications();
    if (this.isTenantAdmin) {
      this.loadActivity();
      this.loadUsage();
      this.loadSteps();
    }
  }

  // ---- data -------------------------------------------------------------------------------

  private count(obs: Observable<PageData<any>>): Observable<number> {
    return obs.pipe(map((p) => p.totalElements));
  }

  private deviceCount(active?: boolean): Observable<number> {
    const filter = this.customerId ? { customerId: this.customerId, active } : { active };
    return this.count(this.deviceService.getDeviceInfosByQuery(new DeviceInfoQuery(new PageLink(1), filter), QUIET));
  }

  private activeAlarmCount(): Observable<number> {
    const query = new AlarmQueryV2(null, new TimePageLink(1), { statusList: [AlarmSearchStatus.ACTIVE] } as any);
    return this.count(this.alarmService.getAllAlarmsV2(query, QUIET));
  }

  private dashboardTotal(): Observable<number> {
    return this.count(this.customerId
      ? this.dashboardService.getCustomerDashboards(this.customerId.id, new PageLink(1), QUIET)
      : this.dashboardService.getTenantDashboards(new PageLink(1), QUIET));
  }

  private bind<T>(source: Observable<T>, set: (s: CardState<T>) => void): void {
    source.pipe(
      map((data) => readyState(data)),
      catchError(() => of(errorState<T>())),
      startWith(loadingState<T>()),
      takeUntil(this.destroy$)
    ).subscribe((s) => {
      set(s);
      this.cd.markForCheck();
    });
  }

  /** Reads the header numbers and the alarms card again, without the loading state; a failed read keeps the old values. */
  private keepLive(): void {
    merge(timer(LIVE_REFRESH_MS, LIVE_REFRESH_MS), fromEvent(document, 'visibilitychange')).pipe(
      filter(() => !document.hidden),
      exhaustMap(() => forkJoin({ summary: this.summaryData(), alarms: this.alarmsData() }).pipe(catchError(() => EMPTY))),
      takeUntil(this.destroy$)
    ).subscribe(({ summary, alarms }) => {
      this.summary = readyState(summary);
      this.alarms = readyState(alarms);
      this.cd.markForCheck();
    });
  }

  private summaryData(): Observable<Summary> {
    return forkJoin({ activeAlarms: this.activeAlarmCount(), inactiveDevices: this.deviceCount(false) });
  }

  loadSummary(): void {
    this.bind(this.summaryData(), (s) => this.summary = s);
  }

  private alarmsData(): Observable<AlarmsCard> {
    const query = new AlarmQueryV2(null,
      new TimePageLink(5, 0, null, { property: 'createdTime', direction: Direction.DESC }),
      { statusList: [AlarmSearchStatus.ACTIVE] } as any);
    const alarmRules$ = this.isTenantAdmin
      ? this.count(this.alarmRulesService.getAlarmRules(new PageLink(1), {} as any, QUIET))
      : of(-1);
    return forkJoin({ alarmRules: alarmRules$, page: this.alarmService.getAllAlarmsV2(query, QUIET) }).pipe(
      map(({ alarmRules, page }) => ({ alarmRules, alarms: page.data, total: page.totalElements })));
  }

  loadAlarms(): void {
    this.bind(this.alarmsData(), (s) => this.alarms = s);
  }

  loadDashboards(): void {
    this.bind(this.userSettingsService.getUserDashboardsInfo(QUIET), (s) => this.dashboards = s);
    this.dashboardTotal().pipe(catchError(() => of(null)), takeUntil(this.destroy$)).subscribe((c) => {
      this.dashboardCount = c;
      this.cd.markForCheck();
    });
  }

  loadDevices(): void {
    const active = this.deviceFilter === 'all' ? undefined : this.deviceFilter === 'active';
    const filter = this.customerId ? { customerId: this.customerId, active } : { active };
    const rows$ = this.deviceService.getDeviceInfosByQuery(
      new DeviceInfoQuery(new PageLink(5, 0, null, { property: 'createdTime', direction: Direction.DESC }), filter), QUIET);
    this.bind(forkJoin({ total: this.deviceCount(), active: this.deviceCount(true), inactive: this.deviceCount(false), page: rows$ }).pipe(
      map(({ total, active: a, inactive, page }) => ({ total, active: a, inactive, rows: page.data }))
    ), (s) => this.devices = s);
  }

  setDeviceFilter(filter: 'all' | 'active' | 'inactive'): void {
    this.deviceFilter = this.deviceFilter === filter ? 'all' : filter;
    this.loadDevices();
  }

  loadActivity(): void {
    const now = Date.now();
    const pageLink = new TimePageLink(5, 0, null, { property: 'createdTime', direction: Direction.DESC }, now - 30 * DAY, now);
    this.bind(this.auditLogService.getAuditLogs(pageLink, QUIET).pipe(map((p) => p.data)), (s) => this.activity = s);
  }

  loadNotifications(): void {
    this.bind(this.notificationService.getNotifications(
      new PageLink(5, 0, null, { property: 'createdTime', direction: Direction.DESC }), true, QUIET), (s) => this.notifications = s);
  }

  markAllRead(): void {
    this.notificationService.markAllNotificationsAsRead(QUIET).subscribe(() => this.loadNotifications());
  }

  markRead(n: Notification): void {
    this.notificationService.markNotificationAsRead(n.id.id, QUIET).subscribe(() => this.loadNotifications());
  }

  loadUsage(): void {
    this.bind(forkJoin({
      devices: this.deviceCount(),
      assets: this.count(this.assetService.getTenantAssetInfos(new PageLink(1), '', QUIET)),
      users: this.count(this.userService.getUsers(new PageLink(1), QUIET)),
      dashboards: this.dashboardTotal(),
      customers: this.count(this.customerService.getCustomers(new PageLink(1), QUIET))
    }), (s) => this.usage = s);
  }

  loadSteps(): void {
    const alarmTotal = this.count(this.alarmService.getAllAlarmsV2(new AlarmQueryV2(null, new TimePageLink(1), {} as any), QUIET));
    this.bind(forkJoin({
      devices: this.deviceCount(),
      activeDevices: this.deviceCount(true),
      dashboards: this.dashboardTotal(),
      alarmRules: this.count(this.alarmRulesService.getAlarmRules(new PageLink(1), {} as any, QUIET)),
      alarms: alarmTotal,
      customers: this.count(this.customerService.getCustomers(new PageLink(1), QUIET))
    }).pipe(map((facts) => gettingStartedSteps(facts, this.marked))), (s) => this.steps = s);
  }

  toggleStep(id: GettingStartedStepId): void {
    this.marked = toggleMarked(this.marked, id);
    localStorage.setItem(gettingStartedStorageKey(this.authUser.userId), JSON.stringify(this.marked));
    if (this.steps.status === 'ready') {
      this.steps = readyState(this.steps.data.map((s) => s.id === id
        ? { ...s, marked: !s.marked, done: s.detected || !s.marked } : s));
      this.cd.markForCheck();
    }
  }

  stepsDone(steps: GettingStartedStep[]): number {
    return doneCount(steps);
  }

  severityKey(severity: AlarmSeverity): string {
    return this.severityTranslations.get(severity);
  }

  dashboardUrl(id: string): string {
    return `/dashboards/${id}`;
  }
}
