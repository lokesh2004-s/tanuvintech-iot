// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import test from 'node:test';
import assert from 'node:assert/strict';
import { DeviceSeries, keySpecs } from '../lib/values.mjs';
import { parseProfile, percentile } from '../lib/run.mjs';
import { randomToken } from '../lib/seed.mjs';

test('profiles parse into phases and reject junk', () => {
  assert.deepEqual(parseProfile('100@3600, 500@300'), [{ rate: 100, seconds: 3600 }, { rate: 500, seconds: 300 }]);
  assert.throws(() => parseProfile('100x60'));
});

test('percentiles use the nearest-rank method', () => {
  const s = Float64Array.from([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
  assert.equal(percentile(s, 50), 5);
  assert.equal(percentile(s, 99), 10);
  assert.equal(percentile(new Float64Array(0), 99), null);
});

test('series: requested key count, repeatable per device, sensor-like steps', () => {
  assert.equal(keySpecs(12).length, 12);
  const a = new DeviceSeries(7, 4), b = new DeviceSeries(7, 4), c = new DeviceSeries(8, 4);
  const ra = a.next();
  assert.deepEqual(Object.keys(ra), ['temperature', 'humidity', 'pressure', 'battery']);
  assert.deepEqual(ra, b.next());
  assert.notDeepEqual(ra, c.next());
  let prev = a.next().temperature;
  for (let i = 0; i < 100; i++) {
    const t = a.next().temperature;
    assert.ok(Math.abs(t - prev) <= 0.4, `step ${t - prev}`);
    prev = t;
  }
});

test('tokens: 24 alphanumerics, the server-side token format', () => {
  const seen = new Set();
  for (let i = 0; i < 200; i++) {
    const t = randomToken();
    assert.match(t, /^[A-Za-z0-9]{24}$/);
    seen.add(t);
  }
  assert.equal(seen.size, 200);
});
