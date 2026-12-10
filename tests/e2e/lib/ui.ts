// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import { expect, Locator, Page } from '@playwright/test';

/** The open Material dialog (the top-most one). */
export function dialog(page: Page): Locator {
  return page.locator('mat-dialog-container').last();
}

/** The visible "+" button in an entity table header; when it opens a menu, picks {@code menuItem} from it. */
export async function clickTableAdd(page: Page, menuItem?: string): Promise<void> {
  await page.locator('tb-entities-table mat-toolbar button:has(mat-icon:text-is("add"))').filter({ visible: true }).first().click();
  if (menuItem) {
    await page.getByRole('menuitem', { name: menuItem }).click();
  }
}

/** Waits until the entity table finished loading (CE shows a progress bar meanwhile). */
export async function tableLoaded(page: Page): Promise<void> {
  await expect(page.locator('tb-entities-table')).toBeVisible();
  await expect(page.locator('tb-entities-table mat-progress-bar')).toHaveCount(0, { timeout: 30_000 }).catch(() => undefined);
}

export function tableRow(page: Page, text: string): Locator {
  return page.locator('tb-entities-table mat-row', { hasText: text });
}

/** Opens a side-menu link by its visible label. */
export async function openMenu(page: Page, label: string | RegExp): Promise<void> {
  const link = page.locator('tb-side-menu a, tb-side-menu button').filter({ hasText: label }).first();
  await link.click();
}

/** Visible text of every side-menu entry, groups expanded. */
export async function menuLabels(page: Page): Promise<string[]> {
  const toggles = page.locator('tb-side-menu .tb-menu-toggle-list, tb-side-menu tb-menu-toggle button');
  const n = await toggles.count();
  for (let i = 0; i < n; i++) {
    const t = toggles.nth(i);
    if (await t.isVisible() && (await t.getAttribute('aria-expanded')) === 'false') {
      await t.click().catch(() => undefined);
    }
  }
  const texts = await page.locator('tb-side-menu').innerText();
  return texts.split('\n').map(s => s.trim()).filter(Boolean);
}
