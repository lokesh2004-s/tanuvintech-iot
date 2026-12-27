// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.

/** The part of a menu section that the navigation needs. */
export interface NavEntry {
  id?: any;
  path?: string;
  type?: 'link' | 'toggle';
  pages?: NavEntry[];
}

/** The areas of the top menu and the menu sections they hold, by section id. */
const AREAS: Array<[string, string[]]> = [
  ['home', ['home']],
  ['monitor', ['alarms_center', 'dashboards', 'api_usage']],
  ['equipment', ['entities', 'profiles']],
  ['people', ['customers', 'tenants', 'tenant_profiles']],
  ['automation', ['calculated_fields', 'rule_chains']],
  ['manage', []] // everything else
];

export interface NavGroup<T> { heading: T | null; pages: T[]; }
export interface NavArea<T> { id: string; link: T | null; groups: NavGroup<T>[]; }

/** Sorts the sections a user may see into areas. An area with a single page is a plain link; empty areas are left out. */
export const navAreas = <T extends NavEntry>(sections: T[]): NavArea<T>[] => {
  const known = new Set(AREAS.flatMap(([, ids]) => ids));
  return AREAS.map(([id, ids]) => {
    const own = id === 'manage'
      ? (sections || []).filter((s) => !known.has(s.id))
      : ids.map((i) => (sections || []).find((s) => s.id === i)).filter((s) => !!s);
    const single = own.filter((s) => s.type !== 'toggle');
    const groups: NavGroup<T>[] = own.filter((s) => s.type === 'toggle').map((s) => ({ heading: s, pages: (s.pages || []) as T[] }));
    if (single.length) {
      groups.unshift({ heading: null, pages: single });
    }
    const link = own.length === 1 && single.length === 1 ? single[0] : null;
    return { id, link, groups };
  }).filter((area) => area.groups.length);
};

const under = (url: string, path: string): boolean =>
  !!path && (url === path || url.startsWith(path + '/'));

/** The area and the page that the URL belongs to: the page with the longest matching path. */
export const activeIn = <T extends NavEntry>(areas: NavArea<T>[], url: string): { area: string | null; page: T | null } => {
  const target = (url || '').split(/[?#]/)[0];
  let found: { area: string | null; page: T | null } = { area: null, page: null };
  for (const area of areas) {
    for (const page of area.groups.flatMap((g) => g.pages)) {
      if (under(target, page.path) && page.path.length > (found.page?.path.length ?? 0)) {
        found = { area: area.id, page };
      }
    }
  }
  return found;
};
