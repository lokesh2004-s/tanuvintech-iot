#!/usr/bin/env node
// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Renders the Tanuvintech favicon set from ui/src/assets/tvt/favicon.svg (branding pass 2, M8):
// PNGs at 16, 32, 48, 180 (apple-touch), 192 and 512, and favicon.ico (16/32/48, PNG-encoded entries).
// Uses the Playwright Chromium already installed for the E2E suite:
//   cd tests/e2e && node ../../tools/brand/render-icons.mjs
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { createRequire } from 'node:module';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const require = createRequire(path.join(root, 'tests', 'e2e', 'package.json'));
const { chromium } = require('@playwright/test');

const outDir = path.join(root, 'ui', 'src', 'assets', 'tvt');
const svg = readFileSync(path.join(outDir, 'favicon.svg'), 'utf8');
const sizes = { 'favicon-16.png': 16, 'favicon-32.png': 32, 'favicon-48.png': 48,
  'apple-touch-icon.png': 180, 'icon-192.png': 192, 'icon-512.png': 512 };

/** ICO container with PNG-encoded images (supported by every current browser and Windows Vista+). */
export function buildIco(pngs) {
  const header = Buffer.alloc(6);
  header.writeUInt16LE(0, 0); header.writeUInt16LE(1, 2); header.writeUInt16LE(pngs.length, 4);
  const dir = Buffer.alloc(16 * pngs.length);
  let offset = 6 + dir.length;
  pngs.forEach(({ size, data }, i) => {
    const o = i * 16;
    dir.writeUInt8(size >= 256 ? 0 : size, o); dir.writeUInt8(size >= 256 ? 0 : size, o + 1);
    dir.writeUInt8(0, o + 2); dir.writeUInt8(0, o + 3);
    dir.writeUInt16LE(1, o + 4); dir.writeUInt16LE(32, o + 6);
    dir.writeUInt32LE(data.length, o + 8); dir.writeUInt32LE(offset, o + 12);
    offset += data.length;
  });
  return Buffer.concat([header, dir, ...pngs.map((p) => p.data)]);
}

const browser = await chromium.launch();
const page = await browser.newPage();
const rendered = {};
for (const [file, size] of Object.entries(sizes)) {
  await page.setViewportSize({ width: size, height: size });
  const sized = svg.replace(/width="64" height="64"/, `width="${size}" height="${size}"`);
  await page.setContent(`<html><body style="margin:0;background:transparent">${sized}</body></html>`);
  const data = await page.locator('svg').screenshot({ omitBackground: true });
  writeFileSync(path.join(outDir, file), data);
  rendered[size] = data;
  console.log(`${file} ${data.length} bytes`);
}
await browser.close();
const ico = buildIco([16, 32, 48].map((size) => ({ size, data: rendered[size] })));
writeFileSync(path.join(outDir, 'favicon.ico'), ico);
console.log(`favicon.ico ${ico.length} bytes`);
