#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// tb-brand-check: fails when the upstream product name, logo or marketing text appears in a built UI.
//
//   node tools/brand-check/tb-brand-check.mjs [distDir] [--allowlist file] [--json]
//
// Exit codes: 0 clean, 1 brand findings, 2 usage error (missing directory etc.).
//
// What fails:
//   - the product name written as a name: "ThingsBoard", "Thingsboard", "THINGSBOARD", "Things Board"
//   - upstream marketing / documentation domains: thingsboard.io, thingsboard.cloud
//   - a "Powered by" credit (except "powered by Tanuvintech")
//   - the upstream logo and favicon files, matched by SHA-256 or by file name
//   - known upstream pictures with the name or logo in them, also when embedded as base64 (widget previews)
// What is only reported: the lower-case identifier "thingsboard" inside code (API paths, CSS classes,
// internal names). It is not visible branding; M8 keeps it: Java class names, upstream source links in code-editor completions (LEDGER tvt_m8_api_identifiers).
// Legal notices (LICENSE, NOTICE, 3rdpartylicenses.txt, and upstream "SPDX-FileCopyrightText" header lines)
// are exempt: Apache-2.0 requires keeping that attribution.

import { createHash } from 'node:crypto';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { basename, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

export const NAME_PATTERNS = [
  { id: 'name', re: /Things ?[Bb]oard|THINGS ?BOARD/g },
  { id: 'domain', re: /thingsboard\.(?:io|cloud)/gi },
  // a "Powered by" credit to anything other than Tanuvintech itself
  { id: 'powered-by', re: /powered\s+by(?!\s+Tanuvintech\b)/gi },
];
export const IDENTIFIER_PATTERN = /thingsboard/g;

// SHA-256 of the upstream logo / favicon files at the pinned CE tag (see ui/PROVENANCE.md).
export const UPSTREAM_LOGO_SHA256 = new Map([
  ['a44d38e34ace84179ec1ce91275b9b8e5a2ad873b50c832fbda2811fd2efeda2', 'thingsboard.ico'],
  ['e5515fccae077f9a29dcc1eec5c240643c6164addee27c32d1ab65b664a74e6d', 'assets/logo_title_white.svg'],
  ['87cbebcf6810a73851927af646bda8af26d6cee5d28b4a44398c016c45e6858b', 'assets/logo_white.svg'],
]);
// SHA-256 of upstream pictures that show the product name, logo or a link. Most are base64 inside widget JSON, where the
// text patterns cannot see them. A new picture with the name in its pixels still needs a look by eye.
export const UPSTREAM_PICTURE_SHA256 = new Map([
  ['9c866db1a1fefd06ac529bb00c6db0fac744c841a0b3cad433cf9f5d44b8e6fe', 'gateway_widgets bundle preview'],
  ['a88a9c4244caa76249f6b1411e650b6dce3841f370405c0c3a9a25b8a1fbd374', 'html_widgets bundle preview'],
  ['fbad49fd3732decf7d60812a386441e4007d43a5b97de763ea2c6e3a398ba08c', 'markdown_html_card preview'],
  ['4dc543d38e6a36cd4aff889ede0badc44f0d6212def1ed159aa43797bd89cf57', 'rpc_debug_terminal preview'],
  ['22715613fdd4430fa8dccb237963cf6b4b44c21eed2d7571cabd2515087667ad', 'rpc_remote_shell preview'],
  ['f7f6c4996fff6b8eadf70c90b629f64daa155ca992d4c56143621b5ce08149fd', 'mobile_app_qr_code preview (upstream short link)'],
  ['9e3ff0851cad6d794db7afcfb8218371a2e89eb9cb79923f2468482df088f454', 'logo in html_value_card'],
  ['6f60e6b34e6e857900a3ca2af73137c65b46eb0591dfdf6ab1142b13cce405e8', 'assets/ce-grant/key-visual-apps.svg'],
  ['797525d8005f138f2fd72ad37130d7597925d6ec6d7c020a7486b788dbe008e0', 'assets/ce-grant/key-visual-apps.svg (LF)'],
]);
const EMBEDDED_BASE64 = /[A-Za-z0-9+/]{400,}={0,2}/g;

/** Name rules that also apply to SVG text inside base64, and the known upstream pictures. */
export function embeddedFindings(text) {
  const out = [];
  for (const [b64] of text.matchAll(EMBEDDED_BASE64)) {
    const buf = Buffer.from(b64, 'base64');
    const known = UPSTREAM_PICTURE_SHA256.get(createHash('sha256').update(buf).digest('hex'));
    if (known) out.push(`upstream picture: ${known}`);
    const head = buf.subarray(0, 200).toString('utf8');
    if (!/<svg|<\?xml/.test(head)) continue;
    const svg = buf.toString('utf8');
    for (const { re } of NAME_PATTERNS) {
      re.lastIndex = 0;
      const m = re.exec(svg);
      if (m) out.push(`"${m[0]}" in an embedded SVG`);
    }
  }
  return out;
}

export const LOGO_NAME_PATTERN = /thingsboard.*\.(?:ico|svg|png|jpe?g|gif|webp)$/i;

export const LEGAL_FILES = /^(?:LICENSE|NOTICE|COPYING)(?:\..*)?$|^3rdpartylicenses\.txt$/i;
const TEXT_EXT = /\.(?:js|mjs|cjs|css|html?|json|svg|txt|md|xml|webmanifest|map)$/i;

function walk(dir, out = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const p = join(dir, entry.name);
    if (entry.isDirectory()) walk(p, out);
    else if (entry.isFile()) out.push(p);
  }
  return out;
}

