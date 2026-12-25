import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { AttributesPage } from './AttributesPage';
import type { ProductDto } from '../api/types';
import { ENVS, PLATFORMS, PRODUCT, SYSTEMS, TOOLS, WORKFLOWS, mockApi, renderPage } from '../test/helpers';

const AI: ProductDto = { ...PRODUCT, investigationModeDefault: 'ai_assisted' };
const query = 'fetch logs | filter k8s.deployment.name == "payment-svc"';
const found = { toolId: 1, toolName: 'Dynatrace', vendor: 'dynatrace', status: 'found', count: 1234, query, message: 'Dynatrace: the search found 1234 records', durationMs: 420 };
const none = { ...found, status: 'none', count: 0, message: 'Dynatrace: the search found nothing' };
const skipped = { toolId: 2, toolName: 'Kibana', vendor: 'elastic', status: 'not_checked', query: 'kubernetes.deployment.name:"payment-svc"', message: 'Flowark reads only Dynatrace, Datadog and Splunk; Kibana stays links-only' };

const row = (layer: string, ownerType: string, ownerId: number, ownerName: string, name: string, value: string, status = 'used') =>
  ({ layer, ownerType, ownerId, ownerName, binding: 'any', name, value, role: 'application', status });
const view = (systemId: number, name: string, rows: unknown[]) => ({
  systemId, systemName: name, environmentId: 1,
  layers: [{ layer: 'platform', ownerId: 10, ownerName: 'AKS' }, { layer: 'system', ownerId: systemId, ownerName: name }],
  rows, effective: [{ name: 'k8s.deployment.name', value: name, role: 'application', layer: 'system', usedInQuery: true }],
  queries: [{ toolId: 1, toolName: 'Dynatrace', kind: 'log_search', query }, { toolId: 1, toolName: 'Dynatrace', kind: 'trace', query: 'service.name' }], warnings: [],
});
const detected = {
  format: 'logfmt',
  fields: [
    { name: 'service', value: 'payment-svc', role: 'service', confidence: 'auto', targetType: 'system', targetId: 100, targetName: 'payment-svc', binding: 'any' },
    { name: 'kubernetes.cluster', value: 'aks-prod', role: 'cluster', confidence: 'auto', targetType: 'platform', targetId: 10, targetName: 'AKS', binding: 'any' },
  ],
};
const plan = { valid: true, applied: true, items: [{ change: { action: 'set', ownerType: 'system', ownerId: 100, name: 'service' }, outcome: 'create' }], errors: [] };

type Route = Parameters<typeof mockApi>[0][number];
const api = (extra: Route[] = [], system100 = [row('system', 'system', 100, 'payment-svc', 'k8s.deployment.name', 'payment-svc')]) => mockApi([
  ...extra,
  ['GET', /\/systems\/100\/attributes(\?|$)/, view(100, 'payment-svc', system100)],
  ['GET', /\/systems\/101\/attributes(\?|$)/, view(101, 'ledger-db', [])],
  ['GET', /\/products\/1\/attributes(\?|$)/, { environmentId: 1, layers: [{ layer: 'product', ownerId: 1, ownerName: 'Demo' }], rows: [row('product', 'product', 1, 'Demo', 'index', 'payments')], effective: [], queries: [] }],
  ['POST', /\/attributes\/detect$/, detected],
  ['POST', /\/attributes\/changes/, plan],
  ['GET', /\/environments$/, ENVS], ['GET', /\/tools$/, TOOLS], ['GET', /\/platforms$/, PLATFORMS],
  ['GET', /\/systems(\?|$)/, SYSTEMS], ['GET', /\/workflows(\?|$)/, WORKFLOWS],
  ['POST', /\/systems\/100\/attributes\/check$/, { systemId: 100, systemName: 'payment-svc', environmentId: 1, windowMinutes: 1440, checks: [none, skipped] }],
  ['POST', /\/systems\/101\/attributes\/check$/, { systemId: 101, systemName: 'ledger-db', environmentId: 1, windowMinutes: 1440, message: 'No log tool covers this system, so there is no search to check', checks: [] }],
]);
const open = async (product: ProductDto = AI) => {
  renderPage(<AttributesPage />, '/attributes', undefined, product);
  const list = await screen.findByTestId('system-list');
  await within(list).findByTestId('row-payment-svc'); // the systems have loaded
  return list;
};
const checkAll = async () => userEvent.click(await screen.findByRole('button', { name: /Check all \d+ systems/ }));
/** In an AI Assisted product the assistant comes first; this switches to the rule-based paste box. */
const withoutAi = async () => {
  await userEvent.click(within(await screen.findByTestId('assistant')).getByRole('button', { name: 'Find the fields without AI instead' }));
  return screen.findByTestId('sample-box');
};

