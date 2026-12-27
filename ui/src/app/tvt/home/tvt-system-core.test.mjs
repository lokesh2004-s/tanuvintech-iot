// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dayBars, dayStarts, health, latest, linePoints, points } from './tvt-system-core.ts';

test('points: numbers only, oldest first; no answer is an empty list', () => {
  assert.deepEqual(points([{ ts: 2, value: '7' }, { ts: 1, value: 3 }, { ts: 3, value: 'x' }, { ts: 4, value: null }]),
    [{ ts: 1, value: 3 }, { ts: 2, value: 7 }]);
  assert.deepEqual(points(undefined), []);
  assert.equal(latest([]), null);
  assert.equal(latest([{ ts: 1, value: 3 }, { ts: 2, value: 7.6 }]), 8);
});

test('health: unknown without values, busy from 85 percent', () => {
  assert.equal(health([null, null]), 'unknown');
  assert.equal(health([10, null, 84]), 'fine');
  assert.equal(health([10, 85, 20]), 'busy');
});

test('line: scaled into the box, clamped to 0..100, points outside the time range left out', () => {
  assert.equal(linePoints([{ ts: 0, value: 0 }, { ts: 5, value: 50 }, { ts: 10, value: 140 }, { ts: 11, value: 1 }], 0, 10, 100, 40),
    '0.0,40.0 50.0,20.0 100.0,0.0');
  assert.equal(linePoints([{ ts: 0, value: 1 }], 5, 5, 100, 40), '');
});

test('days: midnights in order; counts fall into their day; a small day keeps a visible bar', () => {
  const starts = dayStarts(new Date(2026, 2, 1, 15), 3);
  assert.deepEqual(starts, [new Date(2026, 1, 27), new Date(2026, 1, 28), new Date(2026, 2, 1)].map((d) => d.getTime()));
  const bars = dayBars([{ ts: starts[0] + 5, value: 1 }, { ts: starts[2], value: 400 }, { ts: starts[2] + 9, value: 600 }], starts);
  assert.deepEqual(bars.map((b) => [b.count, b.share]), [[1, 3], [0, 0], [1000, 100]]);
});

test('en_US and ta_IN hold exactly the tvt-system keys the page uses', () => {
  const src = ['tvt-system-home.component.html', 'tvt-system-home.component.ts']
    .map((f) => readFileSync(new URL('./' + f, import.meta.url), 'utf8')).join('\n');
  const keys = new Set([...src.matchAll(/'tvt-system\.([a-z0-9-]+)'/g)].map((m) => m[1]));
  for (const lang of ['en_US', 'ta_IN']) {
    const j = JSON.parse(readFileSync(new URL(`../../../assets/locale/locale.constant-${lang}.json`, import.meta.url), 'utf8'));
    assert.deepEqual(Object.keys(j['tvt-system']).sort(), [...keys].sort(), lang);
  }
});
