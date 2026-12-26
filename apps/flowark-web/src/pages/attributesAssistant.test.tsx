import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { AttributesPage } from './AttributesPage';
import type { ProductDto } from '../api/types';
import { ENVS, PLATFORMS, PRODUCT, TOOLS, WORKFLOWS, mockApi, renderPage } from '../test/helpers';

const AI: ProductDto = { ...PRODUCT, investigationModeDefault: 'ai_assisted' };
const SYSTEMS = {
  content: [
    { id: 100, name: 'payment-svc', type: 'application', platformId: 10, platformName: 'AKS', environmentIds: [1, 2], workflows: [] },
    { id: 101, name: 'ledger-db', type: 'database', platformId: 10, platformName: 'AKS', environmentIds: [1, 2], workflows: [] },
    { id: 102, name: 'order-api', type: 'application', platformId: 10, platformName: 'AKS', environmentIds: [1, 2], workflows: [] },
    { id: 103, name: 'Fraud Check', type: 'application', platformId: 11, platformName: 'Lambda', environmentIds: [1, 2], workflows: [] },
  ],
  totalElements: 4, totalPages: 1, number: 0, size: 200,
};
const view = (id: number, name: string) => ({
  systemId: id, systemName: name, environmentId: 1, layers: [], effective: [], warnings: [],
  rows: [{ layer: 'system', ownerType: 'system', ownerId: id, ownerName: name, binding: 'any', name: 'service', value: name, role: 'service', status: 'used' }],
  queries: [{ toolId: 1, toolName: 'Splunk', kind: 'log_search', query: `search service="${name}"` }],
});
const QUESTION = {
  status: 'question', understood: ['kube_cluster_name is the cluster of AKS: dev_aks in dev.'],
  question: { text: 'What is the cluster name in staging and prod?', options: ['stg_aks and prod_aks', 'Same cluster everywhere'], allowText: true },
  changes: [], skipped: [], cost: 0.002,
};
const change = (ownerType: string, ownerId: number, name: string, value: string, environmentId?: number) =>
  ({ action: 'set', ownerType, ownerId, binding: 'any', name, value, role: 'cluster', ...(environmentId ? { environmentId } : {}) });
const PROPOSAL = {
  status: 'proposal', understood: ['service equals the system name.'], question: null, cost: 0.003,
  changes: [
    { change: change('platform', 10, 'kube_cluster_name', 'dev_aks', 1), ownerName: 'AKS', environmentName: 'dev' },
    { change: change('platform', 10, 'kube_cluster_name', 'prod_aks', 2), ownerName: 'AKS', environmentName: 'prod' },
    { change: change('system', 102, 'service', 'order-api'), ownerName: 'order-api' },
  ],
  skipped: ['Fraud Check: runs on Lambda, its field is not known'],
};
const PLAN = { valid: true, applied: true, items: [], errors: [] };

