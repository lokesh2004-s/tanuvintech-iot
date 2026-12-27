// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech: showTvtHome and showSystemHome select the Tanuvintech Home pages (docs/HOME.md).
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, OnInit } from '@angular/core';
import { MenuService } from '@core/services/menu.service';
import { BreakpointObserver, BreakpointState } from '@angular/cdk/layout';
import { MediaBreakpoints } from '@shared/models/constants';
import { HomeSection } from '@core/services/menu.models';
import { ActivatedRoute } from '@angular/router';
import { HomeDashboard } from '@shared/models/dashboard.models';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { Authority } from '@shared/models/authority.enum';

@Component({
    selector: 'tb-home-links',
    templateUrl: './home-links.component.html',
    styleUrls: ['./home-links.component.scss'],
    changeDetection: ChangeDetectionStrategy.OnPush,
    standalone: false
})
export class HomeLinksComponent implements OnInit {

  homeSections$ = this.menuService.homeSections();

  cols = 2;

  homeDashboard: HomeDashboard = this.route.snapshot.data.homeDashboard;

  showTvtHome = [Authority.TENANT_ADMIN, Authority.CUSTOMER_USER].includes(getCurrentAuthUser(this.store)?.authority);

  showSystemHome = getCurrentAuthUser(this.store)?.authority === Authority.SYS_ADMIN;

  constructor(private menuService: MenuService,
              public breakpointObserver: BreakpointObserver,
              private cd: ChangeDetectorRef,
              private route: ActivatedRoute,
              private store: Store<AppState>) {
  }

  ngOnInit() {
    if (!this.homeDashboard && !this.showTvtHome && !this.showSystemHome) {
      this.updateColumnCount();
      this.breakpointObserver
        .observe([MediaBreakpoints.lg, MediaBreakpoints['gt-lg']])
        .subscribe((state: BreakpointState) => this.updateColumnCount());
    }
  }

  private updateColumnCount() {
    this.cols = 2;
    if (this.breakpointObserver.isMatched(MediaBreakpoints.lg)) {
      this.cols = 3;
    }
    if (this.breakpointObserver.isMatched(MediaBreakpoints['gt-lg'])) {
      this.cols = 4;
    }
    this.cd.detectChanges();
  }

  sectionColspan(section: HomeSection): number {
    if (this.breakpointObserver.isMatched(MediaBreakpoints['gt-sm'])) {
      let colspan = this.cols;
      if (section && section.places && section.places.length <= colspan) {
        colspan = section.places.length;
      }
      return colspan;
    } else {
      return 2;
    }
  }
}
