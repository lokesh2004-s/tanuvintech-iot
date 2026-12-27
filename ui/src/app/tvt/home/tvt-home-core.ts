// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Pure logic of the Tanuvintech Home page, the "attention board": one ranked queue of what needs a look,
// the share of devices that send data, and the four-stage setup path.
// No Angular imports, so `node --test` can run it (only erasable TypeScript syntax here).

export interface Section<T> {
  status: 'loading' | 'ready' | 'error';
  data?: T;
}

export const loadingSection = <T>(): Section<T> => ({ status: 'loading' });
export const readySection = <T>(data: T): Section<T> => ({ status: 'ready', data });
export const errorSection = <T>(): Section<T> => ({ status: 'error' });

// ---- attention queue --------------------------------------------------------------------------

/** Kinds of queue rows, most urgent first. A device that sends no data ranks between MAJOR and MINOR alarms. */
export const URGENCY = ['CRITICAL', 'MAJOR', 'QUIET', 'MINOR', 'WARNING', 'INDETERMINATE'] as const;
export type Urgency = typeof URGENCY[number];

export interface QueueRow {
  id: string;
  urgency: Urgency;
  /** What happened: the alarm type. Null for a quiet device, whose text is translated in the template. */
  what: string | null;
  /** Where: the device or other entity. */
  where: string;
  /** When the alarm was raised. Null for a quiet device: the platform's device list has no last-seen time. */
  since: number | null;
  link: string;
}

/** One queue out of alarms and quiet devices: by urgency, then newest first, then by name; at most `limit` rows. */
export function rankQueue(rows: QueueRow[], limit: number): QueueRow[] {
  return [...rows].sort((a, b) =>
    URGENCY.indexOf(a.urgency) - URGENCY.indexOf(b.urgency)
    || (b.since ?? 0) - (a.since ?? 0)
    || a.where.localeCompare(b.where)
  ).slice(0, limit);
}

export interface SeverityLevel {
  severity: string;
  count: number;
  /** Bar length in percent of the largest level. */
  share: number;
}

/** Bars of the severity ladder; a level with alarms always gets a visible bar. */
export function severityLadder(counts: Record<string, number>): SeverityLevel[] {
  const max = Math.max(0, ...Object.values(counts));
  return URGENCY.filter((u) => u !== 'QUIET').map((severity) => {
    const count = counts[severity] || 0;
    return { severity, count, share: count ? Math.max(6, Math.round(100 * count / max)) : 0 };
  });
}

/** Whole percent of devices that send data. Shows 100 only when every device does, and 0 only when none does. */
export function reportingShare(total: number, quiet: number): number {
  const reporting = Math.max(0, total - quiet);
  if (total <= 0 || reporting === 0) {
    return 0;
  }
  return reporting === total ? 100 : Math.min(99, Math.max(1, Math.round(100 * reporting / total)));
}

export type Mood = 'new' | 'clear' | 'attention';

export function boardMood(devices: number, waiting: number): Mood {
  if (waiting > 0) {
    return 'attention';
  }
  return devices > 0 ? 'clear' : 'new';
}

// ---- setup path -------------------------------------------------------------------------------

export type StageId = 'connect' | 'show' | 'guard' | 'share';
export type StageState = 'done' | 'next' | 'later';

export interface SetupFacts {
  reportingDevices: number;
  dashboards: number;
  alarmRules: number;
  customers: number;
}

export interface Stage {
  id: StageId;
  state: StageState;
  link: string;
  /** Opens the add dialog of the target page. */
  add: boolean;
}

/** The four stages with the first unfinished one marked as next. Empty once all are done: the path then goes away. */
export function setupPath(f: SetupFacts): Stage[] {
  const stages: { id: StageId; done: boolean; link: string; add: boolean }[] = [
    { id: 'connect', done: f.reportingDevices > 0, link: '/entities/devices', add: true },
    { id: 'show', done: f.dashboards > 0, link: '/dashboards', add: true },
    { id: 'guard', done: f.alarmRules > 0, link: '/alarms/alarm-rules', add: false },
    { id: 'share', done: f.customers > 0, link: '/customers', add: false }
  ];
  const next = stages.find((s) => !s.done);
  if (!next) {
    return [];
  }
  return stages.map(({ id, done, link, add }) => ({ id, link, add, state: done ? 'done' : id === next.id ? 'next' : 'later' }));
}

// ---- screens ----------------------------------------------------------------------------------

export interface Screen {
  id: string;
  title: string;
  pinned: boolean;
}

/** One list of dashboards to open: the starred ones, then the ones opened recently, each once. */
export function screenList(starred: { id: string; title: string }[] | null | undefined,
                           recent: { id: string; title: string }[] | null | undefined, limit: number): Screen[] {
  const out = new Map<string, Screen>();
  (starred || []).forEach((d) => out.set(d.id, { id: d.id, title: d.title, pinned: true }));
  (recent || []).filter((d) => !out.has(d.id)).forEach((d) => out.set(d.id, { id: d.id, title: d.title, pinned: false }));
  return [...out.values()].slice(0, limit);
}
