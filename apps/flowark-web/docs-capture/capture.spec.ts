import { mkdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, test, type APIRequestContext, type Locator, type Page } from '@playwright/test';
import { API, investigate, open, option } from '../e2e/helpers';

/**
 * Walks every step the documentation describes, in the real app against a fresh API with the demo seed, and saves the
 * screenshots the docs use (light and dark) into docs/site-src/images. A step that fails stops the run, so a guide
 * whose screens changed is caught here before the docs are rebuilt.
 *
 *   npm run docs:capture        (see playwright.docs.config.ts for the servers it needs)
 *
 * The walkthrough creates the "Acme Retail" organization and its "Checkout" product exactly as the guide tells the
 * reader to, then removes them, so it can be run again on the same API.
 */
const OUT = resolve(process.cwd(), '../../docs/site-src/images');
mkdirSync(OUT, { recursive: true });

async function shot(page: Page, name: string, target?: Locator) {
  for (const scheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme: scheme });
    await page.waitForTimeout(250);
    const path = `${OUT}/${name}.${scheme}.png`;
    if (target) await target.screenshot({ path, animations: 'disabled' });
    else await page.screenshot({ path, animations: 'disabled' });
  }
  await page.emulateMedia({ colorScheme: 'light' });
}

/**
 * A tall shot of the main column (no sidebar), from its top down to the given element. The app scrolls inside its
 * main column, so the window is made tall enough for the whole column first, then restored.
 */
async function tallShot(page: Page, name: string, last: Locator) {
  const size = page.viewportSize()!;
  await page.setViewportSize({ width: size.width, height: 3200 });
  await page.waitForTimeout(400);
  const main = (await page.locator('main').first().boundingBox())!;
  const end = (await last.boundingBox())!;
  const clip = { x: main.x, y: main.y, width: main.width, height: Math.min(end.y + end.height - main.y + 20, 3200 - main.y) };
  for (const scheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme: scheme });
    await page.waitForTimeout(250);
    await page.screenshot({ path: `${OUT}/${name}.${scheme}.png`, clip, animations: 'disabled' });
  }
  await page.emulateMedia({ colorScheme: 'light' });
  await page.setViewportSize(size);
}

const ORG = 'Acme Retail';
const PRODUCT = 'Checkout';

test.describe.configure({ mode: 'serial' });
test.use({ viewport: { width: 1360, height: 860 } });

/** Removes the walkthrough's organization and product, so the run can start again on the same API. */
async function cleanUp(request: APIRequestContext) {
  const json = async <T,>(path: string) => (await (await request.get(`${API}${path}`)).json()) as T;
  for (const p of (await json<Array<{ id: number; name: string }>>('/products')).filter((x) => x.name === PRODUCT)) {
    for (const w of (await json<{ content: Array<{ id: number }> }>(`/products/${p.id}/workflows?size=200`)).content) await request.delete(`${API}/products/${p.id}/workflows/${w.id}`);
    for (const x of (await json<{ content: Array<{ id: number }> }>(`/products/${p.id}/systems?size=200`)).content) await request.delete(`${API}/products/${p.id}/systems/${x.id}`);
    for (const x of await json<Array<{ id: number }>>(`/products/${p.id}/platforms`)) await request.delete(`${API}/products/${p.id}/platforms/${x.id}`);
    await request.delete(`${API}/products/${p.id}`);
  }
  for (const o of (await json<Array<{ id: number; name: string }>>('/organizations')).filter((x) => x.name === ORG)) {
    for (const kind of ['platforms', 'tools', 'environments']) {
      for (const i of await json<Array<{ id: number }>>(`/organizations/${o.id}/${kind}`)) await request.delete(`${API}/organizations/${o.id}/${kind}/${i.id}`);
    }
    await request.delete(`${API}/organizations/${o.id}`);
  }
}

test.beforeAll(async ({ request }) => cleanUp(request));
test.afterAll(async ({ request }) => cleanUp(request));

