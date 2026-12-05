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

/** Puts the demo product back the way the seed left it: Links-Only, AI off everywhere, no saved connector. */
async function resetDemoAi(request: APIRequestContext) {
  const products = (await (await request.get(`${API}/products`)).json()) as Array<Record<string, unknown> & { id: number; name: string; organizationId: number }>;
  const demo = products.find((p) => p.name === 'Flowark Demo');
  if (!demo) return;
  if (demo.investigationModeDefault !== 'links_only') {
    await request.put(`${API}/products/${demo.id}`, {
      data: {
        name: demo.name, description: demo.description, investigationModeDefault: 'links_only',
        defaultEnvironmentId: demo.defaultEnvironmentId ?? null, defaultToolId: demo.defaultToolId ?? null,
        attributes: demo.attributes, dashboards: demo.dashboards, metadata: demo.metadata,
      },
    });
  }
  const org = demo.organizationId;
  const ai = (await (await request.get(`${API}/organizations/${org}/ai-model`)).json()) as { environments: Array<{ environmentId: number; enabled: boolean }>; limits: unknown; monthlySpendCap?: number | null };
  if (ai.environments.some((e) => e.enabled)) {
    await request.put(`${API}/organizations/${org}/ai-model`, {
      data: { environments: ai.environments.map((e) => ({ environmentId: e.environmentId, enabled: false })), limits: ai.limits, ...(ai.monthlySpendCap != null ? { monthlySpendCap: ai.monthlySpendCap } : {}) },
    });
  }
  for (const c of (await (await request.get(`${API}/organizations/${org}/connectors`)).json()) as Array<{ toolId: number; configured: boolean }>) {
    if (c.configured) await request.delete(`${API}/organizations/${org}/connectors/${c.toolId}`);
  }
}

test.beforeAll(async ({ request }) => { await cleanUp(request); await resetDemoAi(request); });
test.afterAll(async ({ request }) => { await cleanUp(request); await resetDemoAi(request); });

