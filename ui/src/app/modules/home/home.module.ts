// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: <tvt-nav> replaces the side-menu components.
import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';

import { HomeRoutingModule } from './home-routing.module';
import { HomeComponent } from './home.component';
import { SharedModule } from '@app/shared/shared.module';
import { TvtNavComponent } from '@app/tvt/nav/tvt-nav.component';
import { GithubBadgeComponent } from '@home/components/github-badge/github-badge.component';
import { NotificationBellComponent } from '@home/components/notification/notification-bell.component';
import { ShowNotificationPopoverComponent } from '@home/components/notification/show-notification-popover.component';

@NgModule({
  declarations:
    [
      HomeComponent,
      TvtNavComponent,
      GithubBadgeComponent,
      NotificationBellComponent,
      ShowNotificationPopoverComponent
    ],
  imports: [
    CommonModule,
    SharedModule,
    HomeRoutingModule
  ]
})
export class HomeModule { }