test('investigate: the form and the three modes on the demo product', async ({ page }) => {
  await open(page, '/investigate');
  await expect(page.getByRole('combobox', { name: 'Workflow', exact: true }).locator('option', { hasText: 'Create Payment' })).toHaveCount(1);
  await shot(page, 'investigate-form');

  await investigate(page, { id: 'corr-7f3a9c21', workflow: 'Create Payment' });
  await expect(page.getByTestId('workflow-links')).toBeVisible();
  await shot(page, 'investigate-mode-a');
  await tallShot(page, 'investigate-mode-a-full', page.getByTestId('systems-table'));

  await investigate(page, { id: 'corr-7f3a9c21' });
  await expect(page.getByRole('link', { name: /Splunk|Datadog/ }).first()).toBeVisible();
  await shot(page, 'investigate-mode-b');

  await investigate(page, { role: 'None', workflow: 'Create Payment' });
  await expect(page.getByTestId('row-Payment API')).toBeVisible();
  await shot(page, 'investigate-mode-c');
});

test('Data export: where the data is, the script preview and the loading steps', async ({ page }) => {
  await open(page, '/export');
  await expect(page.getByRole('heading', { name: 'Where your data is now' })).toBeVisible();
  await expect(page.getByText(/stored in memory/i).first()).toBeVisible();
  await shot(page, 'export-page');
  await page.getByRole('radio', { name: /MySQL and variants/ }).check();
  await page.getByRole('radio', { name: /Schema and data/ }).check();
  await page.getByRole('button', { name: 'Preview script' }).click();
  await expect(page.getByRole('heading', { name: 'Rows per table' })).toBeVisible();
  await expect(page.getByLabel('Script preview')).toContainText('-- Flowark data export');
  await shot(page, 'export-preview');
  await page.getByRole('button', { name: 'How do I load it?' }).click();
  await expect(page.getByTestId('loading-title')).toContainText('MySQL');
  await shot(page, 'export-loading');
});

test('organization: create it, its environments, a tool and a shared platform', async ({ page }) => {
  await open(page, '/organizations');
  await shot(page, 'org-list');

  await page.getByRole('button', { name: 'New organization' }).click();
  await page.getByRole('textbox', { name: 'New organization name', exact: true }).fill(ORG);
  await page.getByRole('button', { name: 'Create organization' }).click();
  await expect(page.getByRole('heading', { name: ORG })).toBeVisible();

  const envs: Array<[string, string]> = [['dev', 'Development'], ['test', 'Test'], ['prod', 'Production']];
  for (const [name, label] of envs) {
    await page.getByRole('button', { name: '+ Add environment' }).click();
    const form = page.getByLabel('Environment form');
    await form.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
    await form.getByRole('textbox', { name: 'Label', exact: true }).fill(label);
    if (name === 'prod') await shot(page, 'org-environment-form', form);
    await form.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByRole('row', { name: new RegExp(label) })).toBeVisible();
  }
  await shot(page, 'org-environments');

  await page.getByRole('tab', { name: 'Tools' }).click();
  await expect(page.getByText(/No tools yet/)).toBeVisible();
  await shot(page, 'org-tools-empty');
  await page.getByRole('button', { name: /Add another tool/ }).click();
  await page.getByRole('combobox', { name: 'Vendor', exact: true }).selectOption('splunk');
  await page.getByRole('textbox', { name: 'Splunk default address', exact: true }).fill('https://splunk.acme.example');
  const configure = page.getByLabel('Configure a tool');
  await configure.getByText('Production and non-production', { exact: true }).click();
  await configure.getByRole('textbox', { name: 'Production address', exact: true }).fill('https://splunk.acme.example');
  await configure.getByRole('textbox', { name: 'Non-production address', exact: true }).fill('https://splunk-np.acme.example');
  await shot(page, 'org-tools');
  await shot(page, 'org-tool-configure', configure);
  await page.getByRole('button', { name: 'Save tool', exact: true }).click();
  await expect(page.getByText('Saved').first()).toBeVisible();

  await page.getByRole('tab', { name: 'Platforms' }).click();
  await page.getByRole('button', { name: 'Manual' }).click();
  const form = page.getByLabel('Add platform');
  await form.getByRole('textbox', { name: 'Name', exact: true }).fill('Acme EKS');
  await form.getByRole('combobox', { name: 'Deployment model', exact: true }).selectOption('cloud');
  await form.getByRole('combobox', { name: 'Provider', exact: true }).selectOption('aws');
  await form.getByRole('combobox', { name: 'Type' }).selectOption('kubernetes');
  await form.getByRole('textbox', { name: 'Description', exact: true }).fill('Shared EKS clusters, one per environment');
  await shot(page, 'org-platform-form', form);
  await form.getByRole('button', { name: 'Save and continue' }).click();
  await expect(page.getByRole('row', { name: /Acme EKS/ })).toBeVisible();
  await shot(page, 'org-platforms');
});

