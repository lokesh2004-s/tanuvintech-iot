// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Angular and moment glue for the Tamil locale (M8): dates and numbers follow the UI language.
import { LOCALE_ID, Provider } from '@angular/core';
import { registerLocaleData } from '@angular/common';
import localeTa from '@angular/common/locales/ta';
import _moment from 'moment';
import 'moment/locale/ta';
import { momentLocaleFor, setTvtLang, TvtDynamicLocaleId } from './tvt-locale-core';

// Angular locale data for Tamil: Indian digit grouping (1,23,456), Tamil month and day names.
registerLocaleData(localeTa, 'ta');

// moment's Tamil locale converts digits to Tamil numerals (௧௨௩). Tamil UIs use Western digits,
// so keep them; defineLocale/updateLocale also switch the global locale, so switch back to en.
_moment.updateLocale('ta', {
  preparse: (s: string) => s,
  postformat: (s: string) => s
} as any);
_moment.locale('en');

const tvtLocaleId = new TvtDynamicLocaleId();

/** Provide in the root module: LOCALE_ID follows the current UI language. */
export const TVT_LOCALE_PROVIDERS: Provider[] = [
  { provide: LOCALE_ID, useValue: tvtLocaleId }
];

/** Called by updateUserLang() whenever the UI language changes. */
export function applyTvtLocale(lang: string): void {
  setTvtLang(lang);
  _moment.locale(momentLocaleFor(lang));
}
