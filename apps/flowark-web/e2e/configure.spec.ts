import { expect, test } from '@playwright/test';
import { DEMO, API, decoded, environmentId, get, investigate, open, option, systemId } from './helpers';

const unique = () => `e2e-${Date.now().toString(36)}`;

/** The configuration changes end to end: they are saved by the API and change what Investigate returns. */
test.describe('Configure', () => {
  test('LE-17 a new system limited to staging is a warning row in production and normal in staging', async ({ page, request }) => {
    const name = unique();
    await open(page, '/systems');
    await page.getByRole('button', { name: 'Manual' }).click();
    await page.getByPlaceholder('e.g. refund-svc').fill(name);
    await option(page.getByRole('combobox', { name: 'Platform', exact: true }), 'AWS EKS cluster');
    await page.getByRole('checkbox', { name: 'Deployed in Staging', exact: true }).check();
    await page.getByRole('checkbox', { name: 'Splunk does not apply', exact: true }).check();
    await page.getByRole('button', { name: 'Save and continue' }).click();
    await expect(page.getByText(name)).toBeVisible();

    const id = await systemId(request, name);
    const saved = await get<{ ownEnvironmentIds: number[]; excludedToolIds: number[]; environmentIds: number[] }>(request, `/products/${DEMO}/systems/${id}`);
    const staging = await environmentId(request, 'staging');
    expect(saved.ownEnvironmentIds).toEqual([staging]);
    expect(saved.environmentIds).toEqual([staging]);
    expect(saved.excludedToolIds).toHaveLength(1);

    // production: not deployed
    await investigate(page, { role: 'None', system: name, env: 'Production' });
    await expect(page.getByText(`${name} is not deployed in Production`)).toBeVisible();
    // staging: investigated normally (no tool bound and the default tool Splunk is excluded: no links, not a warning)
    await option(page.getByRole('combobox', { name: 'Environment', exact: true }), 'Staging');
    await page.getByRole('button', { name: 'Investigate' }).click();
    await expect(page.getByText(`${name} is not deployed`)).toHaveCount(0);

    await request.delete(`${API}/products/${DEMO}/systems/${id}`);
  });

  test('LE-23 a tool that does not apply to a system gives it no link of that tool', async ({ page, request }) => {
    const name = unique();
    const eks = (await get<Array<{ id: number; name: string }>>(request, `/products/${DEMO}/platforms`)).find((p) => p.name === 'AWS EKS cluster')!;
    const splunk = (await get<Array<{ id: number; name: string }>>(request, `/products/${DEMO}/tools`)).find((t) => t.name === 'Splunk')!;
    const created = await request.post(`${API}/products/${DEMO}/systems`, { data: { name, platformId: eks.id, type: 'application' } });
    expect(created.status()).toBe(201);
    const id = (await created.json()).id as number;
    // without the exclusion the application gets the product default tool (Splunk)
    await investigate(page, { role: 'None', system: name });
    await expect(page.getByTestId('system-card').getByRole('link', { name: /Open in Splunk/ })).toBeVisible();
    // exclude Splunk for it in the editor
    await open(page, '/systems');
    await page.getByPlaceholder('Search systems').fill(name).catch(() => undefined);
    const row = page.getByRole('row', { name: new RegExp(name) });
    await row.getByRole('button', { name: 'Edit', exact: true }).click();
    await page.getByRole('checkbox', { name: 'Splunk does not apply', exact: true }).check();
    await page.getByRole('button', { name: 'Save and continue' }).click();
    await investigate(page, { role: 'None', system: name });
    await expect(page.getByTestId('system-card').getByRole('link', { name: /Open in Splunk/ })).toHaveCount(0);
    await request.delete(`${API}/products/${DEMO}/systems/${id}`);
  });

  test('LE-21 the topology of one environment dims systems that are not deployed there', async ({ page }) => {
    await open(page, '/workflows');
    await page.getByRole('tab', { name: 'Topology' }).click();
    await option(page.getByRole('combobox', { name: 'Workflow', exact: true }), 'Create Payment');
    await expect(page.locator('[data-node]').first()).toBeVisible();
    await expect(page.locator('[data-deployed="false"]')).toHaveCount(0);
    await option(page.getByRole('combobox', { name: 'Topology environment', exact: true }), 'Development');
    await expect(page.locator('[data-deployed="false"]').first()).toBeVisible();
    await expect(page.getByText('not deployed here').first()).toBeVisible();
  });

  test('the organization Tools tab offers the link options of each vendor and saves the chosen one', async ({ page, request }) => {
    await open(page, '/organizations');
    await page.getByRole('button', { name: /Demo Organization/ }).click();
    await page.getByRole('tab', { name: 'Tools' }).click();
    const splunk = page.getByRole('combobox', { name: 'Splunk is for', exact: true });
    await expect(splunk.locator('option', { hasText: 'APM and traces' })).toHaveCount(0);
    const apm = page.getByRole('combobox', { name: 'Datadog APM is for', exact: true });
    await expect(apm.locator('option', { hasText: 'APM and traces' })).toHaveCount(1);
    const linksOf = async () => (await get<Array<{ name: string; links: string[] }>>(request, `/products/${DEMO}/tools`)).find((t) => t.name === 'Datadog APM')!.links;
    const saveTools = async () => {
      const button = page.getByRole('button', { name: 'Save tool', exact: true });
      await button.click();
      // the step saves its rows one after the other and ignores clicks meanwhile
      await expect(page.getByRole('status').filter({ hasText: 'Saved' }).first()).toBeVisible();
      // the saved tool is read only again
      await expect(button).toBeDisabled();
    };
    // a saved tool is read only until Edit is pressed on its row
    await expect(apm).toBeDisabled();
    try {
      await page.getByRole('button', { name: 'Edit Datadog APM', exact: true }).click();
      await option(apm, 'Monitoring (APM) only');
      await saveTools();
      await expect.poll(linksOf).toEqual(['service', 'problems']);
    } finally {
      // put it back for the other tests
      await page.getByRole('button', { name: 'Edit Datadog APM', exact: true }).click();
      await option(apm, 'APM and traces');
      await saveTools();
      await expect.poll(async () => new Set(await linksOf())).toEqual(new Set(['service', 'trace', 'problems']));
    }
  });

  test('the product definition keeps the new fields when exported and applied again', async ({ request }) => {
    const document = await get<{ tools: Array<{ name: string; links?: string[] }>; systems: Array<{ name: string }> }>(request, `/products/${DEMO}/configuration`);
    expect(document.tools.find((t) => t.name === 'Datadog APM')!.links).toBeTruthy();
    const plan = await request.put(`${API}/products/${DEMO}/configuration?mode=merge&dryRun=true`, { data: document });
    expect(plan.ok()).toBeTruthy();
    expect((await plan.json()).errors).toHaveLength(0);
  });

  test('the dialect catalog lists the vendors', async ({ request }) => {
    const dialects = await get<Array<{ vendor: string; links: string[] }>>(request, '/catalog/dialects');
    expect(dialects.map((d) => d.vendor)).toEqual(expect.arrayContaining(['splunk', 'datadog', 'dynatrace', 'elastic']));
    expect(dialects.find((d) => d.vendor === 'splunk')!.links).toEqual(['log_search']);
    expect(decoded('%41')).toBe('A');
  });
});