test('product: create Checkout and walk the Setup wizard', async ({ page }) => {
  await open(page, '/organizations');
  await page.getByRole('link', { name: '+ New product' }).click();
  const card = page.getByLabel('New product');
  await card.getByRole('combobox').first().selectOption({ label: ORG });
  await card.getByRole('textbox', { name: 'Product name', exact: true }).fill(PRODUCT);
  await card.getByRole('textbox', { name: 'What it covers', exact: true }).fill('Cart, checkout and order placement');
  await shot(page, 'product-new');
  await page.getByRole('button', { name: /Create and open Setup/ }).click();

  await expect(page.getByText('Load your product')).toBeVisible();
  await shot(page, 'setup-load');
  await page.getByRole('button', { name: 'Continue without loading' }).click();

  await expect(page.getByRole('heading', { name: 'Name your product' })).toBeVisible();
  await page.getByRole('button', { name: '+ Add team' }).click();
  await page.getByRole('textbox', { name: 'New teams name', exact: true }).fill('checkout-team');
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Remove checkout-team' })).toBeVisible();
  await shot(page, 'setup-product');
  await page.getByRole('button', { name: 'Save and continue' }).click();

  await expect(page.getByRole('heading', { name: 'Choose how Flowark works' })).toBeVisible();
  await shot(page, 'setup-mode');
  await page.getByRole('button', { name: 'Save and continue' }).click();

  await expect(page.getByRole('heading', { name: 'Connect your tools' })).toBeVisible();
  await page.getByRole('checkbox', { name: 'Splunk' }).click();
  await expect(page.getByRole('checkbox', { name: 'Splunk' })).toBeChecked();
  await shot(page, 'setup-tools');
  await page.getByRole('button', { name: 'Save and continue' }).click();

  await expect(page.getByRole('heading', { name: 'Review your setup' })).toBeVisible();
  await shot(page, 'setup-summary');
});

