// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Pure locale logic for the language switch (M8). No Angular imports here, so it can be
// unit-tested with `node --test` (Node strips the TypeScript types). Only erasable
// TypeScript syntax is allowed in this file for that reason.

/** The Tamil UI language, as stored in user.additionalInfo.lang and in the locale file name. */
export const TVT_TAMIL_LANG = 'ta_IN';

/** Angular locale used when the UI language has no registered Angular locale data (CE behaviour). */
export const TVT_DEFAULT_ANGULAR_LOCALE = 'en-US';

function langPrefix(lang: string | null | undefined): string {
  return (lang || '').trim().replace('-', '_').split('_')[0].toLowerCase();
}

/** True when the UI language is Tamil (ta, ta_IN or ta-IN). */
export function isTamil(lang: string | null | undefined): boolean {
  return langPrefix(lang) === 'ta';
}

/**
 * Angular locale id for a UI language. Only Tamil has Angular locale data registered
 * (see tvt-locale.ts); every other language keeps CE's en-US formatting so that
 * Angular never throws "Missing locale data".
 */
export function angularLocaleFor(lang: string | null | undefined): string {
  return isTamil(lang) ? 'ta' : TVT_DEFAULT_ANGULAR_LOCALE;
}

/** moment locale for a UI language: 'ta' for Tamil, else the CE value (moment falls back to 'en'). */
export function momentLocaleFor(lang: string | null | undefined): string {
  return isTamil(lang) ? 'ta' : (lang || 'en');
}

/** The value Angular's LOCALE_ID resolves to; changed by setTvtLang(). */
let currentLang: string = '';

export function setTvtLang(lang: string | null | undefined): void {
  currentLang = lang || '';
}

export function getTvtLang(): string {
  return currentLang;
}

/**
 * A LOCALE_ID that follows the current UI language. Angular reads LOCALE_ID once at
 * injection time, so a String object whose string value is computed on each use lets
 * DatePipe, DecimalPipe and formatDate() pick up a language change without a reload.
 * Angular normalises the id with toLowerCase(), and property lookups go through
 * toString(), so both are overridden.
 */
export class TvtDynamicLocaleId extends String {
  toString(): string {
    return angularLocaleFor(currentLang);
  }

  valueOf(): string {
    return this.toString();
  }

  toLowerCase(): string {
    return this.toString().toLowerCase();
  }
}
