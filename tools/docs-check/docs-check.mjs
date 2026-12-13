#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// docs-check: compares the documentation with the repository (M10). It fails when a document names something that does
// not exist:
//   - a relative Markdown link to a missing file or heading
//   - a repository path in backticks that is not there
//   - a TVT_* variable that no code or configuration reads, or a Tvt*IT suite / #method that does not exist
// and when a variable in deploy/.env.example is described nowhere in the documentation.
//
// Usage: node tools/docs-check/docs-check.mjs
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const SKIP = new Set(['node_modules', 'target', 'dist', '.git', '.angular', 'evidence', 'local', 'screenshots', 'out', '.tokens',
  'playwright-report', 'test-results', 'backups']);

function* walk(dir) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    if (SKIP.has(e.name)) continue;
    const p = path.join(dir, e.name);
    if (e.isDirectory()) yield* walk(p); else yield p;
  }
}

const rel = (p) => path.relative(root, p).replaceAll('\\', '/');
const md = (d) => fs.existsSync(path.join(root, d)) ? [...walk(path.join(root, d))].filter((f) => f.endsWith('.md')) : [];
const docs = [path.join(root, 'README.md'), path.join(root, 'CHANGELOG.md'), path.join(root, 'ui/PROVENANCE.md'),
  path.join(root, 'simulator/README.md'), ...md('docs')].filter((f) => fs.existsSync(f));

// everything that can read or define a variable, and the test sources
const code = [];
for (const d of ['deploy', 'simulator', 'tests', 'tools', '.github', 'backend/application/src', 'backend/dao/src', 'backend/common', 'backend/rule-engine', 'ui/src/app/tvt']) {
  const dir = path.join(root, d);
  if (!fs.existsSync(dir)) continue;
  for (const f of walk(dir)) {
    if (/\.(java|ya?ml|mjs|js|ts|sh|py|sql|conf|template|env|example|json|toml)$|Dockerfile$/.test(f) && fs.statSync(f).size < 2e6) code.push(f);
  }
}
const vars = new Set();
const its = new Map();
for (const f of code) {
  const s = fs.readFileSync(f, 'utf8');
  for (const m of s.matchAll(/\bTVT_[A-Z0-9_]*[A-Z0-9]\b/g)) vars.add(m[0]);
  const it = path.basename(f).match(/^(Tvt\w+(?:IT|Test))\.java$/);
  if (it) its.set(it[1], s);
}

const slug = (h) => h.trim().toLowerCase().replace(/[`*]/g, '').replace(/\[([^\]]*)\]\([^)]*\)/g, '$1')
  .replace(/[^\p{L}\p{N}\s_-]/gu, '').replace(/\s/g, '-');
const headings = (f) => new Set([...fs.readFileSync(f, 'utf8').matchAll(/^#{1,6}\s+(.*)$/gm)].map((m) => slug(m[1])));

const problems = [];
// written by a command or by the operator, or upstream certificates (PROVENANCE.md "Not committed"): never committed
const CREATED = /^backend\/application\/src\/main\/data\/certs(\/|$)|^deploy\/(certs(\/|$)|docker-compose\.pitr\.yml$)|\.env$|\/(target|dist|out|evidence|local|screenshots|backups|\.tokens|node_modules)(\/|$)/;
const ROOTS = /^(backend|ui|deploy|docs|simulator|tests|tools|\.github)\//;
let checked = { links: 0, paths: 0, vars: 0, tests: 0 };
for (const f of docs) {
  const text = fs.readFileSync(f, 'utf8');
  text.split('\n').forEach((line, i) => {
    const at = `${rel(f)}:${i + 1}`;
    for (const m of line.matchAll(/\]\(([^)\s]+)\)/g)) {
      const target = m[1];
      if (/^[a-z]+:/i.test(target)) continue;
      checked.links++;
      const [file, anchor] = target.split('#');
      const p = file ? path.resolve(path.dirname(f), file) : f;
      if (!fs.existsSync(p)) problems.push(`${at} link to a missing file: ${target}`);
      else if (anchor && p.endsWith('.md') && !headings(p).has(anchor.toLowerCase())) problems.push(`${at} link to a missing heading: ${target}`);
    }
    // the changelog describes the past: only its links are checked
    if (rel(f) === 'CHANGELOG.md') return;
    for (const m of line.matchAll(/`([^`\s]+)`/g)) {
      const p = m[1].replace(/[#:].*$/, '').replace(/\/$/, '');
      if (!ROOTS.test(p) || /[*{}<>$|…]|\/\//.test(p)) continue;
      checked.paths++;
      // PROVENANCE.md paths are relative to backend/
      if (!fs.existsSync(path.join(root, p)) && !fs.existsSync(path.join(root, 'backend', p)) && !CREATED.test(p)) {
        problems.push(`${at} missing path: ${p}`);
      }
    }
    for (const m of line.matchAll(/\bTVT_[A-Z0-9_]*[A-Z0-9]\b(?![*_])/g)) {
      checked.vars++;
      if (!vars.has(m[0])) problems.push(`${at} variable that nothing reads: ${m[0]}`);
    }
    for (const m of line.matchAll(/\b(Tvt\w+(?:IT|Test))\b(?:\.java)?(?:#(\w+))?/g)) {
      checked.tests++;
      if (!its.has(m[1])) problems.push(`${at} missing test class: ${m[1]}`);
      else if (m[2] && !its.get(m[1]).includes(` ${m[2]}(`)) problems.push(`${at} missing test: ${m[1]}#${m[2]}`);
    }
  });
}
const all = docs.map((f) => fs.readFileSync(f, 'utf8')).join('\n');
for (const m of fs.readFileSync(path.join(root, 'deploy/.env.example'), 'utf8').matchAll(/^#?\s?(TVT_[A-Z0-9_]+)=/gm)) {
  if (!all.includes(m[1])) problems.push(`deploy/.env.example variable not documented: ${m[1]}`);
}

console.log(`docs-check: ${docs.length} documents, ${checked.links} links, ${checked.paths} paths, ${checked.vars} variables, ${checked.tests} test references`);
if (problems.length) {
  console.error([...new Set(problems)].join('\n'));
  console.error(`docs-check: FAILED, ${new Set(problems).size} problem(s)`);
  process.exit(1);
}
console.log('docs-check: OK');