test('platforms, systems and a workflow for Checkout', async ({ page }) => {
  await open(page, '/platforms');
  await option(page.getByRole('combobox', { name: 'Product', exact: true }), PRODUCT);
  await page.getByRole('button', { name: 'Use an organization platform' }).click();
  await page.getByRole('button', { name: 'Use Acme EKS' }).click();
  await expect(page.getByRole('row', { name: /Acme EKS/ })).toBeVisible();
  await page.getByRole('button', { name: 'Manual' }).click();
  const pform = page.getByLabel('Add platform');
  await pform.getByRole('textbox', { name: 'Name', exact: true }).fill('Orders PostgreSQL');
  await pform.getByRole('combobox', { name: 'Deployment model', exact: true }).selectOption('cloud');
  await pform.getByRole('combobox', { name: 'Provider', exact: true }).selectOption('aws');
  await pform.getByRole('combobox', { name: 'Type' }).selectOption('relational_database');
  await pform.getByRole('button', { name: 'Save and continue' }).click();
  await expect(page.getByRole('row', { name: /Orders PostgreSQL/ })).toBeVisible();
  await shot(page, 'platforms-list');

  await page.goto('/systems');
  await page.getByRole('button', { name: 'Manual' }).click();
  const sform = page.getByLabel('Add system');
  await sform.getByRole('textbox', { name: 'Name', exact: true }).fill('checkout-api');
  await option(sform.getByRole('combobox', { name: 'Platform', exact: true }), 'Acme EKS');
  await sform.getByRole('combobox', { name: 'Type', exact: true }).fill('application');
  await sform.getByRole('combobox', { name: 'Team (owner)', exact: true }).selectOption('checkout-team');
  await sform.getByRole('textbox', { name: 'Framework / technology', exact: true }).fill('Spring Boot');
  await sform.getByRole('textbox', { name: 'Language', exact: true }).fill('Java');
  await shot(page, 'system-form', sform);
  await sform.getByRole('button', { name: 'Save and continue' }).click();
  await expect(page.getByRole('row', { name: /checkout-api/ })).toBeVisible();

  await page.getByRole('button', { name: 'Manual' }).click();
  const dform = page.getByLabel('Add system');
  await dform.getByRole('textbox', { name: 'Name', exact: true }).fill('orders-db');
  await option(dform.getByRole('combobox', { name: 'Platform', exact: true }), 'Orders PostgreSQL');
  await dform.getByRole('combobox', { name: 'Type', exact: true }).fill('database');
  await dform.getByRole('combobox', { name: 'Team (owner)', exact: true }).selectOption('checkout-team');
  await dform.getByRole('button', { name: 'Save and continue' }).click();
  await expect(page.getByRole('row', { name: /orders-db/ })).toBeVisible();
  await shot(page, 'systems-checkout');

  await page.goto('/workflows');
  await page.getByRole('button', { name: 'Manual' }).click();
  const wform = page.getByLabel('New workflow');
  await wform.getByRole('textbox', { name: 'Name', exact: true }).fill('Place Order');
  await wform.getByRole('textbox', { name: 'Description', exact: true }).fill('A customer submits the cart');
  await wform.getByRole('checkbox', { name: /^checkout-api/ }).check();
  await wform.getByRole('checkbox', { name: /^orders-db/ }).check();
  await option(wform.getByRole('combobox', { name: 'Entry system', exact: true }), 'checkout-api');
  await wform.getByRole('combobox', { name: 'Entry type', exact: true }).selectOption('http');
  await wform.getByRole('combobox', { name: 'Entry method', exact: true }).selectOption('POST');
  await wform.getByRole('textbox', { name: 'Entry endpoint', exact: true }).fill('/orders');
  await wform.getByRole('button', { name: '+ Connection' }).click();
  await option(wform.getByRole('combobox', { name: 'Connection 1 from', exact: true }), 'checkout-api');
  await option(wform.getByRole('combobox', { name: 'Connection 1 to', exact: true }), 'orders-db');
  await wform.getByRole('combobox', { name: 'Connection 1 protocol', exact: true }).selectOption('database_write');
  await wform.getByRole('textbox', { name: 'Connection 1 label', exact: true }).fill('orders, order_lines');
  await shot(page, 'workflow-form', wform);
  await wform.getByRole('button', { name: 'Save and continue' }).click();
  await expect(page.locator('.wf-card').filter({ hasText: 'Place Order' })).toBeVisible();
  await shot(page, 'workflows-checkout');
});

