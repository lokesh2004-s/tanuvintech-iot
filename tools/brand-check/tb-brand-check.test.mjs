// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { parseAllowlist, scan, scanSources, SOURCE_DIRS } from './tb-brand-check.mjs';

const script = fileURLToPath(new URL('./tb-brand-check.mjs', import.meta.url));
const dist = (files) => {
  const dir = mkdtempSync(join(tmpdir(), 'brand-'));
  for (const [name, body] of Object.entries(files)) {
    mkdirSync(join(dir, name, '..'), { recursive: true });
    writeFileSync(join(dir, name), body);
  }
  return dir;
};

test('clean bundle passes and only reports identifiers', () => {
  const { findings, identifiers } = scan(dist({ 'main.js': 'const api="/api/thingsboard/x";document.title="Tanuvintech"' }));
  assert.equal(findings.length, 0);
  assert.equal(identifiers.get('main.js'), 1);
});

test('product name, domains and powered-by fail', () => {
  const { findings } = scan(dist({
    'index.html': '<title>ThingsBoard</title>',
    'a/b.js': 'x="THINGSBOARD";y="https://thingsboard.io/docs";z="Powered by Foo"',
    'c.json': '{"t":"Things Board","s":"shared, powered by Tanuvintech"}',
  }));
  assert.deepEqual(findings.map((f) => f.rule).sort(), ['domain', 'name', 'name', 'name', 'powered-by']);
});

test('upstream logo is caught by hash and by name', () => {
  const { findings } = scan(dist({ 'assets/x.svg': '<svg/>', 'thingsboard.ico': 'not the real icon' }));
  assert.equal(findings.length, 1);
  assert.equal(findings[0].rule, 'logo');
});

test('legal notices are exempt', () => {
  const { findings } = scan(dist({ '3rdpartylicenses.txt': 'ThingsBoard', 'NOTICE.txt': 'ThingsBoard' }));
  assert.equal(findings.length, 0);
});

test('upstream SPDX copyright header lines are exempt, other mentions in the same file are not', () => {
  const { findings } = scan(dist({
    'index.html': '<!--\n    SPDX-FileCopyrightText: Copyright The Thingsboard Authors\n-->\n<title>Thingsboard</title>',
    'a.css': '/*\n * SPDX-FileCopyrightText: Copyright The Thingsboard Authors\n */',
    'b.js': '// SPDX-FileCopyrightText: Copyright The Thingsboard Authors\nx="Copyright The Thingsboard team"',
  }));
  assert.deepEqual(findings.map((f) => f.file).sort(), ['b.js', 'index.html']);
});

test('allowlist needs a reason and suppresses only matching text', () => {
  assert.throws(() => parseAllowlist('main\\.js foo'), /reason/);
  const rules = parseAllowlist('^main\\.js$ ThingsBoard\\sIoT\\sGateway # third-party product name in a connector list');
  const { findings } = scan(dist({ 'main.js': 'a="ThingsBoard IoT Gateway";b="ThingsBoard"' }), rules);
  assert.equal(findings.length, 1);
});

test('CLI exit codes', () => {
  assert.equal(spawnSync(process.execPath, [script, dist({ 'i.html': 'ok' })]).status, 0);
  assert.equal(spawnSync(process.execPath, [script, dist({ 'i.html': 'ThingsBoard' })]).status, 1);
  assert.equal(spawnSync(process.execPath, [script, join(tmpdir(), 'does-not-exist-tvt')]).status, 2);
});

test('server-side sources: .ftl and .properties are scanned, paths carry the source prefix (M8)', () => {
  const dir = dist({
    'activation.ftl': '<#-- SPDX-FileCopyrightText: Copyright The Thingsboard Authors -->\n<h2>Activate your Thingsboard account</h2>',
    'messages.properties': 'activation.subject=Your account on ThingsBoard',
  });
  const { findings } = scan(dir, [], { extraText: /\.(?:ftl|properties)$/i, prefix: 'templates/' });
  assert.deepEqual(findings.map((f) => f.file).sort(), ['templates/activation.ftl', 'templates/messages.properties']);
  assert.equal(findings.length, 2, 'the upstream SPDX copyright line stays exempt');
});

test('shipped email templates, server data and nginx pages are clean (M8)', () => {
  const root = fileURLToPath(new URL('../../', import.meta.url));
  assert.ok(SOURCE_DIRS.some((d) => d.endsWith('templates')) && SOURCE_DIRS.includes('deploy/nginx/errors'));
  const rules = parseAllowlist(readFileSync(new URL('./allowlist.txt', import.meta.url), 'utf8'));
  const { findings } = scanSources(root, rules);
  assert.deepEqual(findings, []);
});