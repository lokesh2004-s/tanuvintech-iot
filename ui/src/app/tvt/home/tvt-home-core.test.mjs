// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Unit tests for the Home page logic (M8). Run: node --test ui/src/app/tvt/home/tvt-home-core.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  greetingKey, displayName, gettingStartedSteps, doneCount, parseMarked, toggleMarked,
  gettingStartedStorageKey, loadingState, readyState, errorState
} from './tvt-home-core.ts';

const none = { devices: 0, activeDevices: 0, dashboards: 0, alarmRules: 0, alarms: 0, customers: 0 };

test('greeting follows the hour of day', () => {
  assert.equal(greetingKey(5), 'tvt-home.greeting-morning');
  assert.equal(greetingKey(11), 'tvt-home.greeting-morning');
  assert.equal(greetingKey(12), 'tvt-home.greeting-afternoon');
  assert.equal(greetingKey(16), 'tvt-home.greeting-afternoon');
  assert.equal(greetingKey(17), 'tvt-home.greeting-evening');
  assert.equal(greetingKey(2), 'tvt-home.greeting-evening');
});

test('display name: first name, else the e-mail local part', () => {
  assert.equal(displayName('Meena', 'm@x.in'), 'Meena');
  assert.equal(displayName('  ', 'tenant.admin@demo.local'), 'tenant.admin');
  assert.equal(displayName(null, null), '');
});

test('card states', () => {
  assert.deepEqual(loadingState(), { status: 'loading' });
  assert.deepEqual(readyState(3), { status: 'ready', data: 3 });
  assert.deepEqual(errorState(), { status: 'error' });
});

test('get started: a new tenant has nothing done; data marks steps done', () => {
  const empty = gettingStartedSteps(none, []);
  assert.deepEqual(empty.map((s) => s.id), ['device', 'telemetry', 'dashboard', 'alarm-rule', 'alarm', 'customer']);
  assert.equal(doneCount(empty), 0);
  const some = gettingStartedSteps({ ...none, devices: 2, activeDevices: 1, dashboards: 1 }, []);
  assert.deepEqual(some.filter((s) => s.done).map((s) => s.id), ['device', 'telemetry', 'dashboard']);
  assert.ok(some.every((s) => s.link.startsWith('/')));
});

test('get started: the user can mark a step done and undo it', () => {
  let marked = toggleMarked([], 'customer');
  assert.deepEqual(marked, ['customer']);
  const steps = gettingStartedSteps(none, marked);
  assert.equal(steps.find((s) => s.id === 'customer').done, true);
  assert.equal(steps.find((s) => s.id === 'customer').detected, false);
  marked = toggleMarked(marked, 'customer');
  assert.deepEqual(marked, []);
});

test('marked steps survive storage; junk is ignored', () => {
  assert.deepEqual(parseMarked(JSON.stringify(['device', 'nope', 3])), ['device']);
  assert.deepEqual(parseMarked('{bad'), []);
  assert.deepEqual(parseMarked(null), []);
  assert.equal(gettingStartedStorageKey('u1'), 'tvt.home.gettingStarted.u1');
});

test('every tvt-home key used by the template exists in en_US and ta_IN', () => {
  const html = readFileSync(new URL('./tvt-home.component.html', import.meta.url), 'utf8')
    + readFileSync(new URL('./tvt-home.component.ts', import.meta.url), 'utf8')
    + readFileSync(new URL('./tvt-home-core.ts', import.meta.url), 'utf8');
  const keys = new Set([...html.matchAll(/'tvt-home\.([a-z0-9-]+)'/g)].map((m) => m[1]));
  for (const id of ['device', 'telemetry', 'dashboard', 'alarm-rule', 'alarm', 'customer']) {
    keys.add(`step-${id}`); keys.add(`step-${id}-text`);
  }
  keys.delete('step-');
  const dir = new URL('../../../assets/locale/', import.meta.url);
  for (const lang of ['en_US', 'ta_IN']) {
    const j = JSON.parse(readFileSync(new URL(`locale.constant-${lang}.json`, dir), 'utf8'));
    for (const k of keys) assert.ok(j['tvt-home'][k], `${lang} tvt-home.${k}`);
  }
});
