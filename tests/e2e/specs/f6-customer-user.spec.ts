// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// F6 Customer + user with roles (docs/discovery/FLOWS.md F6; LEDGER L243, L016, L049, L050, L077–L079, L119–L121,
// L124, L128, L190, L191). D11: Tenant -> Customer ownership only, no entity groups, no roles page.
// Runs against `docker compose up` (deploy/docker-compose.yml).
import { expect, test } from '@playwright/test';
import { activate, Api, BASE_URL, createTenantWithAdmin, newPassword, runTag, TenantAdmin, uiLogin } from '../lib/api';
import { clickTableAdd, dialog, menuLabels, tableLoaded, tableRow } from '../lib/ui';

test.describe.configure({ mode: 'serial' });

let admin: TenantAdmin;
const tag = runTag();
const customerTitle = `E2E Customer ${tag}`;
const userEmail = `e2e-user-${tag}@example.com`;
const deviceName = `e2e-cust-device-${tag}`;
let activationLink = '';
let otherDeviceId = '';

test.beforeAll(async () => {
  admin = await createTenantWithAdmin(tag);
  // a device to assign, so the customer user's role (read-only, own devices only) can be seen
  const api = await Api.login(admin.email, admin.password);
  await api.post('/api/device', { name: deviceName, type: 'default' });
  const other = await api.post('/api/device', { name: `e2e-other-device-${tag}`, type: 'default' });
  otherDeviceId = other.id.id;
  await api.dispose();
});

test('customer: validation, create, details drawer (L016, L049, L077)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  const labels = await menuLabels(page);
  expect(labels.some(l => l === 'Roles'), 'no Roles page (PE RBAC is OUT)').toBeFalsy();

  await page.goto('/customers');
  await tableLoaded(page);
  await clickTableAdd(page);
  const dlg = dialog(page);
  await expect(dlg.getByText('Add customer')).toBeVisible();
  const add = dlg.getByRole('button', { name: /^Add$/ });
  // title is required; a malformed email is rejected
  await expect(add).toBeDisabled();
  const title = dlg.locator('input[formcontrolname="title"]');
  await title.fill('x');
  await title.fill('');
  await title.blur();
  await expect(dlg.getByText('Title is required.')).toBeVisible();
  await title.fill(customerTitle);
  const email = dlg.locator('input[formcontrolname="email"]');
  await email.fill('not-an-email');
  await email.blur();
  await expect(dlg.getByText(/Invalid email format/)).toBeVisible();
  await expect(add).toBeDisabled();
  await email.fill(`customer-${tag}@example.com`);
  await expect(add).toBeEnabled();
  await add.click();
  await expect(dlg).toBeHidden();
  await expect(tableRow(page, customerTitle)).toBeVisible();

  await tableRow(page, customerTitle).click();
  const drawer = page.locator('tb-entity-details-panel');
  await expect(drawer.getByText(customerTitle).first()).toBeVisible();
  for (const tab of ['Details', 'Attributes', 'Relations', 'Audit logs']) {
    await expect(drawer.getByRole('tab', { name: tab })).toBeVisible();
  }
});

test('customer user: create with activation link, assign a device (L119, L121, L050)', async ({ page }) => {
  await uiLogin(page, admin.email, admin.password);
  await page.goto('/customers');
  await tableLoaded(page);
  // "Manage customer users" row action
  const row = tableRow(page, customerTitle);
  await row.locator('button:has(tb-icon:text-is("account_circle"))').filter({ visible: true }).first().click();
  await page.waitForURL(/\/customers\/[^/]+\/users/);
  await tableLoaded(page);
  await expect(page.getByText('No users found')).toBeVisible();

  await clickTableAdd(page);
  const dlg = dialog(page);
  await expect(dlg.getByText('Add user')).toBeVisible();
  const add = dlg.getByRole('button', { name: /^Add$/ });
  const email = dlg.locator('input[formcontrolname="email"]');
  await email.fill('broken@');
  await email.blur();
  await expect(dlg.getByText(/Invalid email format/)).toBeVisible();
  await expect(add).toBeDisabled();
  await email.fill(userEmail);
  await dlg.locator('input[formcontrolname="firstName"]').fill('Erin');
  await dlg.locator('input[formcontrolname="lastName"]').fill('Example');
  // Activation method: display activation link (default)
  await expect(dlg.getByLabel('Activation method')).toContainText('Display activation link');
  await add.click();

  const linkDlg = dialog(page);
  await expect(linkDlg.getByText('User activation link')).toBeVisible();
  const linkText = await linkDlg.locator('pre code').first().innerText();
  activationLink = linkText.trim();
  expect(activationLink).toContain('activateToken=');
  expect(new URL(activationLink).origin, 'the link opens on this server, port included').toBe(new URL(BASE_URL).origin);
  await linkDlg.getByRole('button', { name: /^OK$|^Ok$|^Close$/ }).click();
  await expect(tableRow(page, userEmail)).toBeVisible();

  // assign one device to the customer from the Devices page
  await page.goto('/entities/devices');
  await tableLoaded(page);
  const devRow = tableRow(page, deviceName);
  await devRow.locator('button:has(tb-icon:text-is("assignment_ind"))').filter({ visible: true }).first().click();
  const assign = dialog(page);
  await assign.locator('tb-entity-autocomplete input').fill(customerTitle);
  await page.getByRole('option', { name: customerTitle }).click();
  await assign.getByRole('button', { name: /^Assign$/ }).click();
  await expect(assign).toBeHidden();
  await expect(tableRow(page, deviceName)).toContainText(customerTitle);
});

test('customer user signs in and sees only their customer\'s devices, read-only (F6 roles)', async ({ page }) => {
  const password = newPassword();
  await activate(activationLink, password);
  await uiLogin(page, userEmail, password);
  const labels = await menuLabels(page);
  expect(labels).toContain('Devices');
  for (const hidden of ['Customers', 'Device profiles', 'Rule chains', 'Gateways']) {
    expect(labels.includes(hidden), `customer user has no ${hidden}`).toBeFalsy();
  }
  await page.goto('/entities/devices');
  await tableLoaded(page);
  await expect(tableRow(page, deviceName)).toBeVisible();
  await expect(tableRow(page, `e2e-other-device-${tag}`)).toHaveCount(0);
  // no add button for a customer user
  await expect(page.locator('tb-entities-table mat-toolbar button:has(mat-icon:text-is("add"))').filter({ visible: true })).toHaveCount(0);

  // and the API agrees: the tenant's other device is not reachable for this customer user
  const api = await Api.login(userEmail, password);
  const res = await api.ctx.get(`/api/device/${otherDeviceId}`);
  expect([403, 404]).toContain(res.status());
  await api.dispose();
});