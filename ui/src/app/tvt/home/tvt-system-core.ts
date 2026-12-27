// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Pure logic of the system administrator's Home page. No Angular imports, so `node --test` can run it.

export interface Point { ts: number; value: number; }

/** A CPU, memory or disk value from here on is shown as "busy". */
export const BUSY_PERCENT = 85;

/** Numbers out of a telemetry answer, oldest first; anything that is not a number is left out. */
export function points(raw: Array<{ ts: number; value: any }> | null | undefined): Point[] {
  return (raw ?? [])
    .filter((p) => p.value !== null && p.value !== '' && Number.isFinite(Number(p.value)))
    .map((p) => ({ ts: p.ts, value: Number(p.value) }))
    .sort((a, b) => a.ts - b.ts);
}

export const latest = (series: Point[]): number | null => series.length ? Math.round(series[series.length - 1].value) : null;

export type Health = 'unknown' | 'fine' | 'busy';

export function health(values: Array<number | null>): Health {
  const known = values.filter((v) => v !== null);
  return !known.length ? 'unknown' : known.some((v) => v >= BUSY_PERCENT) ? 'busy' : 'fine';
}

/** SVG polyline points for percent values in a width x height box; time runs from `from` to `to`. */
export function linePoints(series: Point[], from: number, to: number, width: number, height: number): string {
  if (to <= from) {
    return '';
  }
  return series.filter((p) => p.ts >= from && p.ts <= to).map((p) => {
    const y = height - height * Math.min(100, Math.max(0, p.value)) / 100;
    return `${(width * (p.ts - from) / (to - from)).toFixed(1)},${y.toFixed(1)}`;
  }).join(' ');
}

export interface DayBar { ts: number; count: number; share: number; }

/** One bar per day; `starts` holds the local midnight of every day, oldest first. Days without data stay as 0. */
export function dayBars(series: Point[], starts: number[]): DayBar[] {
  const counts = starts.map((start, i) => series
    .filter((p) => p.ts >= start && (i === starts.length - 1 || p.ts < starts[i + 1]))
    .reduce((sum, p) => sum + p.value, 0));
  const max = Math.max(0, ...counts);
  return counts.map((count, i) => ({ ts: starts[i], count, share: count ? Math.max(3, Math.round(100 * count / max)) : 0 }));
}

/** Local midnights of the last `days` days, today included, oldest first (calendar days, so DST is fine). */
export function dayStarts(now: Date, days: number): number[] {
  return Array.from({ length: days }, (_, i) =>
    new Date(now.getFullYear(), now.getMonth(), now.getDate() - (days - 1 - i)).getTime());
}
