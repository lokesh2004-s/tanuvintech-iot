// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Unit tests for the Home page logic. Run: node --test ui/src/app/tvt/home/tvt-home-core.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  boardMood, errorSection, loadingSection, rankQueue, readySection, reportingShare, screenList, setupPath, severityLadder
} from './tvt-home-core.ts';

const row = (id, urgency, since = null, where = id) => ({ id, urgency, since, where, what: null, link: '/' });

test('section states', () => {
  assert.deepEqual(loadingSection(), { status: 'loading' });
  assert.deepEqual(readySection(3), { status: 'ready', data: 3 });
  assert.deepEqual(errorSection(), { status: 'error' });
});

test('queue: urgency first, then newest, then name; the limit keeps the most urgent', () => {
  const rows = [row('w', 'WARNING', 900), row('q2', 'QUIET', null, 'pump 2'), row('old', 'CRITICAL', 100),
    row('new', 'CRITICAL', 200), row('q1', 'QUIET', null, 'pump 1'), row('maj', 'MAJOR', 50), row('min', 'MINOR', 999)];
  assert.deepEqual(rankQueue(rows, 10).map((r) => r.id), ['new', 'old', 'maj', 'q1', 'q2', 'min', 'w']);
  assert.deepEqual(rankQueue(rows, 2).map((r) => r.id), ['new', 'old']);
  assert.equal(rows[0].id, 'w', 'the input is not reordered');
  assert.deepEqual(rankQueue([], 5), []);
});

test('severity ladder: bars relative to the largest level, small ones still visible', () => {
  const l = severityLadder({ CRITICAL: 1, WARNING: 200 });
  assert.deepEqual(l.map((s) => s.severity), ['CRITICAL', 'MAJOR', 'MINOR', 'WARNING', 'INDETERMINATE']);
  assert.deepEqual(l.map((s) => s.share), [6, 0, 0, 100, 0]);
  assert.ok(severityLadder({}).every((s) => s.count === 0 && s.share === 0));
});

test('reporting share never rounds to a false 0 or 100', () => {
  assert.equal(reportingShare(0, 0), 0);
  assert.equal(reportingShare(4, 1), 75);
  assert.equal(reportingShare(1000, 1), 99);
  assert.equal(reportingShare(1000, 999), 1);
  assert.equal(reportingShare(10, 0), 100);
  assert.equal(reportingShare(10, 10), 0);
  assert.equal(reportingShare(3, 5), 0);
});

test('mood', () => {
  assert.equal(boardMood(0, 0), 'new');
  assert.equal(boardMood(5, 0), 'clear');
  assert.equal(boardMood(5, 2), 'attention');
  assert.equal(boardMood(0, 1), 'attention');
});

test('setup path: the first unfinished stage is next; the path goes away when all are done', () => {
  const none = { reportingDevices: 0, dashboards: 0, alarmRules: 0, customers: 0 };
  assert.deepEqual(setupPath(none).map((s) => s.state), ['next', 'later', 'later', 'later']);
  assert.deepEqual(setupPath({ ...none, reportingDevices: 1, alarmRules: 2 }).map((s) => s.state), ['done', 'next', 'done', 'later']);
  assert.deepEqual(setupPath({ reportingDevices: 1, dashboards: 1, alarmRules: 1, customers: 1 }), []);
});

test('screens: starred first, no duplicates, limited; null lists are fine', () => {
  const a = { id: 'a', title: 'A' }, b = { id: 'b', title: 'B' }, c = { id: 'c', title: 'C' };
  assert.deepEqual(screenList([b], [a, b, c], 2), [{ ...b, pinned: true }, { ...a, pinned: false }]);
  assert.deepEqual(screenList(null, undefined, 3), []);
});

test('en_US and ta_IN hold exactly the tvt-home keys the page uses', () => {
  const src = ['tvt-home.component.html', 'tvt-home.component.ts']
    .map((f) => readFileSync(new URL('./' + f, import.meta.url), 'utf8')).join('\n');
  const keys = new Set([...src.matchAll(/'tvt-home\.([a-z0-9-]+[a-z0-9])'/g)].map((m) => m[1]));
  for (const id of ['connect', 'show', 'guard', 'share']) {
    keys.add(`stage-${id}`); keys.add(`stage-${id}-text`); keys.add(`stage-${id}-go`);
  }
  for (const s of ['done', 'next', 'later']) keys.add(`state-${s}`);
  const dir = new URL('../../../assets/locale/', import.meta.url);
  for (const lang of ['en_US', 'ta_IN']) {
    const j = JSON.parse(readFileSync(new URL(`locale.constant-${lang}.json`, dir), 'utf8'));
    assert.deepEqual(Object.keys(j['tvt-home']).sort(), [...keys].sort(), lang);
    for (const k of keys) assert.ok(j['tvt-home'][k], `${lang} tvt-home.${k}`);
  }
});
