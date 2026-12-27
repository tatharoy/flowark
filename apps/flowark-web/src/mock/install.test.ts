import { afterEach, describe, expect, it, vi } from 'vitest';
import recorded from './recorded.json';
import { install } from './install';

const json = async (path: string, init?: RequestInit) => (await fetch(path, init)).json();
const send = (path: string, method: string, body: unknown) =>
  fetch(path, { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

describe('mock API (mock build only)', () => {
  const realFetch = window.fetch;
  afterEach(() => { window.fetch = realFetch; vi.restoreAllMocks(); });

  it('shouldServeTheRecordedDemoData', async () => {
    install();
    const products = await json('/api/v1/products');
    expect(products.map((p: { name: string }) => p.name)).toContain('Flowark Demo');
    const systems = await json(`/api/v1/products/${products[0].id}/systems?size=200`);
    expect(systems.totalElements).toBeGreaterThan(5);
  });

  it('shouldKeepEditsInMemoryAndRejectDuplicates', async () => {
    install();
    const p = `/api/v1/products/${(recorded as unknown as { gets: Record<string, Array<{ id: number }>> }).gets['/products'][0].id}`;
    const platforms = await json(`${p}/platforms`);
    const created = await (await send(`${p}/systems`, 'POST', { name: 'mock-svc', type: 'application', platformId: platforms[0].id })).json();
    expect(created.platformName).toBe(platforms[0].name);
    expect((await json(`${p}/systems?q=mock-svc`)).totalElements).toBe(1);
    expect((await send(`${p}/systems`, 'POST', { name: 'MOCK-SVC', type: 'application', platformId: platforms[0].id })).status).toBe(409);
  });

  it('shouldAnswerCheckAllSystemsForEverySystem', async () => {
    install();
    const systems = (await json('/api/v1/products/1/systems?size=200')).content as Array<{ id: number; name: string }>;
    for (const s of systems) {
      const result = await (await send(`/api/v1/products/1/systems/${s.id}/attributes/check`, 'POST', { environmentId: 3 })).json();
      expect(result.systemName).toBe(s.name);
    }
  });

  it('shouldReplayInvestigationsWithTheTypedIdentifier', async () => {
    install();
    const data = recorded as unknown as { gets: Record<string, { content?: Array<{ id: number }> } & Array<{ id: number }>> };
    const product = data.gets['/products'][0].id;
    const env = data.gets[`/products/${product}/environments`][0].id;
    const workflow = data.gets[`/products/${product}/workflows`].content![0].id;
    const result = await (await send(`/api/v1/products/${product}/investigations`, 'POST', { identifier: 'PAY-42', workflowId: workflow, environmentId: env })).json();
    expect(result.mode).toBe('A');
    expect(JSON.stringify(result)).toContain('PAY-42');
    expect(JSON.stringify(result)).not.toContain('corr-abc-123');
  });

  it('shouldGiveSearchesWithoutIdentifierAndOneSystemOfAWorkflow', async () => {
    install();
    const data = recorded as unknown as { gets: Record<string, { content?: Array<{ id: number }> } & Array<{ id: number }>> };
    const product = data.gets['/products'][0].id;
    const env = data.gets[`/products/${product}/environments`][0].id;
    const workflow = data.gets[`/products/${product}/workflows`].content![0].id;
    const path = `/api/v1/products/${product}/investigations`;
    const open = await (await send(path, 'POST', { workflowId: workflow, environmentId: env })).json();
    expect(open.mode).toBe('C');
    expect(open.links.length).toBeGreaterThan(0);
    expect(JSON.stringify(open.links)).not.toContain('corr-abc-123');
    const systemId = open.links[0].systemId;
    const one = await (await send(path, 'POST', { workflowId: workflow, systemId, environmentId: env })).json();
    expect(one.links.every((l: { systemId: number }) => l.systemId === systemId)).toBe(true);
  });
});
