// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech: declares the Tanuvintech Home pages.
import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';

import { HomeLinksRoutingModule } from './home-links-routing.module';
import { HomeLinksComponent } from './home-links.component';
import { SharedModule } from '@app/shared/shared.module';
import { HomeComponentsModule } from '@home/components/home-components.module';
import { TvtHomeComponent } from '@app/tvt/home/tvt-home.component';
import { TvtSystemHomeComponent } from '@app/tvt/home/tvt-system-home.component';

@NgModule({
  declarations:
    [
      HomeLinksComponent,
      TvtHomeComponent,
      TvtSystemHomeComponent
    ],
  imports: [
    CommonModule,
    SharedModule,
    HomeComponentsModule,
    HomeLinksRoutingModule
  ]
})
export class HomeLinksModule { }