/** Allowlist lines: `<path-regex> <text-regex> # reason`. The text regex must match at the finding. A reason is mandatory. */
export function parseAllowlist(text) {
  const rules = [];
  text.split(/\r?\n/).forEach((raw, i) => {
    const line = raw.trim();
    if (!line || line.startsWith('#')) return;
    const hash = line.indexOf(' # ');
    if (hash < 0) throw new Error(`allowlist line ${i + 1}: a "# reason" is required`);
    const [pathRe, textRe] = line.slice(0, hash).trim().split(/\s+/);
    if (!pathRe || !textRe) throw new Error(`allowlist line ${i + 1}: expected "<path-regex> <text-regex> # reason"`);
    rules.push({ path: new RegExp(pathRe), text: new RegExp(textRe), reason: line.slice(hash + 3).trim() });
  });
  return rules;
}

/**
 * True when the match is part of an upstream copyright header kept in a built file
 * ("SPDX-FileCopyrightText: Copyright The Thingsboard Authors"). Apache-2.0 §4(c) requires keeping it.
 */
export function isCopyrightNotice(text, index) {
  const lineStart = Math.max(text.lastIndexOf('\n', index), text.lastIndexOf('*', index - 1)) + 1;
  const before = text.slice(Math.max(lineStart, index - 60), index);
  return /SPDX-FileCopyrightText:\s*Copyright\s+The\s+$/.test(before);
}

/** True when `re` matches `text` starting exactly at `index` (the allowlist anchors at the finding). */
function matchesAt(re, text, index) {
  const sticky = new RegExp(re.source, re.flags.replace(/[gy]/g, '') + 'y');
  sticky.lastIndex = index;
  return sticky.test(text);
}

function snippet(text, index, length) {
  const start = Math.max(0, index - 40);
  return text.slice(start, index + length + 40).replace(/\s+/g, ' ');
}

export function scan(distDir, allowRules = [], { extraText = null, prefix = '' } = {}) {
  const findings = [];
  const identifiers = new Map();
  for (const file of walk(distDir)) {
    const rel = prefix + relative(distDir, file).split(sep).join('/');
    const name = basename(file);
    if (LEGAL_FILES.test(name)) continue;
    const buf = readFileSync(file);
    const sha = createHash('sha256').update(buf).digest('hex');
    if (UPSTREAM_LOGO_SHA256.has(sha)) {
      findings.push({ file: rel, rule: 'logo', match: `upstream ${UPSTREAM_LOGO_SHA256.get(sha)}`, context: '' });
    } else if (UPSTREAM_PICTURE_SHA256.has(sha)) {
      findings.push({ file: rel, rule: 'logo', match: `upstream ${UPSTREAM_PICTURE_SHA256.get(sha)}`, context: '' });
    } else if (LOGO_NAME_PATTERN.test(name)) {
      findings.push({ file: rel, rule: 'logo', match: name, context: 'file name' });
    }
    if (!TEXT_EXT.test(name) && !(extraText && extraText.test(name))) continue;
    const text = buf.toString('utf8');
    for (const { id, re } of NAME_PATTERNS) {
      re.lastIndex = 0;
      let m;
      while ((m = re.exec(text)) !== null) {
        const context = snippet(text, m.index, m[0].length);
        if (isCopyrightNotice(text, m.index)) continue;
        const allowed = allowRules.some((r) => r.path.test(rel) && matchesAt(r.text, text, m.index));
        if (!allowed) findings.push({ file: rel, rule: id, match: m[0], context });
      }
    }
    for (const match of embeddedFindings(text)) findings.push({ file: rel, rule: 'picture', match, context: 'base64' });
    const ids = text.match(IDENTIFIER_PATTERN);
    if (ids) identifiers.set(rel, ids.length);
  }
  return { findings, identifiers };
}