test('the demo product: systems, workflows, topology, JSON, attributes and Discover with AI', async ({ page }) => {
  await open(page, '/systems');
  await option(page.getByRole('combobox', { name: 'Product', exact: true }), 'Flowark Demo');
  await expect(page.getByRole('cell', { name: 'Payment API' })).toBeVisible();
  await shot(page, 'systems-list');
  await page.getByRole('combobox', { name: 'Filter by team', exact: true }).selectOption({ index: 1 });
  await page.waitForTimeout(400);
  await shot(page, 'systems-team-filter');

  await page.goto('/systems');
  await page.getByRole('button', { name: 'Upload JSON' }).click();
  const card = page.getByLabel('System definition', { exact: true });
  await page.getByRole('textbox', { name: 'System definition JSON', exact: true }).fill(JSON.stringify([
    { name: 'Refund Service', type: 'application', platform: 'AWS EKS cluster', metadata: { owner: 'payments-team', language: 'Java' } },
  ], null, 2));
  await card.getByRole('button', { name: 'Validate' }).click();
  await expect(page.getByLabel('Validation result')).toContainText('create');
  await shot(page, 'systems-json-validate', card);

  await page.goto('/platforms');
  await expect(page.getByRole('row', { name: /AWS EKS cluster/ })).toBeVisible();
  await shot(page, 'platforms-demo');

  await page.goto('/workflows');
  await expect(page.locator('.wf-card').filter({ hasText: 'Create Payment' })).toBeVisible();
  await shot(page, 'workflows-list');
  await shot(page, 'discover-ai-workflows', page.getByTestId('discover-workflows-discovery'));
  await page.getByRole('tab', { name: 'Topology' }).click();
  await expect(page.getByTestId('topology-scroll')).toBeVisible();
  await page.getByRole('combobox', { name: 'Topology environment' }).selectOption({ label: 'Production' });
  await page.waitForTimeout(500);
  await shot(page, 'workflow-topology');
  await tallShot(page, 'workflow-topology-full', page.locator('.card').filter({ has: page.getByRole('heading', { name: 'Connections' }) }));

  await page.goto('/setup');
  await expect(page.getByRole('heading', { name: 'Review your setup' })).toBeVisible();
  await shot(page, 'setup-summary-demo');
  await page.getByRole('button', { name: '1. Load' }).click();
  await expect(page.getByText('Load your product')).toBeVisible();
  await page.getByRole('button', { name: 'Load current definition' }).click();
  await page.getByRole('button', { name: 'Validate', exact: true }).click();
  await expect(page.getByText('unchanged').first()).toBeVisible();
  await shot(page, 'configuration-apply', page.locator('.card').filter({ has: page.getByLabel('Definition JSON') }).first());

  await page.goto('/attributes');
  await expect(page.getByRole('button', { name: 'Find the fields' })).toBeVisible();
  await shot(page, 'attributes');
  await page.getByRole('combobox', { name: 'System', exact: true }).selectOption({ label: 'Payment API' });
  await page.getByRole('combobox', { name: 'Tool', exact: true }).selectOption({ label: 'Splunk' });
  await page.getByRole('combobox', { name: 'Environment', exact: true }).selectOption({ label: 'Production' });
  await page.getByRole('textbox', { name: 'Sample', exact: true }).fill('index=payments kubernetes.cluster="eks-prod-use1" kubernetes.namespace="payments" env="prod" level=ERROR orderId=ord-2026-7f3a msg="charge declined"');
  await page.getByRole('button', { name: 'Find the fields' }).click();
  await expect(page.getByRole('heading', { name: /^Fields/ })).toBeVisible();
  await tallShot(page, 'attributes-detected', page.getByRole('button', { name: 'Save and view query' }));
  await page.getByRole('tab', { name: 'System attributes & query' }).click();
  await expect(page.getByRole('heading', { name: 'Final query per tool' })).toBeVisible();
  await page.waitForTimeout(500);
  await shot(page, 'attributes-query');
  await tallShot(page, 'attributes-query-full', page.getByRole('heading', { name: 'Final query per tool' }).locator('xpath=following-sibling::*[1]'));

  await page.goto('/settings');
  await page.waitForTimeout(500);
  await shot(page, 'settings');
});

test('Swagger UI', async ({ page }) => {
  await page.goto(API.replace('/api/v1', '') + '/swagger-ui.html');
  await expect(page.getByText('Flowark').first()).toBeVisible({ timeout: 20_000 });
  await page.waitForTimeout(800);
  await page.emulateMedia({ colorScheme: 'light' });
  await page.screenshot({ path: `${OUT}/swagger.light.png` });
});