test('investigate: the form and the three modes on the demo product', async ({ page }) => {
  await open(page, '/investigate');
  await expect(page.getByRole('combobox', { name: 'Workflow', exact: true }).locator('option', { hasText: 'Create Payment' })).toHaveCount(1);
  await shot(page, 'investigate-form');

  await investigate(page, { id: 'corr-7f3a9c21', workflow: 'Create Payment' });
  // the results open on the "Per system" tab; the workflow-wide links are on "Trace and logs", the path on "Topology"
  await expect(page.getByTestId('systems-table')).toBeVisible();
  await shot(page, 'investigate-mode-a');
  await tallShot(page, 'investigate-mode-a-full', page.getByTestId('systems-table'));
  await page.getByRole('tab', { name: 'Trace and logs' }).click();
  await expect(page.getByTestId('workflow-links')).toBeVisible();
  await tallShot(page, 'investigate-mode-a-links', page.getByTestId('workflow-links'));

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
  await expect(page.getByRole('button', { name: 'Actions for Payment API', exact: true })).toBeVisible();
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

/**
 * AI Assist. There is no agent service behind the docs API, so the walkthrough turns AI Assisted mode and the AI switch on the
 * way an admin would, and the answer stream (`POST /products/{id}/ask`) is played back from events shaped like the agent
 * contract fixtures (docs/schema/agents/examples). The links under the answer come from the real API.
 */
const RUN = 'run-5c2e91';
const ORDER = 'ORD-F58611';

/** One server-sent event per stream event: the event name is its type, the data the whole event (as the API relays it). */
function sse(events: Array<{ type: string; data: object }>): string {
  return events.map((e, seq) => `event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', runId: RUN, seq, type: e.type, data: { ...e.data } })}\n\n`).join('');
}

function trail(status: 'answered' | 'failed', startedAt: string) {
  if (status === 'failed') {
    return {
      status, reason: 'The agent service did not answer: connection refused. Here are the links.', startedAt, durationMs: 140,
      tokens: { input: 0, output: 0 }, reads: 0, readsLimit: 40, timeLimitMs: 60000, level: 'metadata',
      spans: [
        { id: 's1', kind: 'request', name: 'Request received', startMs: 0, durationMs: 0, status: 'ok' },
        { id: 's2', kind: 'flowark_api', name: 'Start the agent run', startMs: 10, durationMs: 120, status: 'failed', error: 'connection refused' },
      ],
    };
  }
  return {
    status, startedAt, durationMs: 38400, tokens: { input: 4478, output: 1812 }, cost: 0.04, reads: 5, readsLimit: 40, timeLimitMs: 60000, level: 'full',
    spans: [
      { id: 's1', kind: 'request', name: 'Request received', startMs: 0, durationMs: 0, status: 'ok', input: `What happened to order ${ORDER}?` },
      { id: 's2', kind: 'orchestrator', name: 'Orchestrator: focus', agent: 'orchestrator', model: 'claude-sonnet-5-5', startMs: 20, durationMs: 3600, tokens: { input: 1282, output: 164 }, cost: 0.006, status: 'ok' },
      { id: 's3', parentId: 's2', kind: 'flowark_api', name: 'Flowark API: list_scope', startMs: 30, durationMs: 70, status: 'ok' },
      { id: 's4', kind: 'flowark_api', name: 'Flowark API: get_workflow', startMs: 3700, durationMs: 60, status: 'ok' },
      { id: 's5', kind: 'flowark_api', name: 'Flowark API: get_queries', startMs: 3780, durationMs: 90, status: 'ok' },
      { id: 's6', kind: 'subagent', name: 'Log agent: Payment API', agent: 'log', judge: 'code', startMs: 4000, durationMs: 1900, status: 'ok', output: 'failed: 2 ERROR lines' },
      { id: 's7', parentId: 's6', kind: 'tool', name: 'Splunk: search_logs', startMs: 4010, durationMs: 1850, status: 'ok', rows: 4 },
      { id: 's8', parentId: 's7', kind: 'attempt', name: 'Attempt 1', attempt: 1, startMs: 4010, durationMs: 1850, status: 'ok', exitCode: 0, rows: 4,
        command: `splunkctl --timeout 23 search export 'search index="payments" kubernetes.namespace="payments" orderId="${ORDER}"' --yes --output json` },
      { id: 's9', kind: 'subagent', name: 'Log agent: API Gateway', agent: 'log', judge: 'code', startMs: 4000, durationMs: 1400, status: 'ok', output: 'affected: 502 to the caller' },
      { id: 's10', parentId: 's9', kind: 'tool', name: 'Datadog: search_logs', startMs: 4020, durationMs: 1300, status: 'ok', rows: 1 },
      { id: 's11', kind: 'subagent', name: 'Trace agent: Payment API', agent: 'trace', judge: 'code', startMs: 6000, durationMs: 1200, status: 'ok', output: 'span POST /v1/charges failed: 402' },
      { id: 's12', parentId: 's11', kind: 'tool', name: 'Datadog APM: get_trace', startMs: 6010, durationMs: 1100, status: 'ok', rows: 9 },
      { id: 's13', kind: 'subagent', name: 'Health agent: Payments DB', agent: 'health', judge: 'code', startMs: 6000, durationMs: 2100, status: 'ok', output: 'ok: Database health within thresholds' },
      { id: 's14', parentId: 's13', kind: 'tool', name: 'Datadog: get_dashboard', startMs: 6010, durationMs: 700, status: 'ok' },
      { id: 's15', parentId: 's13', kind: 'tool', name: 'Datadog: run_panel_query', startMs: 6720, durationMs: 1300, status: 'ok', rows: 2 },
      { id: 's16', kind: 'orchestrator', name: 'Orchestrator: answer', agent: 'orchestrator', model: 'claude-sonnet-5-5', startMs: 8200, durationMs: 30100, tokens: { input: 3196, output: 1648 }, cost: 0.034, status: 'ok' },
    ],
  };
}

test('AI Assist: mode, AI Model, Connectors and the answers', async ({ page, request }) => {
  const json = async <T,>(path: string) => (await (await request.get(`${API}${path}`)).json()) as T;
  const demo = (await json<Array<{ id: number; name: string }>>('/products')).find((p) => p.name === 'Flowark Demo')!;
  const prod = (await json<Array<{ id: number; name: string }>>(`/products/${demo.id}/environments`)).find((e) => e.name === 'production')!;
  const workflow = (await json<{ content: Array<{ id: number; name: string }> }>(`/products/${demo.id}/workflows?size=200`)).content.find((w) => w.name === 'Create Payment')!;
  const sys = Object.fromEntries((await json<{ content: Array<{ id: number; name: string }> }>(`/products/${demo.id}/systems?size=200`)).content.map((s) => [s.name, s.id]));

  // Setup, step 3: the demo product moves to AI Assisted
  await open(page, '/setup');
  await option(page.getByRole('combobox', { name: 'Product', exact: true }), 'Flowark Demo');
  await page.getByRole('button', { name: '3. Mode' }).click();
  await expect(page.getByRole('heading', { name: 'Choose how Flowark works' })).toBeVisible();
  await page.getByRole('button', { name: 'AI Assisted mode' }).click();
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByTestId('nav-ai-assist')).toBeVisible();

  // Settings › AI Model: AI on in Production
  await page.goto('/settings');
  await page.getByRole('navigation', { name: 'Settings sections' }).getByRole('button', { name: 'AI Model' }).click();
  await page.getByRole('checkbox', { name: 'AI on in Production' }).check();
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByRole('checkbox', { name: 'AI on in Production' })).toBeChecked();
  await page.waitForTimeout(400);
  await shot(page, 'settings-ai-model');

  // Settings › Connectors: set up Dynatrace through its CLI, then reopen it and run a Test read (answered here, not by a real tool)
  await page.getByRole('navigation', { name: 'Settings sections' }).getByRole('button', { name: 'Connectors' }).click();
  await page.getByTestId('connector-Dynatrace').getByRole('button', { name: 'Set up' }).click();
  let drawer = page.getByRole('complementary', { name: 'Dynatrace: connection' });
  await expect(drawer.getByRole('radio', { name: 'Official CLI' })).toBeChecked();
  await drawer.getByRole('textbox', { name: 'CLI version' }).fill('0.40.0');
  await drawer.getByRole('textbox', { name: 'Secret reference' }).fill('env:FLOWARK_DT_READ_TOKEN');
  await drawer.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByTestId('connector-Dynatrace')).toContainText('env:FLOWARK_DT_READ_TOKEN');
  await page.route('**/api/v1/organizations/*/connectors/*/test', (route) => route.fulfill({
    status: 200, contentType: 'application/json',
    body: JSON.stringify({ ok: true, message: 'Searched logs of the last 15 minutes: 50 rows.', durationMs: 1840 }),
  }));
  await page.getByTestId('connector-Dynatrace').getByRole('button', { name: 'Edit' }).click();
  drawer = page.getByRole('complementary', { name: 'Dynatrace: connection' });
  await drawer.getByRole('button', { name: 'Test read' }).click();
  await expect(drawer.getByTestId('test-result')).toContainText('Read worked');
  await shot(page, 'settings-connectors');
  await drawer.getByRole('button', { name: 'Cancel' }).click();

  // AI Assist: a full answer
  const now = new Date();
  const window = { from: new Date(now.getTime() - 3_600_000).toISOString(), to: now.toISOString() };
  const scope = { identifier: ORDER, identifierRole: 'object_id', workflowId: workflow.id, environmentId: prod.id, window };
  const finding = (name: string, status: string, confidence: string, summary: string, extra: object = {}) =>
    ({ runId: RUN, systemId: sys[name], systemName: name, status, confidence, summary, ...extra });
  const rows = [
    finding('API Gateway', 'affected', 'confirmed', 'POST /api/v1/payments answered 502 to the caller after Payment API failed.', {
      signal: 'logs', sources: [{ tool: 'Datadog', kind: 'logs' }],
      evidence: [`2026-12-04T14:01:52Z WARN kong upstream=payment-api status=502 orderId=${ORDER} latency_ms=1240`],
    }),
    finding('Payment API', 'failed', 'confirmed', 'Stripe declined the charge: card_declined (HTTP 402); the payment was not created.', {
      signal: 'logs', sources: [{ tool: 'Splunk', kind: 'logs' }, { tool: 'Datadog APM', kind: 'trace' }],
      evidence: [
        `2026-12-04T14:01:51Z ERROR StripeClient charge failed orderId=${ORDER} status=402 code=card_declined card=****4242`,
      ],
    }),
    finding('Stripe API', 'failed', 'confirmed', 'Answered 402 card_declined to Payment API (seen from Payment API logs).', {
      // no contact block here: in the per-system table's narrow Status column it wraps one character per line (reported as a UI bug)
      observedFrom: 'Payment API', sources: [{ tool: 'Splunk', kind: 'logs' }],
    }),
    finding('Payments DB', 'ok', 'inferred', 'Connections and slow queries within thresholds on Database health.', { signal: 'health', sources: [{ tool: 'Datadog', kind: 'dashboard' }] }),
    finding('Fraud Check Lambda', 'not_checked', 'unknown', 'CloudWatch is links only in this version; use its links.'),
    finding('Kafka Order Events', 'not_checked', 'unknown', 'Kibana is links only in this version; use its links.'),
    finding('Notification Service', 'not_checked', 'unknown', 'Internal Log Portal is links only in this version; use its links.'),
  ];
  const answer = {
    runId: RUN, scope, verdict: 'failed',
    headline: 'Failed at Payment API: Stripe declined the charge (402 card_declined)',
    flow: 'Trace: API Gateway → Payment API → Stripe API. The span POST /v1/charges failed with 402.',
    cause: 'The card issuer declined the charge; Stripe answered 402 card_declined.', causeConfidence: 'confirmed',
    impact: `The customer was not charged and order ${ORDER} has no payment.`,
    assumptions: ['Production', 'last 60 minutes', `${ORDER} is an order id`],
    followUps: ['Did other payments fail at Stripe in the last hour?', 'Is Payment API healthy right now?'],
    systems: rows,
  };
  const plan = { runId: RUN, summary: `Check the Create Payment systems for ${ORDER}`, steps: rows.map((r, i) => ({ id: `p${i + 1}`, systemId: r.systemId, signal: 'logs' })) };
  const usage = {
    runId: RUN, total: { input: 4478, output: 1812 }, reads: 5, cost: { amount: 0.04, currency: 'USD', source: 'price_list' },
    agents: [{ agent: 'orchestrator', model: 'claude-sonnet-5-5', tokens: { input: 4478, output: 1812 } }],
  };
  let stream = sse([
    { type: 'plan', data: plan },
    ...rows.map((r) => ({ type: 'system_result', data: r })),
    { type: 'answer', data: answer },
    { type: 'usage', data: usage },
    { type: 'trace', data: trail('answered', now.toISOString()) },
  ]);
  await page.route('**/api/v1/products/*/ask', (route) => route.fulfill({ status: 200, headers: { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache' }, body: stream }));
  await page.route('**/api/v1/products/*/ask/*/clarification', (route) => route.fulfill({ status: 204, body: '' }));
  await page.route('**/api/v1/products/*/ask/*', (route) => (route.request().method() === 'DELETE' ? route.fulfill({ status: 204, body: '' }) : route.fallback()));

  await page.getByTestId('nav-ai-assist').click();
  const ask = page.getByRole('textbox', { name: 'Ask Flowark', exact: true });
  await ask.fill(`What happened to order ${ORDER}?`);
  await page.getByRole('button', { name: 'Ask', exact: true }).click();
  await expect(page.getByTestId('ask-answer')).toContainText('Stripe declined the charge');
  await expect(page.getByTestId('systems-table')).toBeVisible();
  await page.waitForTimeout(400);
  await tallShot(page, 'ai-assist-answer', page.getByTestId('systems-table'));

  await page.getByRole('button', { name: 'Incident summary' }).click();
  await expect(page.getByRole('complementary', { name: 'Incident summary' })).toBeVisible();
  await shot(page, 'ai-assist-summary');
  await page.getByRole('complementary', { name: 'Incident summary' }).getByRole('button', { name: 'Done' }).click();

  await page.getByTestId('trail-link').click();
  const trailDrawer = page.getByRole('complementary', { name: 'Agent trail' });
  await expect(trailDrawer).toBeVisible();
  await trailDrawer.getByTestId('trail-s8').getByRole('button').click();
  await expect(trailDrawer.getByTestId('trail-detail-s8')).toContainText('splunkctl');
  await shot(page, 'ai-assist-trail');
  await trailDrawer.getByRole('button', { name: 'Close' }).click();

  // A clarifying question: the stream ends with the question still open
  stream = sse([
    { type: 'clarify', data: {
      runId: RUN, question: 'PAY-20261109-4829 can be in several workflows. Which one should I check?', index: 1, max: 4, allowText: true,
      options: [{ id: 'wf-create', label: 'Create Payment' }, { id: 'wf-refund', label: 'Refund Payment' }, { id: 'wf-settle', label: 'Settle Payment' }, { id: 'wf-history', label: 'Payment History' }],
    } },
  ]);
  await page.goto('/investigate');
  await page.getByRole('button', { name: 'What happened to payment PAY-20261109-4829?' }).click();
  await expect(page.getByRole('group', { name: 'Question from Flowark' })).toContainText('Which one should I check?');
  await expect(page.getByTestId('ask-working')).toContainText('Waiting for your answer');
  await page.mouse.move(1300, 800);
  await shot(page, 'ai-assist-clarify');

  // The agent service is down: links only, with the real links of the same scope
  const links = await (await request.post(`${API}/products/${demo.id}/investigations`, {
    data: { environmentId: prod.id, identifier: ORDER, identifierRole: 'object_id', workflowId: workflow.id, timeFrom: window.from, timeTo: window.to },
  })).json();
  stream = sse([
    { type: 'fallback', data: { reason: 'agent_failed', message: 'AI query failed, check directly', result: links } },
    { type: 'trace', data: trail('failed', new Date().toISOString()) },
  ]);
  await page.goto('/investigate');
  await page.getByRole('textbox', { name: 'Ask Flowark', exact: true }).fill(`What happened to order ${ORDER}?`);
  await page.getByRole('button', { name: 'Ask', exact: true }).click();
  await expect(page.getByTestId('ai-fallback')).toContainText('AI query failed, check directly');
  await expect(page.getByTestId('systems-table')).toBeVisible();
  await page.waitForTimeout(400);
  await shot(page, 'ai-assist-fallback');
});

test('Swagger UI', async ({ page }) => {
  await page.goto(API.replace('/api/v1', '') + '/swagger-ui.html');
  await expect(page.getByText('Flowark').first()).toBeVisible({ timeout: 20_000 });
  await page.waitForTimeout(800);
  await page.emulateMedia({ colorScheme: 'light' });
  await page.screenshot({ path: `${OUT}/swagger.light.png` });
});