/**
 * Server-side sources whose text reaches users (M8): email templates and subjects, data the server
 * loads into the database and returns from its API (widget bundles, widget types, dashboards, OAuth2
 * templates), and the nginx error and /docs pages. Paths are relative to the repository root.
 */
export const SOURCE_DIRS = [
  'backend/application/src/main/resources/templates',
  'backend/application/src/main/resources/i18n',
  'backend/application/src/main/data/json/system',
  'backend/application/src/main/data/resources/dashboards',
  'backend/application/src/main/data/resources/js_extensions',
  'deploy/nginx/errors',
  'deploy/nginx/docs',
];
const SOURCE_TEXT_EXT = /\.(?:ftl|properties)$/i;

/** Scan SOURCE_DIRS under repoRoot. Finding paths are repository-relative. */
export function scanSources(repoRoot, allowRules = []) {
  const findings = [];
  const identifiers = new Map();
  for (const dir of SOURCE_DIRS) {
    const abs = join(repoRoot, dir);
    if (!existsSync(abs)) {
      findings.push({ file: dir, rule: 'missing', match: dir, context: 'source directory not found' });
      continue;
    }
    const r = scan(abs, allowRules.map((a) => a), { extraText: SOURCE_TEXT_EXT, prefix: dir + '/' });
    findings.push(...r.findings);
    for (const [k, v] of r.identifiers) identifiers.set(k, v);
  }
  return { findings, identifiers };
}

function main(argv) {
  const args = argv.slice(2);
  const json = args.includes('--json');
  if (args.includes('--sources')) {
    const here = fileURLToPath(new URL('.', import.meta.url));
    const root = resolve(here, '..', '..');
    const allowFile = join(here, 'allowlist.txt');
    const rules = existsSync(allowFile) ? parseAllowlist(readFileSync(allowFile, 'utf8')) : [];
    const { findings } = scanSources(root, rules);
    if (json) console.log(JSON.stringify({ sources: SOURCE_DIRS, findings }, null, 2));
    else {
      for (const f of findings) console.log(`FAIL ${f.rule.padEnd(10)} ${f.file}: "${f.match}"  …${f.context}…`);
      console.log(`tb-brand-check --sources: ${findings.length} finding(s) in ${SOURCE_DIRS.length} server-side source directories`);
    }
    return findings.length ? 1 : 0;
  }
  const allowIdx = args.indexOf('--allowlist');
  const here = fileURLToPath(new URL('.', import.meta.url));
  const allowFile = allowIdx >= 0 ? args[allowIdx + 1] : join(here, 'allowlist.txt');
  const positional = args.filter((a, i) => !a.startsWith('--') && (allowIdx < 0 || i !== allowIdx + 1));
  const dist = resolve(positional[0] || 'ui/target/generated-resources/public');
  if (!existsSync(dist) || !statSync(dist).isDirectory()) {
    console.error(`tb-brand-check: no such directory: ${dist} (build the UI first)`);
    return 2;
  }
  const rules = existsSync(allowFile) ? parseAllowlist(readFileSync(allowFile, 'utf8')) : [];
  const { findings, identifiers } = scan(dist, rules);
  const idTotal = [...identifiers.values()].reduce((a, b) => a + b, 0);
  if (json) {
    console.log(JSON.stringify({ dist, findings, identifierCount: idTotal }, null, 2));
  } else {
    for (const f of findings) console.log(`FAIL ${f.rule.padEnd(10)} ${f.file}: "${f.match}"  …${f.context}…`);
    console.log(`tb-brand-check: ${findings.length} finding(s) in ${dist}`);
    console.log(`tb-brand-check: ${idTotal} lower-case "thingsboard" identifier(s) in ${identifiers.size} file(s) (reported, not failing; identifiers, LEDGER tvt_m8_api_identifiers)`);
  }
  return findings.length ? 1 : 0;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  process.exit(main(process.argv));
}
