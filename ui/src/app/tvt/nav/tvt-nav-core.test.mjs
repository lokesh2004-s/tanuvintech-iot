// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import test from 'node:test';
import assert from 'node:assert/strict';
import { activeIn, navAreas } from './tvt-nav-core.ts';

const link = (id, path) => ({ id, path, type: 'link' });
const menu = [
  link('home', '/home'), link('alarms_center', '/alarms'), link('dashboards', '/dashboards'),
  { id: 'entities', path: '/entities', type: 'toggle', pages: [link('devices', '/entities/devices'), link('assets', '/entities/assets')] },
  link('customers', '/customers'), link('settings', '/settings'), link('something_new', '/new')
];

test('sections go to their area; single pages come before groups; empty areas are left out', () => {
  const areas = navAreas(menu);
  assert.deepEqual(areas.map((a) => a.id), ['home', 'monitor', 'equipment', 'people', 'manage']);
  assert.equal(areas[2].groups[0].heading.id, 'entities');
  assert.deepEqual(areas[1].groups[0].pages.map((p) => p.id), ['alarms_center', 'dashboards']);
});

test('an unknown section is still reachable, under Manage', () => {
  assert.deepEqual(navAreas(menu).at(-1).groups[0].pages.map((p) => p.id), ['settings', 'something_new']);
});

test('no page is lost or listed twice', () => {
  const ids = navAreas(menu).flatMap((a) => a.groups.flatMap((g) => g.pages.map((p) => p.id)));
  assert.deepEqual([...ids].sort(), ['alarms_center', 'assets', 'customers', 'dashboards', 'devices', 'home', 'settings', 'something_new']);
});

test('an area with one page is a link', () => {
  const areas = navAreas(menu);
  assert.equal(areas[0].link.path, '/home');
  assert.equal(areas[3].link.path, '/customers');
  assert.equal(areas[2].link, null);
});

test('the URL selects area and page; only whole path parts match', () => {
  const areas = navAreas(menu);
  const at = (url) => { const a = activeIn(areas, url); return [a.area, a.page?.id]; };
  assert.deepEqual(at('/entities/devices/123?tab=2'), ['equipment', 'devices']);
  assert.deepEqual(at('/homepage'), [null, undefined]);
  assert.deepEqual(at(undefined), [null, undefined]);
  assert.deepEqual(navAreas(undefined), []);
});
