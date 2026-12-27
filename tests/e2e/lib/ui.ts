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

/**
 * Page-mode tables with a text add button (M7 Calculated fields, Alarm rules): clicks "{@code buttonLabel}" and, when
 * it opens a menu, picks {@code menuItem}.
 */
export async function clickPageAdd(page: Page, buttonLabel: string, menuItem?: string): Promise<void> {
  await page.getByRole('button', { name: buttonLabel }).filter({ visible: true }).first().click();
  if (menuItem) {
    await page.getByRole('menuitem', { name: menuItem }).click();
  }
}

/** Opens a mat-select and picks the visible option whose text matches. */
export async function pickOption(page: Page, select: Locator, option: string | RegExp): Promise<void> {
  await select.click();
  await page.locator('mat-option').filter({ hasText: option }).filter({ visible: true }).first().click();
}

/** tb-entity-select inside {@code scope} (M7 calculated-field and alarm-rule dialogs): entity type, then the entity by name. */
export async function pickEntity(page: Page, scope: Locator, typeLabel: string, name: string): Promise<void> {
  const entitySelect = scope.locator('tb-entity-select');
  await pickOption(page, entitySelect.locator('mat-select').first(), new RegExp(`^\\s*${typeLabel}\\s*$`));
  const input = entitySelect.locator('tb-entity-autocomplete input');
  await input.click();
  await input.fill(name);
  await page.locator('mat-option').filter({ hasText: name }).filter({ visible: true }).first().click();
}

export function tableRow(page: Page, text: string): Locator {
  return page.locator('tb-entities-table mat-row', { hasText: text });
}

/** Opens a page from the top menu by its visible label, whichever area holds it. */
export async function openMenu(page: Page, label: string | RegExp): Promise<void> {
  const entry = page.locator('tvt-nav a').filter({ hasText: label }).first();
  const areas = page.locator('tvt-nav button.tvt-area');
  for (let i = 0; i < await areas.count() && !(await entry.isVisible()); i++) {
    await areas.nth(i).click();
  }
  await entry.click();
}

/** Visible text of every navigation entry: the bar, then the pages of each area (one area is open at a time). */
export async function menuLabels(page: Page): Promise<string[]> {
  const lines = async (selector: string) => (await page.locator(selector).innerText()).split('\n').map(s => s.trim()).filter(Boolean);
  const labels = new Set(await lines('tvt-nav .tvt-areas'));
  const areas = page.locator('tvt-nav button.tvt-area');
  for (let i = 0; i < await areas.count(); i++) {
    await areas.nth(i).click();
    await expect(areas.nth(i)).toHaveAttribute('aria-expanded', 'true');
    (await lines('tvt-nav .tvt-panel')).forEach(label => labels.add(label));
  }
  await page.keyboard.press('Escape');
  return [...labels];
}
