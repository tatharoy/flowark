import { expect, test } from '@playwright/test';
import { DEMO, API, environmentId, get, open, option, systemId } from './helpers';

const unique = () => `e2e_${Date.now().toString(36)}`;

/** Attributes & Tools end to end: what reaches a system, the final query per tool, learning from a sample, saving. */
test.describe('Attributes & Tools', () => {
  test('LE-14 a system shows every value that reaches it, the effective fields and the query per tool', async ({ page }) => {
    await open(page, '/attributes');
    await page.getByRole('tab', { name: 'System attributes & query' }).click();
    await option(page.getByRole('combobox', { name: 'Environment', exact: true }), 'Production');
    await option(page.getByRole('combobox', { name: 'System', exact: true }), 'Payment API');
    const rows = page.getByTestId('attribute-rows');
    await expect(rows).toContainText('kubernetes.namespace');
    await expect(rows).toContainText('platform');
    const effective = page.getByTestId('effective-rows');
    await expect(effective).toContainText('index');
    const queries = page.getByTestId('queries');
    await expect(queries.getByTestId('query-log_search')).toContainText('search');
    await expect(queries).toContainText('Datadog APM');
    await page.getByRole('textbox', { name: 'Identifier value', exact: true }).fill('corr-attr-1');
    await expect(queries.getByTestId('query-log_search').first()).toContainText('corr-attr-1');
  });

  test('values of other environments are marked and a layer can be filtered', async ({ page }) => {
    await open(page, '/attributes');
    await page.getByRole('tab', { name: 'System attributes & query' }).click();
    await option(page.getByRole('combobox', { name: 'Environment', exact: true }), 'Production');
    await option(page.getByRole('combobox', { name: 'System', exact: true }), 'Payment API');
    await expect(page.getByTestId('attribute-rows')).toContainText('other environment');
    await page.getByRole('group', { name: 'Layers' }).getByRole('button', { name: /^system/ }).click();
    await expect(page.getByTestId('attribute-rows').getByRole('row').nth(1)).toContainText('system');
  });

  test('an attribute is added to a system, changes the query, and is removed again', async ({ page, request }) => {
    const field = unique();
    await open(page, '/attributes');
    await page.getByRole('tab', { name: 'System attributes & query' }).click();
    await option(page.getByRole('combobox', { name: 'Environment', exact: true }), 'Production');
    await option(page.getByRole('combobox', { name: 'System', exact: true }), 'Payment API');
    await expect(page.getByTestId('attribute-rows')).toBeVisible();
    await page.getByRole('button', { name: 'Add attribute' }).click();
    await page.getByRole('textbox', { name: 'Field name', exact: true }).fill(field);
    await page.getByRole('textbox', { name: 'Field value', exact: true }).fill('v1');
    await page.getByRole('button', { name: 'Add attribute' }).last().click();
    const row = page.getByTestId('attribute-rows').getByRole('row', { name: new RegExp(field) });
    await expect(row).toBeVisible();
    await expect(page.getByTestId('queries').getByTestId('query-log_search').first()).toContainText(`${field}="v1"`);
    // it is stored by the API
    const id = await systemId(request, 'Payment API');
    const prod = await environmentId(request, 'production');
    const view = await get<{ rows: Array<{ name: string; value: string }> }>(request, `/products/${DEMO}/systems/${id}/attributes?environmentId=${prod}`);
    expect(view.rows.some((r) => r.name === field && r.value === 'v1')).toBe(true);
    // edit its value
    await row.getByRole('button', { name: 'Edit' }).click();
    await row.getByRole('textbox', { name: 'New value', exact: true }).fill('v2');
    await row.getByRole('button', { name: 'Save' }).click();
    await expect(page.getByTestId('queries').getByTestId('query-log_search').first()).toContainText(`${field}="v2"`);
    // remove it
    await page.getByTestId('attribute-rows').getByRole('row', { name: new RegExp(field) }).getByRole('button', { name: 'Remove' }).click();
    await expect(page.getByTestId('attribute-rows').getByRole('row', { name: new RegExp(field) })).toHaveCount(0);
    const after = await get<{ rows: Array<{ name: string }> }>(request, `/products/${DEMO}/systems/${id}/attributes?environmentId=${prod}`);
    expect(after.rows.some((r) => r.name === field)).toBe(false);
  });

  test('LE-48 fields are learned from a pasted sample, confirmed and saved on the right objects', async ({ page, request }) => {
    const field = unique();
    await open(page, '/attributes');
    await option(page.getByRole('combobox', { name: 'System', exact: true }), 'Payment API');
    await page.getByRole('textbox', { name: 'Sample', exact: true }).fill(`level=INFO service=payment-api correlationId=abc-123 ${field}=value-1 kubernetes.cluster=aks-e2e`);
    await page.getByRole('button', { name: 'Find the fields' }).click();
    const table = page.getByTestId('learn-rows');
    await expect(table).toContainText('correlationId');
    await expect(table.locator('tr[data-status="ignored"]')).toHaveCount(1);
    // the cluster goes to the platform of the chosen system, the service to the system
    await expect(table.getByRole('row', { name: /kubernetes.cluster/ }).getByLabel(/Saved on for/)).toContainText('Platform: ');
    await expect(table.getByRole('row', { name: /service=payment-api/ }).getByLabel(/Saved on for/)).toHaveValue(/^system:/);
    await page.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByRole('status')).toContainText('Saved');
    const id = await systemId(request, 'Payment API');
    const prod = await environmentId(request, 'production');
    const view = await get<{ rows: Array<{ name: string; value: string; layer: string; ownerType: string; ownerId: number }> }>(request, `/products/${DEMO}/systems/${id}/attributes?environmentId=${prod}`);
    expect(view.rows.some((r) => r.name === field && r.layer === 'system')).toBe(true);
    expect(view.rows.some((r) => r.name === 'kubernetes.cluster' && r.value === 'aks-e2e' && r.layer === 'platform')).toBe(true);
    // clean up what the test saved
    const mine = view.rows.filter((r) => r.name === field || (r.name === 'kubernetes.cluster' && r.value === 'aks-e2e'));
    const removed = await request.post(`${API}/products/${DEMO}/attributes/changes`, {
      data: { changes: mine.map((r) => ({ action: 'remove', ownerType: r.ownerType, ownerId: r.ownerId, name: r.name, binding: 'any' })) },
    });
    expect((await removed.json()).applied).toBe(true);
  });

  test('an empty sample cannot be sent', async ({ page }) => {
    await open(page, '/attributes');
    await expect(page.getByRole('button', { name: 'Find the fields' })).toBeDisabled();
  });

  test('the API refuses a change that is not valid and writes nothing', async ({ request }) => {
    const bad = await request.post(`${API}/products/${DEMO}/attributes/changes`, {
      data: { changes: [{ action: 'set', ownerType: 'system', ownerId: 99999, name: 'x', value: 'y' }] },
    });
    expect(bad.ok()).toBeTruthy();
    const plan = await bad.json();
    expect(plan.valid).toBe(false);
    expect(plan.applied).toBe(false);
    expect(plan.errors[0].path).toBe('/changes/0');
  });
});
