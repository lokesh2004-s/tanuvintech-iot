// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// M8 helpers: raw translation keys, untranslated en_US strings and clipped controls on a page.
import { Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

const localeDir = join(__dirname, '..', '..', '..', 'ui', 'src', 'assets', 'locale');

function flatten(obj: any, prefix = '', out = new Map<string, string>()): Map<string, string> {
  for (const [k, v] of Object.entries(obj)) {
    const key = prefix ? `${prefix}.${k}` : k;
    if (v !== null && typeof v === 'object') flatten(v, key, out);
    else out.set(key, String(v));
  }
  return out;
}

const en = flatten(JSON.parse(readFileSync(join(localeDir, 'locale.constant-en_US.json'), 'utf8')));
const ta = flatten(JSON.parse(readFileSync(join(localeDir, 'locale.constant-ta_IN.json'), 'utf8')));

/** Every en_US key: a visible line equal to one of them is a raw (untranslated) key. */
export const EN_KEYS = new Set(en.keys());

/**
 * English strings that must not appear once the UI is in Tamil: en_US values of keys that ta_IN translates
 * to something different. Short or placeholder-only strings are left out (they are too likely to be data).
 */
export const UNTRANSLATED_EN = new Set<string>();
for (const [key, enValue] of en) {
  const taValue = ta.get(key);
  if (taValue === undefined || taValue === enValue) continue;
  if (/[{}<]/.test(enValue) || enValue.length < 4 || !/[A-Za-z]{3}/.test(enValue)) continue;
  UNTRANSLATED_EN.add(enValue.trim());
}

export interface LocaleFinding { kind: 'raw-key' | 'english' | 'clipped'; text: string; where: string; }

/** Visible text lines of the page (main content, toolbars, menus, dialogs). */
async function visibleLines(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const out: string[] = [];
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    let node: Node | null;
    while ((node = walker.nextNode())) {
      const text = (node.textContent || '').replace(/\s+/g, ' ').trim();
      if (!text) continue;
      const el = node.parentElement;
      if (!el || el.closest('script,style,noscript,mat-icon,tb-icon,.material-icons,[aria-hidden="true"],code,pre,input,textarea')) continue;
      const style = getComputedStyle(el);
      if (style.visibility === 'hidden' || style.display === 'none') continue;
      const r = el.getBoundingClientRect();
      if (r.width === 0 || r.height === 0) continue;
      out.push(text);
    }
    return out;
  });
}

/** Controls whose label is cut off: buttons, menu items, tabs, side-menu entries, dialog titles, toolbar titles. */
async function clippedControls(page: Page): Promise<LocaleFinding[]> {
  return page.evaluate(() => {
    const sel = [
      '.mdc-button__label', '.mat-mdc-menu-item-text', '.mdc-tab__text-label', 'tb-menu-link .tb-menu-text',
      'tb-menu-toggle .tb-menu-text', '.mat-mdc-dialog-title', 'mat-toolbar h2', '.mat-mdc-button-toggle-label-content',
      '.mdc-list-item__primary-text', '.mat-mdc-option .mdc-list-item__primary-text'
    ].join(',');
    const found: { kind: 'clipped'; text: string; where: string }[] = [];
    for (const el of Array.from(document.querySelectorAll<HTMLElement>(sel))) {
      const r = el.getBoundingClientRect();
      if (r.width === 0 || r.height === 0) continue;
      const text = (el.innerText || '').trim();
      if (!text) continue;
      // Cut off horizontally or vertically by its own box (2 px tolerance for sub-pixel layout).
      if (el.scrollWidth > el.clientWidth + 2 || el.scrollHeight > el.clientHeight + 2) {
        const style = getComputedStyle(el);
        if (style.overflow === 'visible' && style.overflowX === 'visible' && style.overflowY === 'visible'
            && style.textOverflow !== 'ellipsis') {
          // Visible overflow still spills out of the parent control: check the parent box instead.
          const p = el.parentElement;
          if (!p || (p.scrollWidth <= p.clientWidth + 2 && p.scrollHeight <= p.clientHeight + 2)) continue;
        }
        found.push({ kind: 'clipped', text, where: el.className || el.tagName });
      }
    }
    return found;
  });
}

/** Raw keys, English leftovers and clipped controls on the current page. */
export async function localeFindings(page: Page, where: string, allowEnglish: string[] = []): Promise<LocaleFinding[]> {
  const findings: LocaleFinding[] = [];
  const allow = new Set(allowEnglish);
  for (const line of await visibleLines(page)) {
    if (EN_KEYS.has(line) && /[a-z]\.[a-z]/.test(line)) findings.push({ kind: 'raw-key', text: line, where });
    else if (UNTRANSLATED_EN.has(line) && !allow.has(line)) findings.push({ kind: 'english', text: line, where });
  }
  for (const c of await clippedControls(page)) findings.push({ ...c, where: `${where}: ${c.where}` });
  return findings;
}

/** True when the text has Tamil script. */
export const hasTamil = (s: string) => /[஀-௿]/.test(s);
