// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Unit tests for the language switch logic (M8). Run: node --test ui/src/app/tvt/i18n/
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import {
  TVT_TAMIL_LANG, isTamil, angularLocaleFor, momentLocaleFor,
  setTvtLang, getTvtLang, TvtDynamicLocaleId
} from './tvt-locale-core.ts';

const localeDir = new URL('../../../assets/locale/', import.meta.url);

test('Tamil is detected in every spelling the UI and browsers use', () => {
  for (const l of ['ta_IN', 'ta-IN', 'ta', 'TA_in', ' ta_IN ']) assert.equal(isTamil(l), true, l);
  for (const l of ['en_US', 'tr_TR', 'te_IN', '', null, undefined]) assert.equal(isTamil(l), false, String(l));
});

test('Angular locale: ta for Tamil, en-US for every other language (CE behaviour)', () => {
  assert.equal(angularLocaleFor('ta_IN'), 'ta');
  assert.equal(angularLocaleFor('en_US'), 'en-US');
  assert.equal(angularLocaleFor('de_DE'), 'en-US');
  assert.equal(angularLocaleFor(undefined), 'en-US');
});

test('moment locale: ta for Tamil, CE value otherwise', () => {
  assert.equal(momentLocaleFor('ta_IN'), 'ta');
  assert.equal(momentLocaleFor('en_US'), 'en_US');
  assert.equal(momentLocaleFor(''), 'en');
});

test('the dynamic LOCALE_ID follows the current language without being re-created', () => {
  const id = new TvtDynamicLocaleId();
  setTvtLang('en_US');
  assert.equal(String(id), 'en-US');
  assert.equal(id.toLowerCase(), 'en-us');
  assert.equal(`${id}`, 'en-US');
  setTvtLang(TVT_TAMIL_LANG);
  assert.equal(getTvtLang(), 'ta_IN');
  assert.equal(String(id), 'ta');
  assert.equal(id.toLowerCase().replace(/_/g, '-'), 'ta');
  const table = { ta: 'tamil data', 'en-US': 'english data' };
  assert.equal(table[id], 'tamil data', 'property lookup uses toString()');
  setTvtLang(null);
  assert.equal(String(id), 'en-US');
});

test('ta_IN is a supported language: its locale file exists and en_US labels it in Tamil', () => {
  const files = readdirSync(localeDir);
  assert.ok(files.includes('locale.constant-ta_IN.json'));
  const en = JSON.parse(readFileSync(new URL('locale.constant-en_US.json', localeDir), 'utf8'));
  assert.equal(en.language.locales.ta_IN, 'தமிழ் (இந்தியா)');
  const ta = JSON.parse(readFileSync(new URL('locale.constant-ta_IN.json', localeDir), 'utf8'));
  assert.equal(ta.language.locales.ta_IN, 'தமிழ் (இந்தியா)');
  assert.equal(ta.language.language, 'மொழி');
});