describe('Attributes & Tools: one page', () => {
  it('shouldBeOnePageWithoutTabsListingEverySystemAndTheCommonValues', async () => {
    api();
    const list = await open();
    expect(screen.queryByRole('tab')).not.toBeInTheDocument();
    expect(screen.queryByText('Learn from logs')).not.toBeInTheDocument();
    expect(within(list).getByTestId('row-common')).toHaveTextContent('Common to every system');
    expect(within(list).getByTestId('row-payment-svc')).toHaveTextContent('Not checked yet');
    expect(within(list).getByTestId('row-ledger-db')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Attributes common to every system' })).toBeInTheDocument();
  });

  it('shouldShowTheAttributesOfTheSystemOpenedAndTheSearchFlowarkRuns', async () => {
    api();
    const list = await open();
    await userEvent.click(within(list).getByTestId('row-payment-svc'));
    expect(await screen.findByRole('heading', { name: 'payment-svc in Development' })).toBeInTheDocument();
    const detail = screen.getByTestId('system-detail');
    const simple = await within(detail).findByTestId('attribute-rows');
    expect(await within(simple).findByText('k8s.deployment.name')).toBeInTheDocument();
    expect(simple).toHaveTextContent('This system');
    const search = await within(detail).findByTestId('search-Dynatrace');
    expect(search).toHaveTextContent('fetch logs | filter k8s.deployment.name');
    // the trace entry is not a log search: it lives under More
    expect(within(screen.getByTestId('searches')).queryByText('service.name')).not.toBeInTheDocument();
  });

  it('shouldCheckEverySystemOpenTheFirstProblemAndAskForOneSampleLine', async () => {
    const { calls } = api();
    await open();
    await checkAll();
    await waitFor(() => expect(screen.getByTestId('check-summary')).toHaveTextContent('2 of 2 systems checked: 0 found, 1 nothing found, 0 failed, 1 not checked'));
    const sent = calls.filter((c) => c.method === 'POST' && c.url.includes('/attributes/check'));
    expect(sent).toHaveLength(2);
    expect(sent[0].body).toEqual({ environmentId: 1, windowMinutes: 1440 });
    expect(screen.getByTestId('row-payment-svc')).toHaveTextContent('Nothing found');
    expect(screen.getByTestId('row-payment-svc')).toHaveTextContent('Not checked');
    expect(screen.getByTestId('row-ledger-db')).toHaveTextContent('No log tool covers this system');
    // the page lands on the system that needs attention, with the assistant open and asking for a line
    expect(await screen.findByRole('heading', { name: 'payment-svc in Development' })).toBeInTheDocument();
    const assistant = await screen.findByTestId('assistant');
    expect(assistant.closest('[hidden]')).toBeNull();
    expect(assistant).toHaveTextContent('Paste one log line of payment-svc');
    // without AI, the rule-based box says the same
    const box = await withoutAi();
    expect(within(box).getByRole('heading')).toHaveTextContent('Nothing found. Paste one log line of payment-svc as Dynatrace shows it');
    expect(within(screen.getByTestId('row-payment-svc')).getByRole('button', { name: 'Fix' })).toBeInTheDocument();
  });

  it('shouldKeepTheSampleBoxFoldedWhenLogsAreFound', async () => {
    api([['POST', /\/systems\/100\/attributes\/check$/, { systemId: 100, systemName: 'payment-svc', environmentId: 1, windowMinutes: 1440, checks: [found] }]]);
    const list = await open();
    await checkAll();
    await waitFor(() => expect(screen.getByTestId('check-summary')).toHaveTextContent('1 found'));
    expect(within(list).getByTestId('row-payment-svc')).toHaveTextContent('Logs found (1,234)');
    await userEvent.click(within(list).getByTestId('row-payment-svc'));
    await screen.findByRole('heading', { name: 'payment-svc in Development' });
    const assistant = await screen.findByTestId('assistant');
    expect(assistant.closest('[hidden]')).not.toBeNull(); // folded: only the "Learn from a sample log instead" link shows
    expect(screen.getByRole('button', { name: 'Learn from a sample log instead' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Learn from a sample log instead' }));
    expect(assistant.closest('[hidden]')).toBeNull();
    expect(within(within(list).getByTestId('row-payment-svc')).getByRole('button', { name: 'Open' })).toBeInTheDocument();
  });

  it('shouldFindTheFieldsFromASampleProposeTheirLevelsAndSaveThenCheckAgain', async () => {
    let checks = 0;
    const { calls } = api([['POST', /\/systems\/100\/attributes\/check$/, () => (++checks === 1
      ? { systemId: 100, systemName: 'payment-svc', environmentId: 1, windowMinutes: 1440, checks: [none] }
      : { systemId: 100, systemName: 'payment-svc', environmentId: 1, windowMinutes: 1440, checks: [found] })]]);
    await open();
    await checkAll();
    const box = await withoutAi();
    await userEvent.type(within(box).getByLabelText('Sample'), 'service=payment-svc kubernetes.cluster=aks-prod');
    await userEvent.click(within(box).getByRole('button', { name: 'Find the fields' }));
    const table = await within(box).findByTestId('learn-rows');
    const detect = calls.find((c) => c.url.endsWith('/attributes/detect'))!;
    expect(detect.body).toMatchObject({ systemId: 100, toolId: 1, environmentId: 1 });
    // each field comes with the level Flowark proposes: the service on the system, the cluster on the platform
    expect(within(table).getByLabelText('Saved on for service')).toHaveValue('system:100');
    expect(within(table).getByLabelText('Saved on for kubernetes.cluster')).toHaveValue('platform:10');
    await userEvent.click(within(box).getByRole('button', { name: 'Save and check again' }));
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/attributes/changes'))).toHaveLength(1));
    const saved = (calls.find((c) => c.url.includes('/attributes/changes'))!.body as { changes: Array<{ ownerType: string; name: string }> }).changes;
    expect(saved.map((c) => `${c.ownerType}:${c.name}`)).toEqual(['system:service', 'platform:kubernetes.cluster']);
    // the same system is checked again and now finds its logs
    await waitFor(() => expect(checks).toBe(2));
    await waitFor(() => expect(screen.getByTestId('row-payment-svc')).toHaveTextContent('Logs found (1,234)'));
  });

  it('shouldOfferTheSampleBoxForASystemWithNoAttributesEvenBeforeAnyCheck', async () => {
    api();
    const list = await open();
    await userEvent.click(within(list).getByTestId('row-ledger-db'));
    const assistant = await screen.findByTestId('assistant');
    expect(assistant.closest('[hidden]')).toBeNull();
    expect(within(await screen.findByTestId('attribute-rows')).getByText(/No attributes reach this view yet/)).toBeInTheDocument();
  });

  it('shouldHideTheCheckInLinksOnlyModeButStillOfferTheSampleBox', async () => {
    api();
    const list = await open({ ...PRODUCT, investigationModeDefault: 'links_only' });
    expect(within(list).getByRole('note')).toHaveTextContent('Links-Only mode');
    expect(within(list).getByRole('link', { name: 'Setup' })).toHaveAttribute('href', '/setup');
    expect(screen.queryByRole('button', { name: /Check all/ })).not.toBeInTheDocument();
    await userEvent.click(within(list).getByTestId('row-ledger-db'));
    const box = await screen.findByTestId('sample-box');
    expect(within(box).queryByRole('button', { name: 'Save and check again' })).not.toBeInTheDocument();
  });

  it('shouldListOnlyTheSystemsWithAProblemWhenAsked', async () => {
    api();
    const list = await open();
    await checkAll();
    await waitFor(() => expect(screen.getByTestId('check-summary')).toHaveTextContent('2 of 2'));
    await userEvent.click(within(list).getByRole('checkbox', { name: /Only problems/ }));
    expect(within(list).getByTestId('row-payment-svc')).toBeInTheDocument();
    expect(within(list).queryByTestId('row-ledger-db')).not.toBeInTheDocument();
  });

  it('shouldShowTheServerErrorOfOneSystemAndStillCheckTheOthers', async () => {
    api([['POST', /\/systems\/100\/attributes\/check$/, { message: 'Environment 1 was not found' }, 404]]);
    const list = await open();
    await checkAll();
    expect(await within(within(list).getByTestId('row-payment-svc')).findByRole('alert')).toHaveTextContent('Environment 1 was not found');
    expect(await within(list).findByText('No log tool covers this system, so there is no search to check')).toBeInTheDocument();
  });

  it('shouldKeepTheEveryLayerViewTheEffectiveFieldsAndTheOtherSearchesUnderMore', async () => {
    api([], [
      row('system', 'system', 100, 'payment-svc', 'k8s.deployment.name', 'payment-svc'),
      row('platform', 'platform', 10, 'AKS', 'k8s.cluster.name', 'old-cluster', 'overridden'),
    ]);
    const list = await open();
    await userEvent.click(within(list).getByTestId('row-payment-svc'));
    await screen.findByRole('heading', { name: 'payment-svc in Development' });
    const more = await screen.findByTestId('more');
    expect(more).not.toHaveAttribute('open');
    expect(within(more).getByRole('group', { name: 'Layers' })).toBeInTheDocument();
    expect(await within(more).findByText('old-cluster')).toBeInTheDocument(); // the overridden value shows only here
    expect(within(more).getByTestId('attribute-rows-detailed')).toHaveTextContent('overridden');
    expect(within(more).getByText('Effective fields')).toBeInTheDocument();
    expect(within(more).getByText('Final query per tool')).toBeInTheDocument();
    expect(within(more).getByLabelText('Identifier value')).toBeInTheDocument();
  });

  it('shouldNotShowAValueThatIsOverriddenInTheSimpleTable', async () => {
    api([], [
      row('system', 'system', 100, 'payment-svc', 'k8s.deployment.name', 'payment-svc'),
      row('platform', 'platform', 10, 'AKS', 'k8s.cluster.name', 'old-cluster', 'overridden'),
    ]);
    const list = await open();
    await userEvent.click(within(list).getByTestId('row-payment-svc'));
    const simple = (await screen.findAllByTestId('attribute-rows'))[0];
    await within(simple).findByText('k8s.deployment.name');
    expect(within(simple).queryByText('old-cluster')).not.toBeInTheDocument();
  });
});
