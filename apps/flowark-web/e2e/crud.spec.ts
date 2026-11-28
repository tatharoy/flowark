import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import { API, DEMO, get, open, option } from './helpers';

const unique = (p: string) => `${p}-${Date.now().toString(36)}${Math.floor(Math.random() * 1000)}`;

type Named = { id: number; name: string };
const list = <T = Named>(request: APIRequestContext, path: string) => get<T[]>(request, path);
const pageOf = async (request: APIRequestContext, path: string) => (await get<{ content: Named[] }>(request, `${path}?size=200`)).content;

async function orgOf(request: APIRequestContext) {
  return (await get<{ organizationId: number }>(request, `/products/${DEMO}`)).organizationId;
}

/** Confirms the in-app "Are you sure" dialog with its confirm button. */
async function confirmDialog(page: Page, label: string) {
  await page.getByRole('dialog').getByRole('button', { name: label }).click();
}

async function setJson(page: Page, label: string, value: string) {
  await page.getByRole('textbox', { name: label, exact: true }).fill(value);
}

// ---------------------------------------------------------------------------------------------------------------------
test.describe('Organizations: create, view, update, delete', () => {
  test('an organization is created, listed, given an environment and a platform, and deleted', async ({ page, request }) => {
    const org = unique('org');
    await open(page, '/organizations');
    await page.getByRole('textbox', { name: 'New organization name', exact: true }).fill(org);
    await page.getByRole('button', { name: 'Save', exact: true }).first().click();
    // the new organization opens on its Environments tab
    await expect(page.getByRole('heading', { name: org })).toBeVisible();
    const created = (await list(request, '/organizations')).find((o) => o.name === org)!;
    expect(created).toBeTruthy();

    // environment: create, view, update, delete
    await page.getByRole('button', { name: '+ Add environment' }).click();
    const envForm = page.getByLabel('Environment form');
    await envForm.getByRole('textbox', { name: 'Name', exact: true }).fill('qa');
    await envForm.getByRole('button', { name: 'Save', exact: true }).click();
    const envRow = page.getByRole('row', { name: /qa/ });
    await expect(envRow).toBeVisible();
    expect((await list(request, `/organizations/${created.id}/environments`)).map((e) => e.name)).toEqual(['qa']);
    await envRow.getByRole('button', { name: 'Edit' }).click();
    await envForm.getByRole('textbox', { name: 'Label', exact: true }).fill('Quality');
    await envForm.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByRole('row', { name: /Quality/ })).toBeVisible();
    await page.getByRole('row', { name: /qa/ }).getByRole('button', { name: 'Remove' }).click();
    await confirmDialog(page, 'Delete environment');
    await expect(page.getByRole('row', { name: /Quality/ })).toHaveCount(0);
    expect(await list(request, `/organizations/${created.id}/environments`)).toHaveLength(0);

    // platform: manual create, update, delete
    await page.getByRole('tab', { name: 'Platforms' }).click();
    await page.getByRole('button', { name: 'Manual' }).click();
    const form = page.getByLabel('Add platform');
    await form.getByRole('textbox', { name: 'Name', exact: true }).fill('Data centre');
    await form.getByRole('button', { name: 'Save and continue' }).click();
    await expect(page.getByRole('row', { name: /Data centre/ })).toBeVisible();
    const platform = (await list(request, `/organizations/${created.id}/platforms`)).find((p) => p.name === 'Data centre')!;
    expect(platform).toBeTruthy();
    await page.getByRole('row', { name: /Data centre/ }).getByRole('button', { name: 'Edit', exact: true }).click();
    await page.getByLabel('Edit platform').getByRole('textbox', { name: 'Description', exact: true }).fill('Berlin');
    await page.getByLabel('Edit platform').getByRole('button', { name: 'Save and continue' }).click();
    await expect.poll(async () => (await get<{ description: string }>(request, `/organizations/${created.id}/platforms/${platform.id}`)).description).toBe('Berlin');
    await page.getByRole('row', { name: /Data centre/ }).getByRole('button', { name: 'Remove' }).click();
    await confirmDialog(page, 'Delete platform');
    await expect(page.getByRole('row', { name: /Data centre/ })).toHaveCount(0);
    expect(await list(request, `/organizations/${created.id}/platforms`)).toHaveLength(0);

    // the organization itself can be deleted while it is empty
    await page.getByRole('button', { name: '← All organizations' }).click();
    await page.getByRole('row', { name: new RegExp(org) }).getByRole('button', { name: 'Remove' }).click();
    await confirmDialog(page, 'Delete organization');
    await expect(page.getByRole('row', { name: new RegExp(org) })).toHaveCount(0);
    expect((await list(request, '/organizations')).some((o) => o.name === org)).toBe(false);
  });

  test('organization platforms are added and edited as JSON', async ({ page, request }) => {
    const org = await orgOf(request);
    const name = unique('aks');
    await open(page, '/organizations');
    await page.getByRole('button', { name: /Demo Organization/ }).click();
    await page.getByRole('tab', { name: 'Platforms' }).click();
    await page.getByRole('button', { name: 'Upload JSON' }).click();
    const card = page.getByLabel('Platform definition');
    await setJson(page, 'Platform definition JSON', JSON.stringify([{ name, deploymentModel: 'cloud', provider: 'azure', type: 'aks', locations: [{ name: 'eastus', default: true }] }]));
    await card.getByRole('button', { name: 'Validate' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('create');
    await card.getByRole('button', { name: 'Apply' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('Applied.');
    const created = (await list(request, `/organizations/${org}/platforms`)).find((p) => p.name === name)!;
    expect(created).toBeTruthy();
    await card.getByRole('button', { name: 'Close' }).click();

    // edit as JSON: rename
    await page.getByRole('row', { name: new RegExp(name) }).getByRole('button', { name: 'Edit as JSON' }).click();
    const editor = page.getByLabel('Edit platform JSON');
    const box = editor.getByRole('textbox');
    await expect(box).toHaveValue(/"provider": "azure"/);
    await box.fill((await box.inputValue()).replace(name, `${name}-v2`));
    await editor.getByRole('button', { name: 'Validate' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('update');
    await editor.getByRole('button', { name: 'Save' }).click();
    await expect.poll(async () => (await get<{ name: string }>(request, `/organizations/${org}/platforms/${created.id}`)).name).toBe(`${name}-v2`);

    // invalid JSON is explained and changes nothing
    await editor.getByRole('textbox').fill('{"name": "x"}');
    await editor.getByRole('button', { name: 'Validate' }).click();
    await expect(page.getByRole('alert')).toContainText('deploymentModel');

    await request.delete(`${API}/organizations/${org}/platforms/${created.id}`);
  });
});

// ---------------------------------------------------------------------------------------------------------------------
test.describe('Organization tools: create, view, update, delete', () => {
  test('a tool is added with its address, changed, and deleted', async ({ page, request }) => {
    const org = await orgOf(request);
    const name = unique('tool');
    await open(page, '/organizations');
    await page.getByRole('button', { name: /Demo Organization/ }).click();
    await page.getByRole('tab', { name: 'Tools' }).click();
    await page.getByRole('button', { name: /Add another tool/ }).click();
    await page.getByRole('textbox', { name: 'Name of custom tool', exact: true }).fill(name);
    await page.getByRole('textbox', { name: `${name} default address`, exact: true }).fill('https://logs.example.com');
    await page.getByRole('button', { name: 'Save tool', exact: true }).click();
    await expect.poll(async () => (await list<Named & { baseUrl: string }>(request, `/organizations/${org}/tools`)).find((t) => t.name === name)?.baseUrl).toBe('https://logs.example.com');
    const created = (await list(request, `/organizations/${org}/tools`)).find((t) => t.name === name)!;

    // a saved tool is read only until Edit is pressed on its row
    await expect(page.getByRole('button', { name: 'Save tool', exact: true })).toBeDisabled();
    await page.getByRole('button', { name: `Edit ${name}`, exact: true }).click();
    await page.getByRole('textbox', { name: `${name} default address`, exact: true }).fill('https://logs2.example.com');
    await page.getByRole('button', { name: 'Save tool', exact: true }).click();
    await expect.poll(async () => (await get<{ baseUrl: string }>(request, `/organizations/${org}/tools/${created.id}`)).baseUrl).toBe('https://logs2.example.com');

    await page.getByTitle(`Delete ${name}`).click();
    await confirmDialog(page, 'Delete tool');
    await expect.poll(async () => (await list(request, `/organizations/${org}/tools`)).some((t) => t.name === name)).toBe(false);
  });
});

// ---------------------------------------------------------------------------------------------------------------------
test.describe('Products: create and view', () => {
  test('a product is created in an organization from the sidebar and appears in the picker', async ({ page, request }) => {
    const name = unique('prod');
    await open(page, '/organizations');
    await page.getByRole('link', { name: '+ New product' }).click();
    await page.getByRole('textbox', { name: 'Product name', exact: true }).fill(name);
    await page.getByRole('button', { name: /Create/ }).click();
    await expect.poll(async () => (await list(request, '/products')).some((p) => p.name === name)).toBe(true);
    const product = (await list(request, '/products')).find((p) => p.name === name)!;
    const view = await get<{ name: string; organizationId: number }>(request, `/products/${product.id}`);
    expect(view.name).toBe(name);
    expect(view.organizationId).toBeGreaterThan(0);
    await request.delete(`${API}/products/${product.id}`);
  });

  test('a product is renamed in Settings and deleted through the API', async ({ page, request }) => {
    const name = unique('rename');
    const org = await orgOf(request);
    const created = await request.post(`${API}/products`, { data: { name, organizationId: org } });
    expect(created.status()).toBe(201);
    const id = (await created.json()).id as number;
    await open(page, '/settings');
    await option(page.getByRole('combobox', { name: 'Product', exact: true }), name);
    await page.getByRole('textbox', { name: 'Product name', exact: true }).fill(`${name}-v2`);
    await page.getByRole('button', { name: 'Save', exact: true }).first().click();
    await expect.poll(async () => (await get<{ name: string }>(request, `/products/${id}`)).name).toBe(`${name}-v2`);
    expect((await request.delete(`${API}/products/${id}`)).status()).toBe(204);
    expect((await request.get(`${API}/products/${id}`)).status()).toBe(404);
  });
});

// ---------------------------------------------------------------------------------------------------------------------
test.describe('Platforms of a product', () => {
  test('a private platform is created by hand, edited, and deleted', async ({ page, request }) => {
    const name = unique('private');
    await open(page, '/platforms');
    await page.getByRole('button', { name: 'Manual' }).click();
    const form = page.getByLabel('Add platform');
    await form.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
    await form.getByRole('button', { name: 'Save and continue' }).click();
    const row = page.getByRole('row', { name: new RegExp(name) });
    await expect(row).toBeVisible();
    await expect(row).toContainText('This product only');
    const saved = (await list<Named & { ownerProductId: number }>(request, `/products/${DEMO}/platforms`)).find((p) => p.name === name)!;
    expect(saved.ownerProductId).toBe(DEMO);

    await row.getByRole('button', { name: 'Edit', exact: true }).click();
    await page.getByLabel('Edit platform').getByRole('textbox', { name: 'Description', exact: true }).fill('only here');
    await page.getByLabel('Edit platform').getByRole('button', { name: 'Save and continue' }).click();
    await expect.poll(async () => (await get<{ description: string }>(request, `/products/${DEMO}/platforms/${saved.id}`)).description).toBe('only here');

    await page.getByRole('row', { name: new RegExp(name) }).getByRole('button', { name: 'Remove' }).click();
    await confirmDialog(page, 'Delete platform');
    await expect(page.getByRole('row', { name: new RegExp(name) })).toHaveCount(0);
    expect((await list(request, `/products/${DEMO}/platforms`)).some((p) => p.name === name)).toBe(false);
  });

  test('a private platform is uploaded as JSON, edited as JSON, and removed by sync', async ({ page, request }) => {
    const name = unique('pjson');
    await open(page, '/platforms');
    await page.getByRole('button', { name: 'Upload JSON' }).click();
    const card = page.getByLabel('Private platform definition');
    await setJson(page, 'Private platform definition JSON', JSON.stringify({ name, deploymentModel: 'saas' }));
    await card.getByRole('button', { name: 'Dry run' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('Dry run');
    expect((await list(request, `/products/${DEMO}/platforms`)).some((p) => p.name === name)).toBe(false);
    await card.getByRole('button', { name: 'Apply' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('Applied.');
    const saved = (await list(request, `/products/${DEMO}/platforms`)).find((p) => p.name === name)!;
    expect(saved).toBeTruthy();

    // an organization platform name is refused
    await setJson(page, 'Private platform definition JSON', JSON.stringify({ name: 'AWS EKS cluster', deploymentModel: 'saas' }));
    await card.getByRole('button', { name: 'Validate' }).click();
    await expect(page.getByRole('alert')).toContainText('organization platform');
    await card.getByRole('button', { name: 'Close' }).click();

    await page.getByRole('row', { name: new RegExp(name) }).getByRole('button', { name: 'Edit as JSON' }).click();
    const editor = page.getByLabel('Edit platform JSON');
    await editor.getByRole('textbox').fill(JSON.stringify({ name, deploymentModel: 'saas', description: 'via json' }));
    await editor.getByRole('button', { name: 'Validate' }).click();
    await editor.getByRole('button', { name: 'Save' }).click();
    await expect.poll(async () => (await get<{ description: string }>(request, `/products/${DEMO}/platforms/${saved.id}`)).description).toBe('via json');
    await request.delete(`${API}/products/${DEMO}/platforms/${saved.id}`);
  });

  test('an organization platform is used by the product and removed from it again', async ({ page, request }) => {
    const org = await orgOf(request);
    const name = unique('shared');
    const created = await request.post(`${API}/organizations/${org}/platforms`, { data: { name, deploymentModel: 'saas' } });
    expect(created.status()).toBe(201);
    const id = (await created.json()).id as number;
    await open(page, '/platforms');
    await page.getByRole('button', { name: 'Use an organization platform' }).click();
    await page.getByRole('button', { name: `Use ${name}` }).click();
    const row = page.getByRole('row', { name: new RegExp(name) });
    await expect(row).toContainText('Organization');
    expect((await list(request, `/products/${DEMO}/platforms`)).some((p) => p.name === name)).toBe(true);
    // organization platforms have no JSON editing here
    await expect(row.getByRole('button', { name: 'Edit as JSON' })).toHaveCount(0);
    await row.getByRole('button', { name: 'Remove' }).click();
    await confirmDialog(page, 'Remove from product');
    await expect(page.getByRole('row', { name: new RegExp(name) })).toHaveCount(0);
    expect((await get<{ productIds: number[] }>(request, `/organizations/${org}/platforms/${id}`)).productIds).not.toContain(DEMO);
    await request.delete(`${API}/organizations/${org}/platforms/${id}`);
  });
});

// ---------------------------------------------------------------------------------------------------------------------
test.describe('Systems', () => {
  test('a system is created by hand, edited and deleted', async ({ page, request }) => {
    const name = unique('sys');
    await open(page, '/systems');
    await page.getByRole('button', { name: 'Manual' }).click();
    await page.getByPlaceholder('e.g. refund-svc').fill(name);
    await option(page.getByRole('combobox', { name: 'Platform', exact: true }), 'AWS EKS cluster');
    await page.getByRole('button', { name: 'Save and continue' }).click();
    const row = page.getByRole('row', { name: new RegExp(name) });
    await expect(row).toBeVisible();
    const saved = (await pageOf(request, `/products/${DEMO}/systems`)).find((s) => s.name === name)!;
    expect(saved).toBeTruthy();

    await row.getByRole('button', { name: 'Edit', exact: true }).click();
    await page.getByLabel('Edit system').getByRole('textbox', { name: 'Description', exact: true }).fill('edited');
    await page.getByLabel('Edit system').getByRole('button', { name: 'Save and continue' }).click();
    await expect.poll(async () => (await get<{ description: string }>(request, `/products/${DEMO}/systems/${saved.id}`)).description).toBe('edited');

    await page.getByRole('row', { name: new RegExp(name) }).getByRole('button', { name: 'Remove' }).click();
    await confirmDialog(page, 'Delete system');
    await expect(page.getByRole('row', { name: new RegExp(name) })).toHaveCount(0);
    expect((await pageOf(request, `/products/${DEMO}/systems`)).some((s) => s.name === name)).toBe(false);
  });

  test('systems are upserted from JSON, edited as JSON, and a sync deletes the others', async ({ page, request }) => {
    const a = unique('ja');
    const b = unique('jb');
    await open(page, '/systems');
    await page.getByRole('button', { name: 'Upload JSON' }).click();
    const card = page.getByLabel('System definition');
    await setJson(page, 'System definition JSON', JSON.stringify([
      { name: a, type: 'application', platform: 'AWS EKS cluster' },
      { name: b, type: 'database', platform: 'AWS EKS cluster', metadata: { owner: 'e2e' } },
    ]));
    await card.getByRole('button', { name: 'Validate' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('create');
    await card.getByRole('button', { name: 'Apply' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('Applied.');
    const ids = (await pageOf(request, `/products/${DEMO}/systems`)).filter((s) => s.name === a || s.name === b);
    expect(ids).toHaveLength(2);

    // load the current definition and apply it again: nothing changes
    await card.getByRole('button', { name: 'Load current definition' }).click();
    await expect(page.getByRole('textbox', { name: 'System definition JSON', exact: true })).toHaveValue(new RegExp(a));
    await card.getByRole('button', { name: 'Validate' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('unchanged');
    await expect(page.getByLabel('Validation result')).not.toContainText('create');
    await card.getByRole('button', { name: 'Close' }).click();

    // edit as JSON
    const target = ids.find((s) => s.name === a)!;
    await page.getByRole('row', { name: new RegExp(a) }).getByRole('button', { name: 'Edit as JSON' }).click();
    const editor = page.getByLabel('Edit system JSON');
    const box = editor.getByRole('textbox');
    await box.fill((await box.inputValue()).replace('{', '{"description": "json edit",'));
    await editor.getByRole('button', { name: 'Validate' }).click();
    await editor.getByRole('button', { name: 'Save' }).click();
    await expect.poll(async () => (await get<{ description: string }>(request, `/products/${DEMO}/systems/${target.id}`)).description).toBe('json edit');

    // sync that lists only a would delete every other system: the ones used by workflows stop it, with a reason
    await page.getByRole('button', { name: 'Upload JSON', exact: true }).click();
    const sync = page.getByLabel('System definition');
    await setJson(page, 'System definition JSON', JSON.stringify([{ name: a, type: 'application', platform: 'AWS EKS cluster' }]));
    await option(sync.getByRole('combobox', { name: 'Mode' }), 'sync (remove what is not mentioned)');
    await sync.getByRole('button', { name: 'Dry run' }).click();
    await expect(page.getByRole('alert')).toContainText('part of');
    expect((await pageOf(request, `/products/${DEMO}/systems`)).some((s) => s.name === b)).toBe(true);
    await request.delete(`${API}/products/${DEMO}/systems/${ids.find((s) => s.name === b)!.id}`);
    await request.delete(`${API}/products/${DEMO}/systems/${target.id}`);
  });

  test('a bad system JSON names the platform and field that are wrong and saves nothing', async ({ page, request }) => {
    const name = unique('bad');
    await open(page, '/systems');
    await page.getByRole('button', { name: 'Upload JSON' }).click();
    await setJson(page, 'System definition JSON', JSON.stringify([{ name, type: 'application', platform: 'Nowhere', colour: 'red' }]));
    await page.getByLabel('System definition').getByRole('button', { name: 'Validate' }).click();
    const alert = page.getByRole('alert');
    await expect(alert).toContainText('colour');
    expect((await pageOf(request, `/products/${DEMO}/systems`)).some((s) => s.name === name)).toBe(false);
    await setJson(page, 'System definition JSON', '{ not json');
    await page.getByLabel('System definition').getByRole('button', { name: 'Validate' }).click();
    await expect(page.getByRole('alert')).toContainText('not valid JSON');
  });
});

// ---------------------------------------------------------------------------------------------------------------------
test.describe('Workflows', () => {
  async function twoSystems(request: APIRequestContext) {
    const platforms = await list(request, `/products/${DEMO}/platforms`);
    const eks = platforms.find((p) => p.name === 'AWS EKS cluster')!;
    const mk = async (name: string, type: string) => {
      const r = await request.post(`${API}/products/${DEMO}/systems`, { data: { name, platformId: eks.id, type } });
      expect(r.status()).toBe(201);
      return (await r.json()).id as number;
    };
    return { api: unique('wapi'), db: unique('wdb'), mk };
  }

  test('a workflow is created by hand, edited and deleted', async ({ page, request }) => {
    const { api, db, mk } = await twoSystems(request);
    const apiId = await mk(api, 'application');
    const dbId = await mk(db, 'database');
    const name = unique('flow');
    await open(page, '/workflows');
    await page.getByRole('button', { name: 'Manual' }).click();
    const form = page.getByLabel('New workflow');
    await form.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
    await form.getByRole('checkbox', { name: new RegExp(`^${api}`) }).check();
    await option(form.getByRole('combobox', { name: 'Entry system' }), api);
    await form.getByRole('textbox', { name: 'Entry endpoint' }).fill('/e2e');
    await form.getByRole('button', { name: 'Save and continue' }).click();
    await expect.poll(async () => (await pageOf(request, `/products/${DEMO}/workflows`)).some((w) => w.name === name)).toBe(true);
    const saved = (await pageOf(request, `/products/${DEMO}/workflows`)).find((w) => w.name === name)!;

    await page.locator('.wf-card').filter({ hasText: name }).getByRole('button', { name: 'Edit', exact: true }).click();
    await page.getByLabel('Edit workflow').getByRole('textbox', { name: 'Description', exact: true }).fill('by hand');
    await page.getByLabel('Edit workflow').getByRole('button', { name: 'Save and continue' }).click();
    await expect.poll(async () => (await get<{ description: string }>(request, `/products/${DEMO}/workflows/${saved.id}`)).description).toBe('by hand');

    await page.locator('.wf-card').filter({ hasText: name }).getByRole('button', { name: 'Remove' }).click();
    await confirmDialog(page, 'Delete workflow');
    await expect(page.locator('.wf-card').filter({ hasText: name })).toHaveCount(0);
    expect((await pageOf(request, `/products/${DEMO}/workflows`)).some((w) => w.name === name)).toBe(false);
    await request.delete(`${API}/products/${DEMO}/systems/${apiId}`);
    await request.delete(`${API}/products/${DEMO}/systems/${dbId}`);
  });

  test('a scheduled workflow is created by hand and a message workflow through JSON, without a method', async ({ page, request }) => {
    const { api, db, mk } = await twoSystems(request);
    const apiId = await mk(api, 'application');
    const dbId = await mk(db, 'database');
    const name = unique('nightly');
    await open(page, '/workflows');
    await page.getByRole('button', { name: 'Manual' }).click();
    const form = page.getByLabel('New workflow');
    await form.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
    await form.getByRole('checkbox', { name: new RegExp(`^${api}`) }).check();
    await form.getByRole('checkbox', { name: new RegExp(`^${db}`) }).check();
    await option(form.getByRole('combobox', { name: 'Entry system' }), api);
    await form.getByRole('combobox', { name: 'Entry type' }).selectOption('schedule');
    await expect(form.getByRole('combobox', { name: 'Entry method' })).toHaveCount(0);
    await form.getByRole('textbox', { name: 'Entry endpoint' }).fill('0 2 * * *');
    await form.getByRole('button', { name: '+ Connection' }).click();
    await option(form.getByRole('combobox', { name: 'Connection 1 from' }), api);
    await option(form.getByRole('combobox', { name: 'Connection 1 to' }), db);
    await form.getByRole('combobox', { name: 'Connection 1 protocol' }).selectOption('object_storage_write');
    await form.getByRole('button', { name: 'Save and continue' }).click();
    await expect.poll(async () => (await pageOf(request, `/products/${DEMO}/workflows`)).some((w) => w.name === name)).toBe(true);
    const saved = (await pageOf(request, `/products/${DEMO}/workflows`)).find((w) => w.name === name)!;
    const detail = await get<{ entryPoint: { type: string; method?: string }; connections: { protocol: string }[] }>(request, `/products/${DEMO}/workflows/${saved.id}`);
    expect(detail.entryPoint.type).toBe('schedule');
    expect(detail.entryPoint.method).toBeUndefined();
    expect(detail.connections[0].protocol).toBe('object_storage_write');
    await expect(page.locator('.wf-card').filter({ hasText: name })).toContainText('schedule 0 2 * * *');

    const consumer = unique('consume');
    await page.getByRole('button', { name: 'Upload JSON' }).click();
    const card = page.getByLabel('Workflow definition', { exact: true });
    await setJson(page, 'Workflow definition JSON', JSON.stringify([{ name: consumer,
      entryPoint: { system: api, type: 'message', endpoint: 'orders.created' }, systems: [api, db],
      connections: [{ from: api, to: db, protocol: 'cache_write', label: 'order:*' }] }]));
    await card.getByRole('button', { name: 'Validate' }).click();
    await card.getByRole('button', { name: 'Apply' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('Applied.');
    const message = (await pageOf(request, `/products/${DEMO}/workflows`)).find((w) => w.name === consumer)!;
    expect(message).toBeTruthy();
    for (const id of [saved.id, message.id]) await request.delete(`${API}/products/${DEMO}/workflows/${id}`);
    await request.delete(`${API}/products/${DEMO}/systems/${apiId}`);
    await request.delete(`${API}/products/${DEMO}/systems/${dbId}`);
  });

  test('a workflow is uploaded as JSON, edited as JSON, and missing systems can be created', async ({ page, request }) => {
    const { api, db, mk } = await twoSystems(request);
    const apiId = await mk(api, 'application');
    const name = unique('jflow');
    const doc = { name, entryPoint: { system: api, method: 'POST', endpoint: '/e2e' }, systems: [api, db], connections: [{ from: api, to: db, protocol: 'database_write' }] };
    await open(page, '/workflows');
    await page.getByRole('button', { name: 'Upload JSON' }).click();
    const card = page.getByLabel('Workflow definition', { exact: true });
    await setJson(page, 'Workflow definition JSON', JSON.stringify([doc]));
    await card.getByRole('button', { name: 'Validate' }).click();
    // db does not exist yet: choose a platform for it
    await expect(card).toContainText(db);
    await option(page.getByRole('combobox', { name: 'Platform for new systems' }), 'AWS EKS cluster');
    await card.getByRole('button', { name: 'Apply' }).click();
    await expect(page.getByLabel('Validation result')).toContainText('Applied.');
    const saved = (await pageOf(request, `/products/${DEMO}/workflows`)).find((w) => w.name === name)!;
    expect(saved).toBeTruthy();
    const dbCreated = (await pageOf(request, `/products/${DEMO}/systems`)).find((s) => s.name === db)!;
    expect(dbCreated).toBeTruthy();
    await card.getByRole('button', { name: 'Close' }).click();

    await page.locator('.wf-card').filter({ hasText: name }).getByRole('button', { name: 'Edit as JSON' }).click();
    const editor = page.getByLabel('Edit workflow JSON');
    const box = editor.getByRole('textbox');
    await expect(box).toHaveValue(new RegExp(`"system": "${api}"`));
    await box.fill((await box.inputValue()).replace(/^\{/, '{"description": "json flow",'));
    await editor.getByRole('button', { name: 'Validate' }).click();
    await editor.getByRole('button', { name: 'Save' }).click();
    await expect.poll(async () => (await get<{ description: string }>(request, `/products/${DEMO}/workflows/${saved.id}`)).description).toBe('json flow');

    await request.delete(`${API}/products/${DEMO}/workflows/${saved.id}`);
    await request.delete(`${API}/products/${DEMO}/systems/${dbCreated.id}`);
    await request.delete(`${API}/products/${DEMO}/systems/${apiId}`);
  });
});