type Route = Parameters<typeof mockApi>[0][number];
const api = (extra: Route[] = []) => mockApi([
  ...extra,
  ['GET', /\/systems\/(\d+)\/attributes(\?|$)/, (c: { url: string }) => {
    const id = Number(/systems\/(\d+)\//.exec(c.url)![1]);
    return view(id, SYSTEMS.content.find((s) => s.id === id)!.name);
  }],
  ['GET', /\/products\/1\/attributes(\?|$)/, { environmentId: 1, layers: [], rows: [], effective: [], queries: [] }],
  ['POST', /\/attributes\/changes/, PLAN],
  ['POST', /\/systems\/\d+\/attributes\/check$/, (c: { url: string }) => ({ systemId: Number(/systems\/(\d+)\//.exec(c.url)![1]), systemName: 'x', environmentId: 1, windowMinutes: 1440, checks: [] })],
  ['GET', /\/environments$/, ENVS], ['GET', /\/tools$/, TOOLS], ['GET', /\/platforms$/, PLATFORMS],
  ['GET', /\/systems(\?|$)/, SYSTEMS], ['GET', /\/workflows(\?|$)/, WORKFLOWS],
]);
const openSystem = async (name: string, product: ProductDto = AI) => {
  renderPage(<AttributesPage />, '/attributes', undefined, product);
  const list = await screen.findByTestId('system-list');
  await userEvent.click(await within(list).findByTestId(`row-${name}`));
  await screen.findByRole('heading', { name: new RegExp(`^${name} in `) });
  await userEvent.click(screen.getByRole('button', { name: 'Learn from a sample log instead' }));
};
const LINE = 'service=payment-svc env=dev kube_cluster_name=dev_aks kube_namespace=payments';

describe('Attributes assistant', () => {
  it('shouldReadOneLineAskWhatItCannotKnowAndSendTheAnswerWithTheSameSample', async () => {
    let turn = 0;
    const { calls } = api([['POST', /\/attributes\/assist$/, () => (++turn === 1 ? QUESTION : PROPOSAL)]]);
    await openSystem('payment-svc');
    const assistant = screen.getByTestId('assistant');
    await userEvent.type(within(assistant).getByLabelText('Log sample'), LINE);
    await userEvent.click(within(assistant).getByRole('button', { name: 'Read this line' }));
    expect(await within(assistant).findByText('What is the cluster name in staging and prod?')).toBeInTheDocument();
    expect(within(assistant).getByText(/dev_aks in dev/)).toBeInTheDocument();
    const first = calls.filter((c) => c.url.endsWith('/attributes/assist'))[0];
    expect(first.body).toEqual({ sample: LINE, environmentId: 1, systemId: 100, history: [] });

    await userEvent.click(within(within(assistant).getByRole('group', { name: 'Answers' })).getByRole('button', { name: 'stg_aks and prod_aks' }));
    await within(assistant).findByTestId('assistant-proposal');
    const second = calls.filter((c) => c.url.endsWith('/attributes/assist'))[1];
    expect(second.body).toMatchObject({ sample: LINE, history: [{ question: 'What is the cluster name in staging and prod?', answer: 'stg_aks and prod_aks' }] });
    expect(within(assistant).getByText('stg_aks and prod_aks', { selector: '.bubble.you' })).toBeInTheDocument();
    expect(within(assistant).getByText(/AI cost so far: \$0\.0050/)).toBeInTheDocument();
  });

  it('shouldShowTheProposalByPlaceAndSaveOnlyTheTickedChangesThenCheckAllSystems', async () => {
    const { calls } = api([['POST', /\/attributes\/assist$/, PROPOSAL]]);
    await openSystem('payment-svc');
    const assistant = screen.getByTestId('assistant');
    await userEvent.type(within(assistant).getByLabelText('Log sample'), LINE);
    await userEvent.click(within(assistant).getByRole('button', { name: 'Read this line' }));
    const proposal = await within(assistant).findByTestId('assistant-proposal');
    expect(proposal).toHaveTextContent('Platform: AKS');
    expect(proposal).toHaveTextContent('prod_aks');
    expect(proposal).toHaveTextContent('System: order-api');
    expect(proposal).toHaveTextContent('Left out: Fraud Check: runs on Lambda');
    await userEvent.click(within(proposal).getByLabelText('Keep service on order-api'));
    await userEvent.click(within(proposal).getByRole('button', { name: 'Save 2 change(s) and check all systems' }));
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/attributes/changes'))).toHaveLength(1));
    const saved = (calls.find((c) => c.url.includes('/attributes/changes'))!.body as { changes: Array<{ value: string; environmentId?: number }> }).changes;
    expect(saved.map((c) => `${c.value}@${c.environmentId}`)).toEqual(['dev_aks@1', 'prod_aks@2']);
    // every system is checked again, since the platform's fields reach all of them
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/attributes/check')).length).toBe(4));
    expect(await within(assistant).findByRole('status')).toHaveTextContent('Saved 2 change(s)');
  });

  it('shouldSayWhyItCannotAnswerAndOfferTheRuleBasedBox', async () => {
    api([['POST', /\/attributes\/assist$/, { status: 'unavailable', understood: [], changes: [], skipped: [], message: 'AI is switched off for this environment (Settings, AI model). Use Find the fields instead' }]]);
    await openSystem('payment-svc');
    const assistant = screen.getByTestId('assistant');
    await userEvent.type(within(assistant).getByLabelText('Log sample'), LINE);
    await userEvent.click(within(assistant).getByRole('button', { name: 'Read this line' }));
    expect(await within(assistant).findByText(/AI is switched off for this environment/)).toBeInTheDocument();
    await userEvent.click(within(assistant).getByRole('button', { name: 'Find the fields without AI' }));
    expect(await screen.findByTestId('sample-box')).toBeInTheDocument();
    // and back again
    await userEvent.click(screen.getByRole('button', { name: 'Ask the attributes assistant instead' }));
    expect(await screen.findByTestId('assistant')).toBeInTheDocument();
  });

  it('shouldShowOnlyTheRuleBasedBoxInALinksOnlyProduct', async () => {
    api();
    await openSystem('payment-svc', { ...PRODUCT, investigationModeDefault: 'links_only' });
    expect(await screen.findByTestId('sample-box')).toBeInTheDocument();
    expect(screen.queryByTestId('assistant')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Ask the attributes assistant instead' })).not.toBeInTheDocument();
  });
});

describe('Same fields for the other systems (no AI)', () => {
  const detected = {
    format: 'keyvalue',
    fields: [
      { name: 'service', value: 'payment-svc', role: 'service', confidence: 'auto', targetType: 'system', targetId: 100, targetName: 'payment-svc', binding: 'any' },
      { name: 'kube_cluster_name', value: 'dev_aks', role: 'cluster', confidence: 'auto', targetType: 'platform', targetId: 10, targetName: 'AKS', binding: 'any' },
    ],
  };

  it('shouldOfferTheApplicationFieldToTheOtherSystemsOnThePlatformWithTheirOwnNamesAndSaveThemTogether', async () => {
    const { calls } = api([['POST', /\/attributes\/detect$/, detected]]);
    await openSystem('payment-svc');
    await userEvent.click(within(screen.getByTestId('assistant')).getByRole('button', { name: 'Find the fields without AI instead' }));
    const box = await screen.findByTestId('sample-box');
    await userEvent.type(within(box).getByLabelText('Sample'), LINE);
    await userEvent.click(within(box).getByRole('button', { name: 'Find the fields' }));
    const same = await within(box).findByTestId('same-fields');
    // order-api is on the same platform; the database has no logs of its own; Fraud Check runs elsewhere
    expect(within(same).getAllByRole('row').slice(1).map((r) => r.textContent)).toEqual(['order-apiservice']);
    expect(within(same).getByLabelText('Value of service for order-api')).toHaveValue('order-api');
    await userEvent.click(within(box).getByRole('button', { name: 'Save for 2 systems and check again' }));
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/attributes/changes'))).toHaveLength(1));
    const saved = (calls.find((c) => c.url.includes('/attributes/changes'))!.body as { changes: Array<{ ownerType: string; ownerId: number; name: string; value: string }> }).changes;
    expect(saved.map((c) => `${c.ownerType}:${c.ownerId}:${c.name}=${c.value}`)).toEqual([
      'system:100:service=payment-svc', 'platform:10:kube_cluster_name=dev_aks', 'system:102:service=order-api',
    ]);
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/attributes/check')).length).toBe(4));
  });

  it('shouldLetAUntickedSystemOut', async () => {
    const { calls } = api([['POST', /\/attributes\/detect$/, detected]]);
    await openSystem('payment-svc');
    await userEvent.click(within(screen.getByTestId('assistant')).getByRole('button', { name: 'Find the fields without AI instead' }));
    const box = await screen.findByTestId('sample-box');
    await userEvent.type(within(box).getByLabelText('Sample'), LINE);
    await userEvent.click(within(box).getByRole('button', { name: 'Find the fields' }));
    await userEvent.click(await within(box).findByLabelText('Use service for order-api'));
    await userEvent.click(within(box).getByRole('button', { name: 'Save and check again' }));
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/attributes/changes'))).toHaveLength(1));
    const saved = (calls.find((c) => c.url.includes('/attributes/changes'))!.body as { changes: unknown[] }).changes;
    expect(saved).toHaveLength(2);
  });
});
