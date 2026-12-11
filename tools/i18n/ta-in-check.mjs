#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// ta_IN missing-key report (M8). Compares ui/src/assets/locale/locale.constant-ta_IN.json with
// the en_US reference, limited to the in-scope keys defined by ui/i18n/ta_IN.scope.json.
//
// Fails (exit 1) on: a missing in-scope key, an empty value, or a value whose {{placeholders}},
// ${placeholders}, HTML tags or ICU plural/select skeleton differ from English.
// Reports only (no failure): values identical to English that are not in sameAsEnglish,
// and ta_IN keys that are not in en_US.
//
// Usage:
//   node tools/i18n/ta-in-check.mjs                    report, exit 1 on errors
//   node tools/i18n/ta-in-check.mjs --json             machine-readable report
//   node tools/i18n/ta-in-check.mjs --review-tsv FILE  also write the human-review list
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');

export function flatten(obj, prefix = '', out = new Map()) {
  for (const [k, v] of Object.entries(obj)) {
    const key = prefix ? `${prefix}.${k}` : k;
    if (v !== null && typeof v === 'object') flatten(v, key, out);
    else out.set(key, v == null ? '' : String(v));
  }
  return out;
}

export function inScope(key, scope) {
  const ns = key.split('.')[0];
  if (Object.prototype.hasOwnProperty.call(scope.excludedNamespaces || {}, ns)) return false;
  for (const p of Object.keys(scope.excludedPrefixes || {})) {
    if (key === p || key.startsWith(p + '.')) return false;
  }
  return true;
}

export const placeholders = (s) => (s.match(/\{\{\s*[\w.]+\s*\}\}|\$\{[\w.]+\}/g) || [])
  .map((x) => x.replace(/\s/g, '')).sort().join('|');
export const tags = (s) => (s.match(/<\/?[a-z][a-z0-9]*/gi) || []).map((t) => t.toLowerCase()).sort().join('|');
export const icuSkeleton = (s) => (s.match(/\{\s*\w+\s*,\s*(plural|select)\s*,|(=\d+|zero|one|two|few|many|other|\w+)\s*\{(?=[^{}]*\})/g) || [])
  .map((x) => x.replace(/\s/g, '')).sort().join('|');

/** Compare two flattened locales. Returns { inScope, missing, errors, sameAsEnglish, extra }. */
export function check(enMap, taMap, scope) {
  const same = new Set((scope.sameAsEnglish && scope.sameAsEnglish.values) || []);
  const result = { inScope: 0, missing: [], errors: [], sameAsEnglish: [], extra: [] };
  for (const [key, en] of enMap) {
    if (!inScope(key, scope)) continue;
    result.inScope++;
    if (!taMap.has(key)) { result.missing.push(key); continue; }
    const ta = taMap.get(key);
    if (!ta.trim()) { result.errors.push({ key, problem: 'empty value' }); continue; }
    if (placeholders(en) !== placeholders(ta)) result.errors.push({ key, problem: `placeholders differ: [${placeholders(en)}] vs [${placeholders(ta)}]` });
    if (tags(en) !== tags(ta)) result.errors.push({ key, problem: `HTML tags differ: [${tags(en)}] vs [${tags(ta)}]` });
    if (/\b(plural|select)\b/.test(en) && icuSkeleton(en) !== icuSkeleton(ta)) result.errors.push({ key, problem: `ICU skeleton differs: [${icuSkeleton(en)}] vs [${icuSkeleton(ta)}]` });
    if (ta === en && /[A-Za-z]{3}/.test(en) && !same.has(en)) result.sameAsEnglish.push(key);
  }
  for (const key of taMap.keys()) if (!enMap.has(key)) result.extra.push(key);
  return result;
}

export function loadDefault(root = repoRoot) {
  const read = (p) => JSON.parse(readFileSync(path.join(root, p), 'utf8'));
  return {
    en: flatten(read('ui/src/assets/locale/locale.constant-en_US.json')),
    ta: flatten(read('ui/src/assets/locale/locale.constant-ta_IN.json')),
    scope: read('ui/i18n/ta_IN.scope.json')
  };
}

const tsvCell = (s) => String(s).replace(/\t/g, ' ').replace(/\r?\n/g, '\\n');

function main(argv) {
  const { en, ta, scope } = loadDefault();
  const r = check(en, ta, scope);
  const tsvIdx = argv.indexOf('--review-tsv');
  if (tsvIdx > -1) {
    const file = path.resolve(argv[tsvIdx + 1]);
    const rows = ['key\ten_US\tta_IN\tstatus'];
    for (const [key, enVal] of en) {
      if (!inScope(key, scope) || !ta.has(key)) continue;
      rows.push([key, enVal, ta.get(key), 'machine-draft'].map(tsvCell).join('\t'));
    }
    writeFileSync(file, rows.join('\n') + '\n');
  }
  if (argv.includes('--json')) {
    console.log(JSON.stringify(r, null, 2));
  } else {
    console.log(`ta_IN missing-key report: ${r.inScope} in-scope en_US keys; ` +
      `${r.missing.length} missing; ${r.errors.length} errors; ` +
      `${r.sameAsEnglish.length} identical to English (report only); ${r.extra.length} not in en_US (report only)`);
    for (const k of r.missing) console.log(`  MISSING ${k}`);
    for (const e of r.errors) console.log(`  ERROR   ${e.key}: ${e.problem}`);
    for (const k of r.sameAsEnglish.slice(0, 50)) console.log(`  same-as-English ${k}`);
    for (const k of r.extra.slice(0, 50)) console.log(`  not-in-en_US ${k}`);
  }
  return r.missing.length || r.errors.length ? 1 : 0;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  process.exitCode = main(process.argv.slice(2));
}
