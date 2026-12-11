// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Pure logic of the Tanuvintech Home page (M8): greeting, card state and Get-started progress.
// No Angular imports, so `node --test` can run it (only erasable TypeScript syntax here).

export type CardStatus = 'loading' | 'ready' | 'error';

export interface CardState<T> {
  status: CardStatus;
  data?: T;
}

export const loadingState = <T>(): CardState<T> => ({ status: 'loading' });
export const readyState = <T>(data: T): CardState<T> => ({ status: 'ready', data });
export const errorState = <T>(): CardState<T> => ({ status: 'error' });

/** Translation key of the greeting for the given hour (0-23). */
export function greetingKey(hour: number): string {
  if (hour >= 5 && hour < 12) {
    return 'tvt-home.greeting-morning';
  }
  if (hour >= 12 && hour < 17) {
    return 'tvt-home.greeting-afternoon';
  }
  return 'tvt-home.greeting-evening';
}

/** Name used in the greeting: first name, else the part of the e-mail before '@'. */
export function displayName(firstName: string | null | undefined, email: string | null | undefined): string {
  const first = (firstName || '').trim();
  if (first) {
    return first;
  }
  return (email || '').split('@')[0];
}

export type GettingStartedStepId = 'device' | 'telemetry' | 'dashboard' | 'alarm-rule' | 'alarm' | 'customer';

export interface GettingStartedFacts {
  devices: number;
  activeDevices: number;
  dashboards: number;
  alarmRules: number;
  alarms: number;
  customers: number;
}

export interface GettingStartedStep {
  id: GettingStartedStepId;
  /** Route that opens the page where the step is done. */
  link: string;
  /** Done because the data shows it (for example a device exists). */
  detected: boolean;
  /** Marked done by the user. */
  marked: boolean;
  done: boolean;
}

export const GETTING_STARTED_LINKS: Record<GettingStartedStepId, string> = {
  device: '/entities/devices',
  telemetry: '/entities/devices',
  dashboard: '/dashboards',
  'alarm-rule': '/alarms/alarm-rules',
  alarm: '/alarms/alarms',
  customer: '/customers'
};

const STEP_ORDER: GettingStartedStepId[] = ['device', 'telemetry', 'dashboard', 'alarm-rule', 'alarm', 'customer'];

/** Build the six steps from what the data shows and what the user marked done. */
export function gettingStartedSteps(facts: GettingStartedFacts | null, marked: string[]): GettingStartedStep[] {
  const f = facts || { devices: 0, activeDevices: 0, dashboards: 0, alarmRules: 0, alarms: 0, customers: 0 };
  const detected: Record<GettingStartedStepId, boolean> = {
    device: f.devices > 0,
    telemetry: f.activeDevices > 0,
    dashboard: f.dashboards > 0,
    'alarm-rule': f.alarmRules > 0,
    alarm: f.alarms > 0,
    customer: f.customers > 0
  };
  return STEP_ORDER.map((id) => {
    const isMarked = marked.includes(id);
    return { id, link: GETTING_STARTED_LINKS[id], detected: detected[id], marked: isMarked, done: detected[id] || isMarked };
  });
}

export function doneCount(steps: GettingStartedStep[]): number {
  return steps.filter((s) => s.done).length;
}

/** localStorage key holding the steps a user marked done (per user, per browser). */
export function gettingStartedStorageKey(userId: string): string {
  return `tvt.home.gettingStarted.${userId}`;
}

export function parseMarked(raw: string | null): string[] {
  if (!raw) {
    return [];
  }
  try {
    const v = JSON.parse(raw);
    return Array.isArray(v) ? v.filter((x) => typeof x === 'string' && (STEP_ORDER as string[]).includes(x)) : [];
  } catch {
    return [];
  }
}

export function toggleMarked(marked: string[], id: GettingStartedStepId): string[] {
  return marked.includes(id) ? marked.filter((m) => m !== id) : [...marked, id];
}
