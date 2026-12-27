// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import { ChangeDetectionStrategy, Component, ElementRef, HostListener, Input } from '@angular/core';
import { NavigationStart, NavigationEnd, Router } from '@angular/router';
import { MenuService } from '@core/services/menu.service';
import { TVT_BRAND } from '@app/tvt/brand';
import { BehaviorSubject, combineLatest } from 'rxjs';
import { filter, map, shareReplay, startWith, tap } from 'rxjs/operators';
import { activeIn, navAreas } from './tvt-nav-core';

/** Main menu: a bar on top with a drop-down per area; `stacked` lists everything in one column for the phone drawer. */
@Component({
    selector: 'tvt-nav',
    templateUrl: './tvt-nav.component.html',
    styleUrls: ['./tvt-nav.component.scss'],
    changeDetection: ChangeDetectionStrategy.OnPush,
    standalone: false
})
export class TvtNavComponent {

  @Input() stacked = false;

  readonly brand = TVT_BRAND;

  private readonly open$ = new BehaviorSubject<string | null>(null);
  private readonly url$ = this.router.events.pipe(
    tap(event => { if (event instanceof NavigationStart) { this.close(); } }),
    filter(event => event instanceof NavigationEnd),
    map(() => this.router.url),
    startWith(this.router.url)
  );

  readonly view$ = combineLatest([this.menuService.menuSections().pipe(map(sections => navAreas(sections))), this.url$, this.open$]).pipe(
    map(([areas, url, openId]) => {
      const active = activeIn(areas, url);
      return { areas, openId, areaId: active.area, pageId: active.page?.id };
    }),
    shareReplay({ bufferSize: 1, refCount: true })
  );

  constructor(private menuService: MenuService,
              private router: Router,
              private element: ElementRef<HTMLElement>) {
  }

  toggle(area: string, open: boolean) {
    this.open$.next(open ? null : area);
  }

  @HostListener('document:keydown.escape')
  close() {
    if (this.open$.value) {
      this.open$.next(null);
    }
  }

  @HostListener('document:click', ['$event'])
  clickAnywhere(event: MouseEvent) {
    const target = event.target as HTMLElement;
    // A click outside closes the drop-down; so does a click on a page, also on the one that is open already
    if (!this.element.nativeElement.contains(target) || target.closest('a')) {
      this.close();
    }
  }
}
