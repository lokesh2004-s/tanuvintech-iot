// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import test from 'node:test';
import assert from 'node:assert/strict';
import { flatten, inScope, check, loadDefault } from './ta-in-check.mjs';

const scope = {
  excludedNamespaces: { scada: 'OUT' },
  excludedPrefixes: { 'admin.oauth2': 'OUT' },
  sameAsEnglish: { values: ['MQTT'] }
};

test('flatten produces dotted keys', () => {
  const m = flatten({ a: { b: 'x', c: { d: 'y' } }, e: 'z' });
  assert.deepEqual([...m.keys()], ['a.b', 'a.c.d', 'e']);
});

test('scope excludes namespaces and prefixes only', () => {
  assert.equal(inScope('scada.title', scope), false);
  assert.equal(inScope('admin.oauth2.client', scope), false);
  assert.equal(inScope('admin.oauth2', scope), false);
  assert.equal(inScope('admin.oauth2x', scope), true);
  assert.equal(inScope('device.device', scope), true);
});

test('a missing in-scope key is reported; out-of-scope keys are ignored', () => {
  const en = flatten({ device: { add: 'Add device', name: 'Name' }, scada: { x: 'Symbol' } });
  const ta = flatten({ device: { add: 'சாதனத்தைச் சேர்' } });
  const r = check(en, ta, scope);
  assert.equal(r.inScope, 2);
  assert.deepEqual(r.missing, ['device.name']);
});

test('placeholder, tag, ICU and empty-value mismatches are errors', () => {
  const en = flatten({ a: { p: 'Hi {{name}}', t: 'A<br>B', i: '{ count, plural, =1 {1 item} other {# items} }', e: 'Text' } });
  const ta = flatten({ a: { p: 'வணக்கம் {{user}}', t: 'அ ஆ', i: '{ count, plural, other {# உருப்படிகள்} }', e: ' ' } });
  const r = check(en, ta, scope);
  assert.deepEqual(r.errors.map((e) => e.key).sort(), ['a.e', 'a.i', 'a.p', 'a.t']);
});

test('values identical to English are reported, not failed, unless allow-listed', () => {
  const en = flatten({ a: { m: 'MQTT', s: 'Save' } });
  const ta = flatten({ a: { m: 'MQTT', s: 'Save' } });
  const r = check(en, ta, scope);
  assert.deepEqual(r.missing, []);
  assert.deepEqual(r.errors, []);
  assert.deepEqual(r.sameAsEnglish, ['a.s']);
});

test('the shipped ta_IN locale has no missing in-scope keys and no errors', () => {
  const { en, ta, scope: realScope } = loadDefault();
  const r = check(en, ta, realScope);
  assert.ok(r.inScope > 4000, `in-scope keys: ${r.inScope}`);
  assert.deepEqual(r.missing, []);
  assert.deepEqual(r.errors, []);
});
