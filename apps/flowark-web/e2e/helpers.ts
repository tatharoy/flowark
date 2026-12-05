import { expect, type APIRequestContext, type Locator, type Page } from '@playwright/test';

export const API = `http://localhost:${process.env.E2E_API_PORT ?? '8081'}/api/v1`;
export const DEMO = 1; // "Flowark Demo", the first seeded product

export async function option(select: Locator, label: string) {
  await select.selectOption({ label });
}

/** Opens a screen and waits for the product picker, so the product data is loaded. */
export async function open(page: Page, path: string) {
  await page.goto(path);
  await expect(page.getByRole('combobox', { name: 'Product', exact: true })).toBeVisible();
}

export async function investigate(page: Page, fields: { role?: string; id?: string; workflow?: string; system?: string; env?: string }) {
  await open(page, '/investigate?mode=fields');
  await expect(page.getByRole('combobox', { name: 'Workflow', exact: true }).locator('option', { hasText: 'Create Payment' })).toHaveCount(1);
  if (fields.role) await option(page.getByRole('combobox', { name: 'Identifier type', exact: true }), fields.role);
  if (fields.id) await page.getByRole('textbox', { name: 'Identifier value', exact: true }).fill(fields.id);
  if (fields.workflow) await option(page.getByRole('combobox', { name: 'Workflow', exact: true }), fields.workflow);
  if (fields.system) await option(page.getByRole('combobox', { name: 'System', exact: true }), fields.system);
  await option(page.getByRole('combobox', { name: 'Environment', exact: true }), fields.env ?? 'Production');
  await page.getByRole('button', { name: 'Investigate' }).click();
}

export async function get<T = unknown>(request: APIRequestContext, path: string): Promise<T> {
  const response = await request.get(`${API}${path}`);
  expect(response.ok(), `GET ${path}`).toBeTruthy();
  return response.json() as Promise<T>;
}

export async function environmentId(request: APIRequestContext, name: string): Promise<number> {
  const envs = await get<Array<{ id: number; name: string; label?: string }>>(request, `/products/${DEMO}/environments`);
  return envs.find((e) => e.name === name || e.label === name)!.id;
}

export async function systemId(request: APIRequestContext, name: string): Promise<number> {
  const page = await get<{ content: Array<{ id: number; name: string }> }>(request, `/products/${DEMO}/systems?size=200`);
  return page.content.find((s) => s.name === name)!.id;
}

/** The decoded text of a link, to look for what it searches. */
export const decoded = (href: string | null) => decodeURIComponent(href ?? '');

/** Opens a Systems or Workflows row's actions menu and presses one of its actions (Edit, Edit as JSON, Delete). */
export async function rowAction(row: import('@playwright/test').Locator, action: string) {
  await row.getByRole('button', { name: /^Actions for / }).click();
  await row.getByRole('button', { name: action, exact: true }).click();
}
