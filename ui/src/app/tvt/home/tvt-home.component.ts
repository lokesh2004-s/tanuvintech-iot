// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Tanuvintech Home page, the "attention board" (docs/HOME.md). Shown at /home for tenant administrators and
// customer users when no home dashboard is configured. Own design; it replaced the card page of M8.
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
import { CustomerService } from '@core/http/customer.service';
import { UserSettingsService } from '@core/http/user-settings.service';
import { DeviceInfo, DeviceInfoQuery } from '@shared/models/device.models';
import { AlarmInfo, AlarmQueryV2, AlarmSearchStatus, AlarmSeverity, alarmSeverityTranslations } from '@shared/models/alarm.models';
import { CustomerId } from '@shared/models/id/customer-id';
import { RequestConfig } from '@core/http/http-utils';
import {
  boardMood, errorSection, loadingSection, Mood, QueueRow, rankQueue, readySection, reportingShare, Screen, screenList,
  Section, setupPath, severityLadder, SeverityLevel, Stage, Urgency
} from './tvt-home-core';

const QUIET: RequestConfig = { ignoreLoading: true, ignoreErrors: true };
/** How often the board is read again while the page is visible. */
const REFRESH_MS = 15 * 1000;
const QUEUE_ROWS = 8;
const SCREENS = 6;

interface Board {
  mood: Mood;
  /** Active alarms plus devices that send no data. */
  waiting: number;
  devices: number;
  reporting: number;
  share: number;
  ladder: SeverityLevel[];
  queue: QueueRow[];
  readAt: number;
}

@Component({
  selector: 'tvt-home',
  templateUrl: './tvt-home.component.html',
  styleUrls: ['./tvt-home.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class TvtHomeComponent implements OnInit, OnDestroy {

  private readonly authUser = getCurrentAuthUser(this.store);
  readonly isTenantAdmin = this.authUser.authority === Authority.TENANT_ADMIN;
  private readonly customerId = this.isTenantAdmin ? null : new CustomerId(this.authUser.customerId);

  board: Section<Board> = loadingSection();
  setup: Section<Stage[]> = loadingSection();
  screens: Section<Screen[]> = loadingSection();

  private destroy$ = new Subject<void>();

  constructor(private store: Store<AppState>,
              private cd: ChangeDetectorRef,
              private deviceService: DeviceService,
              private dashboardService: DashboardService,
              private alarmService: AlarmService,
              private alarmRulesService: AlarmRulesService,
              private customerService: CustomerService,
              private userSettingsService: UserSettingsService) {
  }

  ngOnInit(): void {
    this.loadBoard();
    this.loadScreens();
    if (this.isTenantAdmin) {
      this.loadSetup();
    }
    // Later reads skip the loading state; a failed one keeps what is on screen, whose time then stands still.
    merge(timer(REFRESH_MS, REFRESH_MS), fromEvent(document, 'visibilitychange')).pipe(
      filter(() => !document.hidden),
      exhaustMap(() => this.readBoard().pipe(catchError(() => EMPTY))),
      takeUntil(this.destroy$)
    ).subscribe((board) => {
      this.board = readySection(board);
      this.cd.markForCheck();
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadBoard(): void {
    this.show(this.readBoard(), (s) => this.board = s);
  }

  loadScreens(): void {
    this.show(this.userSettingsService.getUserDashboardsInfo(QUIET).pipe(
      map((d) => screenList(d.starred, d.last, SCREENS))), (s) => this.screens = s);
  }

  loadSetup(): void {
    const one = new PageLink(1);
    this.show(forkJoin({
      reportingDevices: this.devices(1, true).pipe(map(total)),
      dashboards: this.dashboardService.getTenantDashboards(one, QUIET).pipe(map(total)),
      alarmRules: this.alarmRulesService.getAlarmRules(one, {} as any, QUIET).pipe(map(total)),
      customers: this.customerService.getCustomers(one, QUIET).pipe(map(total))
    }).pipe(map(setupPath)), (s) => this.setup = s);
  }

  urgencyKey(urgency: string): string {
    return urgency === 'QUIET' ? 'tvt-home.quiet' : alarmSeverityTranslations.get(urgency as AlarmSeverity);
  }

  /** Reads the newest alarms of every severity, so that an old critical alarm is never pushed out by many warnings. */
  private readBoard(): Observable<Board> {
    const severities = Object.values(AlarmSeverity);
    return forkJoin({
      alarms: forkJoin(severities.map((s) => this.activeAlarms(s))),
      quiet: this.devices(QUEUE_ROWS, false),
      devices: this.devices(1).pipe(map(total))
    }).pipe(map(({ alarms, quiet, devices }) => {
      const counts = Object.fromEntries(severities.map((s, i) => [s, alarms[i].totalElements]));
      const waiting = alarms.reduce((sum, page) => sum + page.totalElements, 0) + quiet.totalElements;
      return {
        mood: boardMood(devices, waiting),
        waiting,
        devices,
        reporting: Math.max(0, devices - quiet.totalElements),
        share: reportingShare(devices, quiet.totalElements),
        ladder: severityLadder(counts),
        queue: rankQueue([...alarms.flatMap((page) => page.data.map(alarmRow)), ...quiet.data.map(quietRow)], QUEUE_ROWS),
        readAt: Date.now()
      };
    }));
  }

  private activeAlarms(severity: AlarmSeverity): Observable<PageData<AlarmInfo>> {
    const newest = new TimePageLink(QUEUE_ROWS, 0, null, { property: 'createdTime', direction: Direction.DESC });
    return this.alarmService.getAllAlarmsV2(new AlarmQueryV2(null, newest,
      { statusList: [AlarmSearchStatus.ACTIVE], severityList: [severity] } as any), QUIET);
  }

  private devices(pageSize: number, active?: boolean): Observable<PageData<DeviceInfo>> {
    const scope = this.customerId ? { customerId: this.customerId, active } : { active };
    return this.deviceService.getDeviceInfosByQuery(new DeviceInfoQuery(
      new PageLink(pageSize, 0, null, { property: 'name', direction: Direction.ASC }), scope), QUIET);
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

const total = (page: PageData<any>): number => page.totalElements;

const alarmRow = (a: AlarmInfo): QueueRow => ({
  id: a.id.id, urgency: a.severity as Urgency, what: a.type, where: a.originatorLabel || a.originatorName || '',
  since: a.createdTime, link: '/alarms/alarms'
});

const quietRow = (d: DeviceInfo): QueueRow => ({
  id: d.id.id, urgency: 'QUIET', what: null, where: d.label || d.name, since: null, link: '/entities/devices/' + d.id.id
});
