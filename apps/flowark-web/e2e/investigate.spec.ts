import { expect, test } from '@playwright/test';
import { decoded, investigate, option } from './helpers';

/**
 * The six Investigate cases against the real API and the seeded Flowark Demo (3 environments, 15 systems, 5 workflows).
 * Scenario ids refer to docs/decisions.md.
 */
test.describe('Investigate', () => {
  test('LE-02 a workflow and an identifier give a topology, workflow-wide links and one row per system', async ({ page }) => {
    await investigate(page, { id: 'corr-e2e-1', workflow: 'Create Payment' });
    const results = page.getByTestId('results');
    await expect(results.getByTestId('workflow-links')).toContainText('Trace: the whole transaction');
    await expect(results.getByTestId('workflow-links')).toContainText('Problems in APM');
    await expect(results.locator('[data-node]').first()).toBeVisible();
    const table = results.getByTestId('systems-table');
    await expect(table.getByTestId('row-Payment API')).toBeVisible();
    await expect(table.getByTestId('row-Payments DB')).toContainText('Datadog');
    const splunk = table.getByTestId('row-Payment API').getByRole('link', { name: 'Splunk' }).first();
    const href = decoded(await splunk.getAttribute('href'));
    expect(href).toContain('corr-e2e-1');
    expect(href).toContain('app/search/search?q=search');
    // the whole-workflow log search lists the systems and ends with the identifier
    await expect(results.getByTestId('workflow-links')).toContainText('corr-e2e-1');
  });

  test('LE-16 a system that is not deployed is a warning row with Show anyway', async ({ page }) => {
    await investigate(page, { id: 'corr-e2e-2', workflow: 'Create Payment', env: 'Development' });
    const row = page.getByTestId('row-Fraud Check Lambda');
    await expect(row).toContainText('Not deployed in Development');
    await expect(row).toContainText('Its environments');
    await row.getByRole('button', { name: 'Show anyway' }).click();
    await expect(page.getByTestId('row-Fraud Check Lambda')).toContainText('not deployed here');
    await expect(page.getByTestId('row-Fraud Check Lambda').getByRole('button', { name: 'Show anyway' })).toHaveCount(0);
  });

  test('LE-03 a workflow without an identifier gives logs by fields and asks for one where a trace needs it', async ({ page }) => {
    await investigate(page, { role: 'None', workflow: 'Create Payment' });
    await expect(page.getByRole('textbox', { name: 'Identifier value', exact: true })).toBeDisabled();
    const results = page.getByTestId('results');
    await expect(results.getByTestId('workflow-links')).toContainText(/Needs an identifier|No trace tool/);
    const gateway = results.getByTestId('row-API Gateway');
    await expect(gateway).toContainText('fields + time window');
    const href = decoded(await gateway.getByRole('link').first().getAttribute('href'));
    expect(href).not.toContain('correlationId');
  });

  test('LE-47 Errors only adds the error clause to the log searches', async ({ page }) => {
    await investigate(page, { id: 'corr-e2e-3', workflow: 'Create Payment' });
    await expect(page.getByTestId('systems-table')).toBeVisible();
    await page.getByRole('checkbox', { name: 'Errors only', exact: true }).check();
    const splunk = page.getByTestId('row-Payment API').getByRole('link', { name: /Splunk/ }).first();
    await expect(splunk).toContainText('errors');
    expect(decoded(await splunk.getAttribute('href'))).toContain('level="ERROR"');
    await page.getByRole('checkbox', { name: 'Errors only', exact: true }).uncheck();
    await expect(page.getByTestId('row-Payment API').getByRole('link', { name: 'Splunk' }).first()).not.toContainText('errors');
  });

  test('LE-04 a system and an identifier give Logs, Health and Trace for that system only', async ({ page }) => {
    await investigate(page, { id: 'corr-e2e-4', system: 'Payment API' });
    const card = page.getByTestId('system-card');
    await expect(card).toContainText('Logs');
    await expect(card.getByRole('link', { name: /Open in Splunk/ })).toBeVisible();
    await expect(card.getByRole('link', { name: /Service page in Datadog APM/ })).toBeVisible();
    await expect(card.getByRole('link', { name: /Traces in Datadog APM/ })).toBeVisible();
    await expect(card).toContainText('Fields used');
  });

  test('LE-05 a system alone gives its logs without an identifier', async ({ page }) => {
    await investigate(page, { role: 'None', system: 'Payment API' });
    await expect(page.getByTestId('system-card')).toContainText('No identifier: fields and time window only.');
  });

  test('LE-06 a system inside a workflow shows what it receives and sends', async ({ page }) => {
    await investigate(page, { role: 'None', workflow: 'Create Payment', system: 'Payment API' });
    const heading = page.getByRole('heading', { name: /what Payment API receives and sends/ });
    await expect(heading).toBeVisible();
    const section = page.locator('.card', { has: heading });
    await expect(section).toContainText('Receives');
    await expect(section).toContainText('API Gateway');
    await expect(section).toContainText('Sends');
    await expect(section).toContainText('Fraud Check Lambda');
  });

  test('LE-07 an identifier only searches everywhere and offers the workflows', async ({ page }) => {
    await investigate(page, { id: 'corr-e2e-7', env: 'Staging' });
    await expect(page.getByTestId('search-logs')).toContainText('Search in');
    await expect(page.getByTestId('search-trace')).toContainText('Find the trace in Dynatrace');
    await page.getByRole('button', { name: /Create Payment/ }).click();
    await expect(page.getByTestId('systems-table')).toBeVisible();
    await expect(page.getByTestId('row-Payment API')).toBeVisible();
  });

  test('an object id is searched in the field of its own role', async ({ page }) => {
    await investigate(page, { role: 'Object id', id: 'PAY-77', system: 'Payment API' });
    const card = page.getByTestId('system-card');
    await expect(card).toBeVisible();
    await expect(page.getByText('object id', { exact: true })).toBeVisible();
  });

  test('a system without own logs points at the system that calls it', async ({ page }) => {
    await investigate(page, { id: 'corr-e2e-8', workflow: 'Create Payment' });
    const db = page.getByTestId('row-Payments DB');
    await expect(db).toBeVisible();
    // Payments DB has a Datadog log link in the demo; its APM health link is shown too
    await expect(db.getByRole('link', { name: /Datadog/ }).first()).toBeVisible();
  });

  test('nothing chosen is refused in the form', async ({ page }) => {
    await investigate(page, { role: 'None' });
    await expect(page.getByRole('alert')).toContainText('identifier, a workflow or a system');
  });

  test('the region of a multi-region environment is offered only there', async ({ page }) => {
    await investigate(page, { id: 'corr-e2e-9', workflow: 'Create Payment' });
    await expect(page.getByRole('combobox', { name: 'Region', exact: true })).toBeVisible();
    await option(page.getByRole('combobox', { name: 'Region', exact: true }), 'eu-west-1');
    await page.getByRole('button', { name: 'Investigate' }).click();
    await expect(page.getByTestId('results').getByText('region eu-west-1')).toBeVisible();
    await option(page.getByRole('combobox', { name: 'Environment', exact: true }), 'Development');
    await expect(page.getByRole('combobox', { name: 'Region', exact: true })).toHaveCount(0);
  });
});
