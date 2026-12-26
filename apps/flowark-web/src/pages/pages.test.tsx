import { QueryClient } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { ConfigurationPlan, TopologyView } from '../api/types';
import { entryLabel, protocolFamily } from '../api/types';
import { PlanViewer } from '../components/PlanViewer';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, WORKFLOWS, mockApi, renderPage, rowAction } from '../test/helpers';
import { InvestigatePage } from './InvestigatePage';
import { OrganizationsPage } from './OrganizationsPage';
import { PlatformsPage } from './PlatformsPage';
import { SettingsPage } from './SettingsPage';
import { SetupPage } from './SetupPage';
import { mergeAttributes, rowsFromAttributes } from './setup/StepAttributes';
import { environmentUrls, modeOf } from './setup/StepTools';
import { iconFor } from '../icons';
import { SystemsPage } from './SystemsPage';
import { TopologyGraph, WorkflowsPage } from './WorkflowsPage';
import { detailOf } from '../components/TopologyGraph';

const base = (extra: Parameters<typeof mockApi>[0] = []) =>
  mockApi([
    ['GET', /\/environments$/, ENVS],
    ['GET', /\/tools$/, TOOLS],
    ['GET', /\/platforms$/, PLATFORMS],
    ['GET', /\/systems(\?|$)/, SYSTEMS],
    ['GET', /\/workflows(\?|$)/, WORKFLOWS],
    ...extra,
  ]);

describe('InvestigatePage', () => {
  it('shouldRequireAnIdentifierWorkflowOrSystem', async () => {
    const { calls } = base();
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('identifier, a workflow or a system');
    expect(calls.some((c) => c.method === 'POST')).toBe(false);
  });

  it('shouldOfferRegionOnlyForMultiRegionEnvironments', async () => {
    base();
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Development' });
    expect(screen.queryByLabelText('Region')).not.toBeInTheDocument();
    await userEvent.selectOptions(screen.getByLabelText('Environment'), '2');
    const region = await screen.findByLabelText('Region');
    expect(within(region).getByRole('option', { name: 'eastus' })).toBeInTheDocument();
    expect(within(region).getByRole('option', { name: 'westus' })).toBeInTheDocument();
  });

  it('shouldSendModeARequestAndShowLinksAndMissingLinks', async () => {
    const { calls } = base([
      ['POST', /\/investigations$/, {
        mode: 'A', identifier: 'PAY-1', environmentId: 1, environmentName: 'dev', workflowId: 200,
        systems: [
          { systemId: 100, systemName: 'payment-svc', systemType: 'application', platformName: 'AKS', deployed: true, deployedIn: ['dev'] },
          { systemId: 101, systemName: 'ledger-db', systemType: 'database', platformName: 'AKS', deployed: true, deployedIn: ['dev'] },
        ],
        links: [{
          systemId: 100, systemName: 'payment-svc', systemType: 'application', toolName: 'Splunk', toolCategory: 'logging', kind: 'log_search',
          url: 'https://s.example/search?q=1', query: 'search index="pay" correlationId="PAY-1"', filters: 'index=pay',
          context: [{ fieldName: 'index', value: 'pay', source: 'system', usedInQuery: true }],
        }],
        missingLinks: [{ systemId: 101, systemName: 'ledger-db', reason: 'No tool configured for this system', code: 'no_tool' }],
        workflowLinks: [{ kind: 'trace', toolName: 'Dynatrace', missing: 'identifier_required', detail: 'A trace follows one request' }],
      }],
    ]);
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.type(screen.getByLabelText('Identifier value'), 'PAY-1');
    await userEvent.selectOptions(screen.getByLabelText('Workflow'), '200');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));

    const results = await screen.findByTestId('results');
    const row = within(results).getByTestId('row-payment-svc');
    expect(within(row).getByRole('link', { name: /Splunk/ })).toHaveAttribute('href', 'https://s.example/search?q=1');
    expect(within(results).getByTestId('row-ledger-db')).toHaveTextContent('No tool configured for this system');
    expect(within(results).getByTestId('workflow-links')).toHaveTextContent('Needs an identifier');

    const post = calls.find((c) => c.method === 'POST')!;
    expect(post.body).toMatchObject({ identifier: 'PAY-1', identifierRole: 'correlation_id', workflowId: 200, environmentId: 1 });
    expect(post.body).not.toHaveProperty('region');
    expect(post.body).not.toHaveProperty('errorsOnly');
  });

  it('shouldSendNoIdentifierWhenNoneIsChosenAndAskForErrorsOnly', async () => {
    const { calls } = base([
      ['POST', /\/investigations$/, { mode: 'C', environmentId: 1, environmentName: 'dev', workflowId: 200, systems: [], links: [], healthRows: [], missingLinks: [] }],
    ]);
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.type(screen.getByLabelText('Identifier value'), 'TO-BE-CLEARED');
    await userEvent.selectOptions(screen.getByLabelText('Identifier type'), 'none');
    expect(screen.getByLabelText('Identifier value')).toBeDisabled();
    expect(screen.getByLabelText('Identifier value')).toHaveValue('');
    await userEvent.selectOptions(screen.getByLabelText('Workflow'), '200');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    await screen.findByTestId('results');
    expect(calls.find((c) => c.method === 'POST')!.body).not.toHaveProperty('identifier');
    await userEvent.click(screen.getByLabelText('Errors only'));
    await waitFor(() => expect(calls.filter((c) => c.method === 'POST')).toHaveLength(2));
    expect(calls.filter((c) => c.method === 'POST')[1].body).toMatchObject({ errorsOnly: true, workflowId: 200 });
  });

  it('shouldResendWithExcludedFieldsAndRegion', async () => {
    const { calls } = base([
      ['POST', /\/investigations$/, {
        mode: 'B', identifier: 'X', environmentId: 2, environmentName: 'prod', regionUsed: 'westus', links: [], missingLinks: [], healthRows: [],
        aggregatedLink: { toolName: 'Splunk', url: 'https://s.example/all', filters: 'index="all"', context: [{ fieldName: 'index', value: 'all', source: 'product', usedInQuery: true }] },
        workflowLinks: [],
      }],
    ]);
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Development' });
    await userEvent.selectOptions(screen.getByLabelText('Environment'), '2');
    await userEvent.selectOptions(await screen.findByLabelText('Region'), 'westus');
    await userEvent.type(screen.getByLabelText('Identifier value'), 'X');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    expect(await screen.findByTestId('search-logs')).toHaveTextContent('Search in Splunk');
    await userEvent.click(screen.getByLabelText('index'));
    await userEvent.click(screen.getByRole('button', { name: 'Re-run' }));
    await waitFor(() => expect(calls.filter((c) => c.method === 'POST')).toHaveLength(2));
    expect(calls.filter((c) => c.method === 'POST')[1].body).toMatchObject({ region: 'westus', excludeFields: ['index'], environmentId: 2 });
  });

  it('shouldShowASystemThatIsNotDeployedAsAWarningRowAndOfferToShowIt', async () => {
    const { calls } = base([
      ['POST', /\/investigations$/, {
        mode: 'C', environmentId: 2, environmentName: 'prod', workflowId: 200, links: [], healthRows: [], workflowLinks: [],
        systems: [{ systemId: 100, systemName: 'fraud-check', systemType: 'application', platformName: 'AKS', deployed: false, deployedIn: ['dev'], warnings: ['Not deployed in prod'] }],
        missingLinks: [{ systemId: 100, systemName: 'fraud-check', reason: 'System does not run in environment prod', code: 'not_deployed' }],
      }],
    ]);
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.selectOptions(screen.getByLabelText('Workflow'), '200');
    await userEvent.selectOptions(screen.getByLabelText('Identifier type'), 'none');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    const row = await screen.findByTestId('row-fraud-check');
    expect(row).toHaveTextContent('Not deployed in');
    expect(row).toHaveTextContent('Its environments: dev');
    await userEvent.click(within(row).getByRole('button', { name: 'Show anyway' }));
    await waitFor(() => expect(calls.filter((c) => c.method === 'POST')).toHaveLength(2));
    expect(calls.filter((c) => c.method === 'POST')[1].body).toMatchObject({ showUndeployed: true });
  });

  it('shouldPointASystemWithoutOwnLogsAtItsCallers', async () => {
    base([
      ['POST', /\/investigations$/, {
        mode: 'A', identifier: 'c-1', environmentId: 1, environmentName: 'dev', workflowId: 200, links: [], healthRows: [], workflowLinks: [], missingLinks: [],
        systems: [
          { systemId: 100, systemName: 'payment-svc', systemType: 'application', platformName: 'AKS', deployed: true },
          { systemId: 101, systemName: 'ledger-db', systemType: 'database', platformName: 'AKS', deployed: true, logsFromSystemIds: [100] },
        ],
      }],
    ]);
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.type(screen.getByLabelText('Identifier value'), 'c-1');
    await userEvent.selectOptions(screen.getByLabelText('Workflow'), '200');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    expect(await screen.findByTestId('logs-from-101')).toHaveTextContent('No own logs. See payment-svc');
  });

  it('shouldShowHealthTableForModeC', async () => {
    base([
      ['POST', /\/investigations$/, {
        mode: 'C', environmentId: 1, environmentName: 'dev', workflowId: 200, links: [], missingLinks: [], workflowLinks: [],
        systems: [
          { systemId: 100, systemName: 'payment-svc', systemType: 'application', platformName: 'AKS', deployed: true },
          { systemId: 101, systemName: 'ledger-db', systemType: 'database', platformName: 'AKS', deployed: true },
        ],
        dashboards: [{ name: 'Payment board', url: 'https://d/x', ownerType: 'system', ownerName: 'payment-svc' }],
      }],
    ]);
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.selectOptions(screen.getByLabelText('Workflow'), '200');
    await userEvent.selectOptions(screen.getByLabelText('Identifier type'), 'none');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    const table = await screen.findByTestId('systems-table');
    expect(within(table).getAllByRole('row').length).toBeGreaterThanOrEqual(3);
    expect(within(table).getByRole('link', { name: /Payment board/ })).toHaveAttribute('href', 'https://d/x');
  });

  it('shouldShowApiErrors', async () => {
    base([['POST', /\/investigations$/, { status: 400, message: 'Region not on platform', details: [{ field: 'region', message: 'unknown' }] }, 400]]);
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.selectOptions(screen.getByLabelText('Workflow'), '200');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Region not on platform');
  });
});

describe('SystemsPage', () => {
  it('shouldListSystemsWithPlatformAndOwner', async () => {
    base();
    renderPage(<SystemsPage />);
    expect(await screen.findByText('payment-svc')).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'Payments' })).toBeInTheDocument();
    expect(screen.getAllByText('AKS').length).toBeGreaterThan(0);
    expect(screen.getByText('2 systems')).toBeInTheDocument();
  });

  it('shouldFilterByPlatformThroughTheApi', async () => {
    const { calls } = base();
    renderPage(<SystemsPage />);
    await screen.findByText('payment-svc');
    await userEvent.selectOptions(screen.getByLabelText('Filter by platform'), '10');
    await waitFor(() => expect(calls.some((c) => c.url.includes('platformId=10'))).toBe(true));
  });

  it('shouldFilterByTeamThroughTheApiAndOfferTheTeamsOfTheSystems', async () => {
    const { calls } = base();
    renderPage(<SystemsPage />);
    await screen.findByText('payment-svc');
    const select = screen.getByLabelText('Filter by team');
    expect(within(select).getByRole('option', { name: 'Payments' })).toBeInTheDocument();
    await userEvent.selectOptions(select, 'Payments');
    await waitFor(() => expect(calls.some((c) => c.url.includes('team=Payments'))).toBe(true));
  });

  it('shouldCreateASystemOnAPlatformWithAttributesAndMetadata', async () => {
    const { calls } = base([['POST', /\/systems$/, { id: 5, name: 'refund-svc' }, 201]]);
    renderPage(<SystemsPage />);
    await screen.findByText('payment-svc');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('Add system');
    await userEvent.type(within(form).getByLabelText('Name'), 'refund-svc');
    await userEvent.selectOptions(within(form).getByLabelText('Platform'), '10');
    expect(within(form).getByText(/Available in: dev, prod/)).toBeInTheDocument();
    await userEvent.click(within(form).getByText('+ Attribute entry'));
    await userEvent.selectOptions(within(form).getByLabelText('Entry 1 tool'), '1');
    await userEvent.type(within(form).getByLabelText('Entry 1 field 1 name'), 'index');
    await userEvent.type(within(form).getByLabelText('Entry 1 field 1 value'), 'refunds');
    await userEvent.click(within(form).getByText('+ Add'));
    await userEvent.type(within(form).getByLabelText('Metadata 1 key'), 'owner');
    await userEvent.type(within(form).getByLabelText('Metadata 1 value'), 'Payments');
    await userEvent.click(within(form).getByRole('button', { name: 'Save and continue' }));

    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    expect(calls.find((c) => c.method === 'POST')!.body).toEqual({
      name: 'refund-svc', platformId: 10, type: 'application',
      attributes: [{ toolId: 1, fields: [{ name: 'index', value: 'refunds' }] }],
      dashboards: [], metadata: { owner: 'Payments' },
    });
  });

  it('shouldKeepSaveDisabledWithoutAPlatform', async () => {
    base();
    renderPage(<SystemsPage />);
    await screen.findByText('payment-svc');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('Add system');
    await userEvent.type(within(form).getByLabelText('Name'), 'x');
    expect(within(form).getByRole('button', { name: 'Save and continue' })).toBeDisabled();
  });

  it('shouldShowServerErrorsOnSave', async () => {
    base([['POST', /\/systems$/, { status: 409, message: "A system named 'x' already exists" }, 409]]);
    renderPage(<SystemsPage />);
    await screen.findByText('payment-svc');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('Add system');
    await userEvent.type(within(form).getByLabelText('Name'), 'x');
    await userEvent.selectOptions(within(form).getByLabelText('Platform'), '10');
    await userEvent.click(within(form).getByRole('button', { name: 'Save and continue' }));
    expect(await within(form).findByRole('alert')).toHaveTextContent('already exists');
  });

  it('shouldDeleteAfterConfirmation', async () => {
    const { calls } = base([['DELETE', /\/systems\/100$/, undefined]]);
    renderPage(<SystemsPage />);
    const row = (await screen.findByText('payment-svc')).closest('tr')!;
    await rowAction(row, 'Delete');
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: /^Delete/ }));
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE')).toBe(true));
  });
});

describe('PlatformsPage', () => {
  it('shouldListPlatformsWithDefaultLocationAndEnvironments', async () => {
    base();
    renderPage(<PlatformsPage />);
    expect(await screen.findByText('AKS')).toBeInTheDocument();
    expect(screen.getByText('eastus ★')).toBeInTheDocument();
    expect(screen.getByText('all')).toBeInTheDocument();
    expect(screen.getByText('dev')).toBeInTheDocument();
  });

  it('shouldHideProviderForNonCloudAndKeepASingleDefaultLocation', async () => {
    const { calls } = base([['POST', /\/platforms$/, { id: 12 }, 201]]);
    renderPage(<PlatformsPage />);
    await screen.findByText('AKS');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('Add platform');
    expect(within(form).getByLabelText('Provider')).toBeInTheDocument();
    await userEvent.selectOptions(within(form).getByLabelText('Deployment model'), 'saas');
    expect(within(form).queryByLabelText('Provider')).not.toBeInTheDocument();

    await userEvent.type(within(form).getByLabelText('Name'), 'Stripe');
    await userEvent.click(within(form).getByText('+ Location'));
    await userEvent.type(within(form).getByLabelText('Location 1 name'), 'us');
    await userEvent.click(within(form).getByText('+ Location'));
    await userEvent.type(within(form).getByLabelText('Location 2 name'), 'eu');
    await userEvent.click(within(form).getByLabelText('Location 2 default'));
    expect(within(form).getByLabelText('Location 1 default')).not.toBeChecked();
    expect(within(form).getByLabelText('Location 2 default')).toBeChecked();
    await userEvent.click(within(form).getByRole('button', { name: 'Save and continue' }));

    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    const body = calls.find((c) => c.method === 'POST')!.body as Record<string, unknown>;
    expect(body).toMatchObject({ name: 'Stripe', deploymentModel: 'saas', environmentIds: [] });
    expect(body).not.toHaveProperty('provider');
    expect(body.locations).toEqual([{ name: 'us', default: false }, { name: 'eu', default: true }]);
  });

  it('shouldOfferPlatformTypesByKindInGroupsAndShowTheirLabel', async () => {
    const { calls } = base([['POST', /\/platforms$/, { id: 13 }, 201]]);
    renderPage(<PlatformsPage />);
    expect(await screen.findByText('Kubernetes')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('Add platform');
    const type = within(form).getByLabelText('Type');
    expect(within(type).getByRole('group', { name: 'Data' })).toBeInTheDocument();
    expect(within(type).getByRole('group', { name: 'SaaS and external' })).toBeInTheDocument();
    expect(within(type).queryByRole('option', { name: 'eks' })).not.toBeInTheDocument();
    await userEvent.type(within(form).getByLabelText('Name'), 'Salesforce');
    await userEvent.selectOptions(within(form).getByLabelText('Deployment model'), 'saas');
    await userEvent.selectOptions(type, 'CRM');
    await userEvent.click(within(form).getByRole('button', { name: 'Save and continue' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    expect(calls.find((c) => c.method === 'POST')!.body).toMatchObject({ name: 'Salesforce', type: 'crm' });
  });
});

describe('WorkflowsPage', () => {
  it('shouldListWorkflowsAndToggleFavorite', async () => {
    const { calls } = base([['PATCH', /\/workflows\/200\/favorite$/, {}]]);
    renderPage(<WorkflowsPage />);
    expect(await screen.findByLabelText('Favorite Payment Processing')).toBeInTheDocument();
    expect(screen.getByText('2 systems')).toBeInTheDocument();
    expect(screen.getByText('1 connections')).toBeInTheDocument();
    await userEvent.click(screen.getByLabelText('Favorite Payment Processing'));
    await waitFor(() => expect(calls.some((c) => c.method === 'PATCH')).toBe(true));
    expect(calls.find((c) => c.method === 'PATCH')!.body).toEqual({ favorite: true });
  });

  it('shouldRequireEntrySystemInsideTheWorkflow', async () => {
    base();
    renderPage(<WorkflowsPage />);
    await screen.findByText('Payment Processing');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('New workflow');
    await userEvent.type(within(form).getByLabelText('Name'), 'Refunds');
    await userEvent.click(within(form).getByLabelText(/payment-svc/));
    await userEvent.selectOptions(within(form).getByLabelText('Entry system'), '100');
    expect(within(form).getByRole('button', { name: 'Save and continue' })).toBeEnabled();
    await userEvent.click(within(form).getByLabelText(/payment-svc/));
    expect(within(form).getByRole('button', { name: 'Save and continue' })).toBeDisabled();
  });

  it('shouldCreateAWorkflowWithAConnection', async () => {
    const { calls } = base([['POST', /\/workflows$/, { id: 9 }, 201]]);
    renderPage(<WorkflowsPage />);
    await screen.findByText('Payment Processing');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('New workflow');
    await userEvent.type(within(form).getByLabelText('Name'), 'Refunds');
    await userEvent.click(within(form).getByLabelText(/payment-svc/));
    await userEvent.click(within(form).getByLabelText(/ledger-db/));
    await userEvent.selectOptions(within(form).getByLabelText('Entry system'), '100');
    await userEvent.click(within(form).getByText('+ Connection'));
    await userEvent.selectOptions(within(form).getByLabelText('Connection 1 from'), '100');
    await userEvent.selectOptions(within(form).getByLabelText('Connection 1 to'), '101');
    await userEvent.selectOptions(within(form).getByLabelText('Connection 1 protocol'), 'database_write');
    await userEvent.click(within(form).getByRole('button', { name: 'Save and continue' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    expect(calls.find((c) => c.method === 'POST')!.body).toEqual({
      name: 'Refunds',
      entryPoint: { systemId: 100, type: 'http', method: 'POST', endpoint: '/' },
      systemIds: [100, 101],
      connections: [{ fromSystemId: 100, toSystemId: 101, protocol: 'database_write', mode: 'sync' }],
    });
  });

  it('shouldStartAWorkflowFromAScheduleWithoutAMethodAndShowItOnTheCard', async () => {
    const { calls } = base([['POST', /\/workflows$/, { id: 9 }, 201]]);
    renderPage(<WorkflowsPage />);
    await screen.findByText('Payment Processing');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('New workflow');
    await userEvent.type(within(form).getByLabelText('Name'), 'Nightly report');
    await userEvent.click(within(form).getByLabelText(/payment-svc/));
    await userEvent.click(within(form).getByLabelText(/ledger-db/));
    await userEvent.selectOptions(within(form).getByLabelText('Entry system'), '100');
    expect(within(form).getByLabelText('Entry method')).toBeInTheDocument();
    await userEvent.selectOptions(within(form).getByLabelText('Entry type'), 'schedule');
    expect(within(form).queryByLabelText('Entry method')).not.toBeInTheDocument();
    expect(within(form).getByRole('button', { name: 'Save and continue' })).toBeDisabled();
    await userEvent.type(within(form).getByLabelText('Entry endpoint'), '0 2 * * *');
    await userEvent.click(within(form).getByText('+ Connection'));
    await userEvent.selectOptions(within(form).getByLabelText('Connection 1 from'), '100');
    await userEvent.selectOptions(within(form).getByLabelText('Connection 1 to'), '101');
    const protocol = within(form).getByLabelText('Connection 1 protocol');
    expect(within(protocol).getByRole('group', { name: 'Storage and files' })).toBeInTheDocument();
    await userEvent.selectOptions(protocol, 'object_storage_write');
    await userEvent.click(within(form).getByRole('button', { name: 'Save and continue' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    expect(calls.find((c) => c.method === 'POST')!.body).toMatchObject({
      entryPoint: { systemId: 100, type: 'schedule', endpoint: '0 2 * * *' },
      connections: [{ protocol: 'object_storage_write' }],
    });
    expect((calls.find((c) => c.method === 'POST')!.body as { entryPoint: object }).entryPoint).not.toHaveProperty('method');
    expect(entryLabel({ type: 'message', endpoint: 'orders.created' })).toBe('message orders.created');
    expect(entryLabel({ method: 'GET', endpoint: '/x' })).toBe('GET /x');
  });

  it('shouldDrawEveryNodeAndEdgeOfTheTopology', () => {
    const view: TopologyView = {
      workflowId: 1, workflowName: 'Pay',
      nodes: [
        { systemId: 1, name: 'web', type: 'application', entryPoint: true },
        { systemId: 2, name: 'db', type: 'database' },
      ],
      edges: [{ fromSystemId: 1, toSystemId: 2, protocol: 'http', mode: 'sync', hasCorrelationMapping: false }],
    };
    render(<TopologyGraph view={view} />);
    expect(screen.getByRole('img', { name: 'Topology of Pay' })).toBeInTheDocument();
    expect(screen.getByText('web')).toBeInTheDocument();
    expect(screen.getByText('db')).toBeInTheDocument();
    expect(screen.queryByText('application · entry')).not.toBeInTheDocument();
    expect(screen.getByText('http · sync')).toBeInTheDocument();
  });
});

describe('PlanViewer', () => {
  const plan: ConfigurationPlan = {
    valid: false, mode: 'merge', dryRun: true, applied: false,
    changes: [{ kind: 'system', name: 'a', action: 'create' }, { kind: 'tool', name: 'b', action: 'delete' }],
    errors: [{ pointer: '/systems/0/platform', message: "Unknown platform 'AKz'", suggestion: "Did you mean 'AKS'?" }],
    warnings: ['The product was renamed'],
  };

  it('shouldShowCountsErrorsSuggestionsAndWarnings', () => {
    render(<PlanViewer plan={plan} />);
    expect(screen.getByText('Not valid')).toBeInTheDocument();
    expect(screen.getByText('dry run')).toBeInTheDocument();
    expect(screen.getByText('1 create')).toBeInTheDocument();
    expect(screen.getByText('1 delete')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('/systems/0/platform');
    expect(screen.getByRole('alert')).toHaveTextContent("Did you mean 'AKS'?");
    expect(screen.getByRole('alert').textContent).not.toMatch(/did you mean.*did you mean/i);
    expect(screen.getByText('The product was renamed')).toBeInTheDocument();
  });
});

describe('SettingsPage', () => {
  const settingsBase = (extra: Parameters<typeof mockApi>[0] = []) =>
    base([
      ['GET', /\/settings\/essential$/, { productName: 'Demo', teams: ['Payments', 'Claims'] }],
      ['PUT', /\/settings\/essential$/, (c: { body?: unknown }) => c.body],
      ['PUT', /\/products\/1$/, { id: 1, name: 'Demo' }],
      ...extra,
    ]);

  it('shouldFollowTheOriginalWireframeWithOnlyTheNotYetBuiltSectionsGreyedOut', () => {
    settingsBase();
    renderPage(<SettingsPage />);
    const nav = screen.getByLabelText('Settings sections');
    for (const name of ['Product', 'Teams']) expect(within(nav).getByRole('button', { name })).toBeEnabled();
    // Connectors and AI Model are real sections now (they ask a Links-Only product to switch mode)
    for (const name of ['Connectors', 'AI Model']) expect(within(nav).getByRole('button', { name: new RegExp(name) })).toBeEnabled();
    for (const name of ['PII Masking', 'API Keys', 'Deployment']) {
      expect(within(nav).getByRole('button', { name: new RegExp(name) })).toBeDisabled();
    }
    // tools, environments and the JSON configuration live in Setup and Organizations now
    expect(within(nav).queryByText('Tools')).not.toBeInTheDocument();
    expect(within(nav).queryByText('Environments')).not.toBeInTheDocument();
    expect(within(nav).queryByText('Configuration')).not.toBeInTheDocument();
  });

  it('shouldSaveProductSettingsAndStayOnThePage', async () => {
    const { calls } = settingsBase();
    renderPage(<SettingsPage />);
    await userEvent.clear(screen.getByLabelText('Description'));
    await userEvent.type(screen.getByLabelText('Description'), 'New text');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved')).toBeInTheDocument();
    expect((calls.find((c) => c.method === 'PUT' && c.url.endsWith('/products/1'))!.body as { description: string }).description).toBe('New text');
    expect(screen.getByText('Product settings')).toBeInTheDocument();
  });

  it('shouldAddRemoveAndSaveTeamsWithTheirContactEmail', async () => {
    const { calls } = settingsBase();
    renderPage(<SettingsPage />);
    await userEvent.click(screen.getByRole('button', { name: 'Teams' }));
    expect(await screen.findByText('Payments')).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('E-mail of Payments'), 'payments@example.com');
    await userEvent.type(screen.getByLabelText('New team'), 'Integration');
    await userEvent.click(screen.getByRole('button', { name: 'Add team' }));
    await userEvent.type(screen.getByLabelText('E-mail of Integration'), 'int@example.com');
    const removeClaims = within(screen.getByText('Claims').closest('tr')!).getByRole('button', { name: 'Remove' });
    await userEvent.click(removeClaims);
    expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/settings/essential'))).toBe(false);
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved')).toBeInTheDocument();
    const body = calls.find((c) => c.method === 'PUT' && c.url.endsWith('/settings/essential'))!.body as { teams: string[]; teamEmails: Record<string, string> };
    expect(body.teams).toEqual(['Payments', 'Integration']);
    expect(body.teamEmails).toEqual({ Payments: 'payments@example.com', Integration: 'int@example.com' });
  });
});

describe('SetupPage', () => {
  const state = { currentStep: 1, completed: false, data: { productName: 'Demo', defaultMode: 'links_only', tools: [] } };
  const setupBase = (extra: Parameters<typeof mockApi>[0] = [], current: object = state) =>
    base([
      // routes earlier in the list win, so a test's own overrides go first
      ...extra,
      ['GET', /\/setup\/state$/, current],
      ['PUT', /\/setup\/state$/, (c: { body?: unknown }) => ({ ...current, currentStep: (c.body as { step: number }).step, data: (c.body as { data: unknown }).data })],
      ['GET', /\/settings\/essential$/, { productName: 'Demo', teams: ['Payments', 'Claims'] }],
      ['PUT', /\/settings\/essential$/, (c: { body?: unknown }) => c.body],
      ['PUT', /\/products\/1$/, { id: 1, name: 'Demo' }],
      ['PUT', /\/tools\/\d+$/, (c: { url: string }) => ({ id: Number(c.url.split('/').pop()) })],
      ['POST', /\/tools$/, { id: 77 }, 201],
      ['POST', /\/environments$/, { id: 9 }, 201],
      ['DELETE', /\/environments\/\d+$/, undefined],
      ['POST', /\/setup\/validate-tool$/, { valid: true, message: 'ok' }],
      ['POST', /\/setup\/complete$/, { ...current, completed: true, currentStep: 6 }],
      ['GET', /\/scope$/, {
        productId: 1, organizationId: 1,
        environments: [{ id: 1, name: 'dev', used: true, attributes: [], productCount: 1 }, { id: 2, name: 'prod', used: true, attributes: [], productCount: 1 }],
        tools: [{ id: 1, name: 'Splunk', used: false, attributes: [], productCount: 0 }],
      }],
      ['PUT', /\/scope\/environments\/\d+$/, { productId: 1, organizationId: 1, environments: [], tools: [] }],
      ['DELETE', /\/scope\/environments\/\d+$/, undefined],
      ['PUT', /\/scope\/tools\/\d+$/, { productId: 1, organizationId: 1, environments: [], tools: [] }],
      ['DELETE', /\/scope\/tools\/\d+$/, undefined],
    ]);

  it('shouldWalkThroughTheStepsAndApplyOnFinish', async () => {
    const { calls } = setupBase();
    renderPage(<SetupPage />);
    await screen.findByText('Let AI set up your product');
    await userEvent.click(screen.getByRole('button', { name: 'Continue without loading' }));
    await screen.findByText('Name your product');
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await screen.findByText('Choose how Flowark works');
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await screen.findByText('Connect your tools');
    await userEvent.click(await screen.findByLabelText('Splunk'));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/scope/tools/1'))).toBe(true));
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await screen.findByText('Review your setup');
    await userEvent.click(screen.getByRole('button', { name: 'Finish setup' }));
    expect(await screen.findByText('Setup applied.')).toBeInTheDocument();
    const saves = calls.filter((c) => c.method === 'PUT' && c.url.endsWith('/setup/state')).map((c) => (c.body as { step: number }).step);
    // moving into the summary saves the last step, because the summary step collects nothing for the wizard
    expect(saves).toEqual([2, 3, 5]);
    expect(calls.find((c) => c.url.endsWith('/setup/complete'))).toBeDefined();
  });

  it('shouldShowOrganizationEnvironmentsAsCheckboxesAndLetAProductSkipOneAndAddATeam', async () => {
    const { calls } = setupBase([], { ...state, currentStep: 2 });
    renderPage(<SetupPage />);
    await screen.findByText('Name your product');
    expect(await screen.findByLabelText('dev')).toBeChecked();
    expect(screen.getByLabelText('prod')).toBeChecked();
    expect(await screen.findByText('Payments')).toBeInTheDocument();
    // untick one: the product stops using it, the organization keeps it
    await userEvent.click(screen.getByLabelText('prod'));
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE' && c.url.endsWith('/scope/environments/2'))).toBe(true));
    await userEvent.click(screen.getByRole('button', { name: '+ Add team' }));
    await userEvent.type(screen.getByLabelText('New teams name'), 'Integration');
    await userEvent.click(screen.getByRole('button', { name: 'Add' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/settings/essential'))).toBe(true));
    expect((calls.find((c) => c.method === 'PUT' && c.url.endsWith('/settings/essential'))!.body as { teams: string[] }).teams)
      .toEqual(['Payments', 'Claims', 'Integration']);
  });

  it('shouldLoadAWholeProductFromJsonAndExplainTheFormat', async () => {
    const plan = { valid: true, mode: 'merge', dryRun: false, applied: true, changes: [{ action: 'create', kind: 'system', name: 'x' }], errors: [], warnings: [] };
    const { calls } = setupBase([
      ['PUT', /\/configuration/, plan],
      ['GET', /\/schemas\/product-definition$/, { properties: { product: { type: 'string', description: 'Product name' } }, required: ['product'] }],
    ]);
    renderPage(<SetupPage />);
    await screen.findByText('Let AI set up your product');
    await userEvent.click(screen.getByRole('button', { name: 'How is the JSON formatted?' }));
    const drawer = screen.getByLabelText('Product definition format');
    expect(await within(drawer).findByTestId('schema-readable')).toBeInTheDocument();
    expect(within(drawer).getByText('The smallest valid document')).toBeInTheDocument();
    await userEvent.click(within(drawer).getByRole('tab', { name: 'Raw schema' }));
    expect(within(drawer).getByLabelText('Raw JSON Schema')).toHaveTextContent('Product name');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Close' }));
    fireEvent.change(screen.getByLabelText('Definition JSON'), { target: { value: '{"version":"flowark/v1","product":"X"}' } });
    await userEvent.click(screen.getByRole('button', { name: 'Apply' }));
    expect(await screen.findByText('applied')).toBeInTheDocument();
    expect(await screen.findByText(/Product loaded/)).toBeInTheDocument();
    expect(calls.find((c) => c.method === 'PUT' && c.url.includes('/configuration'))!.url).toContain('mode=merge');
  });

  it('shouldStartUsingAnOrganizationToolForThisProduct', async () => {
    const { calls } = setupBase([], { ...state, currentStep: 4 });
    renderPage(<SetupPage />);
    await screen.findByText('Connect your tools');
    expect(await screen.findByLabelText('Splunk')).not.toBeChecked();
    await userEvent.click(screen.getByLabelText('Splunk'));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/scope/tools/1'))).toBe(true));
  });

  it('shouldSendTheToolsTheProductUsesWhenSavingTheToolsStepOfAProductSetUpByHand', async () => {
    // a product created by hand opens the wizard with no tools of its own; ticking one on step 4 must reach the save
    const { calls } = setupBase([], { ...state, currentStep: 4 });
    renderPage(<SetupPage />);
    await screen.findByText('Connect your tools');
    await userEvent.click(await screen.findByLabelText('Splunk'));
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await screen.findByText('Review your setup');
    const body = calls.find((c) => c.method === 'PUT' && c.url.endsWith('/setup/state'))!.body as { data: { tools: Array<{ name: string; baseUrl: string }> } };
    expect(body.data.tools).toEqual([{ name: 'Splunk', vendor: 'splunk', category: 'logging', baseUrl: 'https://s.example' }]);
  });

  it('shouldStopUsingAnOrganizationToolForThisProduct', async () => {
    const { calls } = setupBase([['GET', /\/scope$/, {
      productId: 1, organizationId: 1,
      environments: [{ id: 1, name: 'dev', used: true, attributes: [], productCount: 1 }, { id: 2, name: 'prod', used: true, attributes: [], productCount: 1 }],
      tools: [{ id: 1, name: 'Splunk', used: true, attributes: [], productCount: 1 }],
    }]], { ...state, currentStep: 4 });
    renderPage(<SetupPage />);
    await screen.findByText('Connect your tools');
    expect(await screen.findByLabelText('Splunk')).toBeChecked();
    await userEvent.click(screen.getByLabelText('Splunk'));
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE' && c.url.endsWith('/scope/tools/1'))).toBe(true));
  });

  it('shouldLinkToTheOrganizationWhenItHasNoTools', async () => {
    setupBase([['GET', /\/scope$/, { productId: 1, organizationId: 1, environments: [], tools: [] }]], { ...state, currentStep: 4 });
    renderPage(<SetupPage />);
    expect(await screen.findByText(/The organization has no tools yet/)).toBeInTheDocument();
  });

  it('shouldKeepFurthestProgressWhenGoingBackAndForward', async () => {
    const done = { ...state, currentStep: 5 };
    const { calls } = setupBase([], done);
    renderPage(<SetupPage />);
    await screen.findByText('Review your setup');
    await userEvent.click(screen.getByRole('button', { name: 'Back' }));
    await screen.findByText('Connect your tools');
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await screen.findByText('Review your setup');
    expect((calls.find((c) => c.method === 'PUT' && c.url.endsWith('/setup/state'))!.body as { step: number }).step).toBe(5);
  });

  it('shouldShowThreeModeCardsWithRcaNotAvailableYet', async () => {
    setupBase([], { ...state, currentStep: 3 });
    renderPage(<SetupPage />);
    await screen.findByText('Choose how Flowark works');
    expect(screen.getByRole('button', { name: 'Links-Only mode' })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: 'AI Assisted mode' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'AI Assisted RCA mode' })).toBeDisabled();
    expect(screen.getAllByText('Post-MVP')).toHaveLength(1);
  });

  it('shouldShowAiAssistedFirstAsTheMvpDefaultAndLinksOnlyAsTheNoDataMode', async () => {
    setupBase([], { ...state, currentStep: 3 });
    renderPage(<SetupPage />);
    await screen.findByText('Choose how Flowark works');
    const cards = screen.getAllByRole('button', { name: / mode$/ });
    expect(cards.map((c) => c.getAttribute('aria-label'))).toEqual(['AI Assisted mode', 'Links-Only mode', 'AI Assisted RCA mode']);
    expect(cards[0]).toHaveTextContent('MVP');
    expect(cards[0]).toHaveTextContent('Default');
    expect(cards[1]).toHaveTextContent('No data read');
    expect(cards[1]).not.toHaveTextContent('MVP');
    expect(screen.queryByText('New')).not.toBeInTheDocument();
  });

  it('shouldSaveAiAssistedAsTheProductModeAndExplainWhatItNeeds', async () => {
    const { calls } = setupBase([], { ...state, currentStep: 3 });
    renderPage(<SetupPage />);
    await screen.findByText('Choose how Flowark works');
    await userEvent.click(screen.getByRole('button', { name: 'AI Assisted mode' }));
    expect(screen.getByText('AI Assisted needs').parentElement).toHaveTextContent('dtctl');
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/products/1'))).toBe(true));
    expect((calls.find((c) => c.method === 'PUT' && c.url.endsWith('/products/1'))!.body as { investigationModeDefault: string }).investigationModeDefault).toBe('ai_assisted');
  });

  it('shouldListReadinessChecksAndLinkBackToTheStep', async () => {
    setupBase([], { ...state, currentStep: 5 });
    renderPage(<SetupPage />);
    await screen.findByText('Review your setup');
    expect(await screen.findByText(/Dynatrace has no address for/)).toBeInTheDocument();
    expect(screen.getByText('2 platform(s) in use')).toBeInTheDocument();
    expect(screen.getByText('1 workflow(s) defined')).toBeInTheDocument();
  });

  it('shouldHaveFiveStepsAndPointToPlatformsSystemsAndWorkflowsNext', async () => {
    setupBase([], { ...state, currentStep: 5 });
    renderPage(<SetupPage />);
    await screen.findByText('Review your setup');
    expect(screen.getAllByRole('button', { name: /^\d\. / }).map((b) => b.textContent)).toEqual(['1. Set up with AI', '2. Product', '3. Mode', '4. Tools', '5. Summary']);
    expect(screen.getByRole('heading', { name: 'Next: platforms and systems' })).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Open' }).map((a) => a.getAttribute('href'))).toEqual(expect.arrayContaining(['/platforms', '/workflows']));
  });

  it('shouldBlockContinueWithoutAProductName', async () => {
    setupBase([], { ...state, currentStep: 2, data: { ...state.data, productName: '' } });
    renderPage(<SetupPage />);
    await screen.findByText('Name your product');
    expect(screen.getByRole('button', { name: 'Save and continue' })).toBeDisabled();
  });
});

describe('Attribute helpers', () => {
  it('shouldMergeTableRowsIntoProductAttributesKeepingToolBoundEntries', () => {
    const existing = [
      { toolId: 1, fields: [{ name: 'index', value: 'x' }] },
      { fields: [{ name: 'cluster', value: 'old' }, { name: 'zone', value: 'eu', region: 'eu' }, { name: 'keep', value: 'k' }] },
    ];
    const merged = mergeAttributes(existing, [{ name: 'cluster', all: '', byEnv: { '1': 'dev-c', '2': 'prod-c' } }]);
    expect(merged[0]).toEqual(existing[0]);
    const plain = merged.slice(1).flatMap((e) => e.fields ?? []);
    expect(plain).toContainEqual({ name: 'keep', value: 'k' });
    expect(plain).toContainEqual({ name: 'zone', value: 'eu', region: 'eu' });
    expect(plain).toContainEqual({ name: 'cluster', value: 'prod-c', environmentId: 2 });
    expect(plain.find((f) => f.name === 'cluster' && f.value === 'old')).toBeUndefined();
    expect(rowsFromAttributes(merged).find((r) => r.name === 'cluster')!.byEnv['1']).toBe('dev-c');
  });

  it('shouldMapAddressModesToEnvironmentUrls', () => {
    const envs = ENVS as never;
    const base = { key: 'k', enabled: true, name: 'T', vendor: 'v', category: 'logging' as const, baseUrl: 'https://d', template: '', status: '' };
    expect(environmentUrls({ ...base, mode: 'same', urls: { prod: 'https://p' } }, envs)).toEqual([]);
    expect(environmentUrls({ ...base, mode: 'split', urls: { prod: 'https://p', nonprod: 'https://n' } }, envs))
      .toEqual([{ environmentId: 1, baseUrl: 'https://n' }, { environmentId: 2, baseUrl: 'https://p' }]);
    expect(environmentUrls({ ...base, mode: 'per', urls: { '1': 'https://one', '2': ' ' } }, envs)).toEqual([{ environmentId: 1, baseUrl: 'https://one' }]);
  });
});

describe('Configure section additions', () => {
  it('shouldShowCommaSeparatedWorkflowsTeamAndTechnologyInTheSystemsTable', async () => {
    base([['GET', /\/settings\/essential$/, { productName: 'Demo', teams: ['Payments'] }]]);
    renderPage(<SystemsPage />);
    const cell = await screen.findByTestId('workflows-payment-svc');
    expect(cell).toHaveTextContent('Payment Processing, Refunds');
    expect(screen.getByTestId('workflows-ledger-db')).toHaveTextContent('none');
    expect(screen.getByText('Spring Boot')).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'Payments' })).toBeInTheDocument();
  });

  it('shouldValidateWorkflowJsonThenApplyCreatingMissingSystemsOnAChosenPlatform', async () => {
    const preview = { valid: true, errors: [], items: [{ name: 'Refund', action: 'create', changes: [] }], missingSystems: ['fraud-api'] };
    const { calls } = base([
      ['POST', /\/workflows\/definitions\/validate$/, preview],
      ['PUT', /\/workflows\/definitions$/, { ...preview, applied: true }],
    ]);
    renderPage(<WorkflowsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('Workflow definition');
    fireEvent.change(within(card).getByLabelText('Workflow definition JSON'), { target: { value: '[{"name":"Refund"}]' } });
    await userEvent.click(within(card).getByRole('button', { name: 'Validate' }));
    expect(await screen.findByText('create')).toBeInTheDocument();
    expect(within(card).getByText(/Not in the inventory yet/)).toHaveTextContent('fraud-api');
    expect(within(card).getByRole('button', { name: 'Apply' })).toBeDisabled();
    await userEvent.selectOptions(within(card).getByLabelText('Platform for new systems'), '10');
    await userEvent.click(within(card).getByRole('button', { name: 'Apply' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/workflows/definitions'))).toBe(true));
    expect(calls.find((c) => c.method === 'PUT')!.body).toMatchObject({ content: '[{"name":"Refund"}]', mode: 'merge', dryRun: false, createMissingSystems: true, platformId: 10 });
    expect(await screen.findByText('Applied.')).toBeInTheDocument();
  });

  it('shouldShowSchemaErrorsFromValidate', async () => {
    base([['POST', /\/systems\/definitions\/validate$/, { valid: false, errors: ["bad: 'type' is required"], items: [{ name: 'bad', action: 'create', changes: [] }], missingSystems: [] }]]);
    renderPage(<SystemsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('System definition');
    fireEvent.change(within(card).getByLabelText('System definition JSON'), { target: { value: '{"name":"bad"}' } });
    await userEvent.click(within(card).getByRole('button', { name: 'Validate' }));
    expect(await screen.findByRole('alert')).toHaveTextContent("'type' is required");
  });

  it('shouldNeedTheDeleteConfirmationForSyncAndSendDryRun', async () => {
    const { calls } = base([['PUT', /\/systems\/definitions$/, { valid: true, errors: [], items: [{ name: 'ledger-db', action: 'delete', changes: ['not in the document'] }], missingSystems: [], mode: 'sync', dryRun: true }]]);
    renderPage(<SystemsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('System definition');
    fireEvent.change(within(card).getByLabelText('System definition JSON'), { target: { value: '[]' } });
    await userEvent.selectOptions(within(card).getByLabelText('Mode'), 'sync');
    expect(within(card).getByRole('button', { name: 'Apply' })).toBeDisabled();
    await userEvent.click(within(card).getByRole('button', { name: 'Dry run' }));
    expect(await screen.findByText(/Dry run: this is what Apply would do/)).toBeInTheDocument();
    expect(screen.getByText('delete')).toBeInTheDocument();
    expect(calls.find((c) => c.method === 'PUT')!.body).toMatchObject({ mode: 'sync', dryRun: true });
    await userEvent.click(within(card).getByLabelText('I understand items not in the document will be deleted'));
    expect(within(card).getByRole('button', { name: 'Apply' })).toBeEnabled();
  });

  it('shouldLayOutAWideTopologyLeftToRightInsideAHorizontalScrollContainer', () => {
    const nodes = Array.from({ length: 8 }, (_, i) => ({ systemId: i + 1, name: `s${i + 1}`, type: i % 2 ? 'database' : 'application', entryPoint: i === 0 }));
    const edges = nodes.slice(1).map((n) => ({ fromSystemId: n.systemId - 1, toSystemId: n.systemId, protocol: 'http' as const, mode: 'sync' }));
    render(<TopologyGraph view={{ workflowId: 1, workflowName: 'Long', nodes, edges }} />);
    expect(screen.getByTestId('topology-scroll')).toHaveClass('topo-scroll');
    const svg = screen.getByRole('img', { name: 'Topology of Long' });
    expect(Number(svg.getAttribute('width'))).toBeGreaterThan(1500);
    expect(screen.getAllByText('database').length).toBeGreaterThan(0);
  });
});

describe('Topology details and icons', () => {
  const view: TopologyView = {
    workflowId: 1, workflowName: 'Pay',
    nodes: [
      { systemId: 1, name: 'payment-svc', type: 'application', entryPoint: true },
      { systemId: 2, name: 'ledger-db', type: 'database' },
    ],
    edges: [{ connectionId: 7, fromSystemId: 1, toSystemId: 2, protocol: 'database_write', mode: 'sync', label: 'ledger_entries' }],
  };
  const connections = [{
    id: 7, fromSystemId: 1, fromSystemName: 'payment-svc', toSystemId: 2, toSystemName: 'ledger-db', protocol: 'database_write' as const, mode: 'sync' as const,
    label: 'ledger_entries', request: { fields: ['amount', 'currency'] }, response: { successCodes: [200], errorCodes: [500], responseFields: ['status'] },
    logHints: { request: { headers: [{ name: 'X-Correlation-Id' }], params: [{ name: 'orderId', location: 'query' }] } },
  }];
  const systems = {
    1: { id: 1, name: 'payment-svc', type: 'application', platformName: 'AKS', metadata: { framework: 'Spring Boot 3', owner: 'Payments' } },
    2: { id: 2, name: 'ledger-db', type: 'database', metadata: { databasetype: 'PostgreSQL 15' } },
  };

  it('shouldShowOnlyNameProtocolAndEndpointAndRevealTheRestOnHover', async () => {
    render(<TopologyGraph view={view} systems={systems} connections={connections} />);
    expect(screen.getByText('payment-svc')).toBeInTheDocument();
    expect(screen.getByText('database write · sync')).toBeInTheDocument();
    expect(screen.getByText('table ledger_entries')).toBeInTheDocument();
    expect(screen.queryByText('amount')).not.toBeInTheDocument();
    const edge = document.querySelector('[data-edge="7"]')!;
    fireEvent.mouseMove(edge, { clientX: 100, clientY: 100 });
    const tip = await screen.findByRole('tooltip');
    expect(within(tip).getByText('amount')).toBeInTheDocument();
    expect(within(tip).getByText('X-Correlation-Id')).toBeInTheDocument();
    expect(within(tip).getByText('orderId (query)')).toBeInTheDocument();
    expect(within(tip).getByText('500')).toBeInTheDocument();
    expect(within(tip).getByText('status')).toBeInTheDocument();
    fireEvent.mouseMove(document.querySelector('[data-node="1"]')!, { clientX: 20, clientY: 20 });
    expect(within(await screen.findByRole('tooltip')).getByText('Spring Boot 3')).toBeInTheDocument();
  });

  it('shouldDrawTheBrandIconOfEachSystem', () => {
    render(<TopologyGraph view={view} systems={systems} connections={connections} />);
    expect(document.querySelector('[data-icon="spring-boot"]')).not.toBeNull();
    expect(document.querySelector('[data-icon="postgresql"]')).not.toBeNull();
  });

  it('shouldResolveIconsFromMetadataThenFrameworkThenType', () => {
    expect(iconFor({ type: 'application', metadata: { icon: 'kafka' } })).toMatchObject({ kind: 'brand', key: 'kafka' });
    expect(iconFor({ type: 'application', metadata: { icon: 'https://x.example/i.svg' } })).toEqual({ kind: 'url', url: 'https://x.example/i.svg' });
    expect(iconFor({ type: 'application', platformName: 'AWS Lambda' })).toMatchObject({ key: 'lambda' });
    expect(iconFor({ type: 'messaging', platformName: 'Confluent Cloud' })).toMatchObject({ key: 'kafka' });
    expect(iconFor({ type: 'database', metadata: { framework: 'Oracle 19c' } })).toMatchObject({ key: 'oracle' });
    expect(iconFor({ type: 'database' })).toEqual({ kind: 'generic', type: 'database' });
  });

  it('shouldDescribeWhatEachProtocolReaches', () => {
    expect(detailOf({ protocol: 'http', label: 'POST /pay' })).toBe('POST /pay');
    expect(detailOf({ protocol: 'database_read', label: 'claims_header' })).toBe('table claims_header');
    expect(detailOf({ protocol: 'kafka', label: 'x', logHints: { request: { topic: 'payments.completed', consumerGroup: 'cg' } } })).toBe('payments.completed · group cg');
    expect(detailOf({ protocol: 'service_bus', label: 'invoice-requests' })).toBe('invoice-requests');
    expect(detailOf({ protocol: 'object_storage_write', label: 'labels/' })).toBe('labels/');
    expect(protocolFamily('cache_read')).toBe('cache');
    expect(protocolFamily('pubsub')).toBe('messaging');
    expect(protocolFamily('file_write')).toBe('file');
  });
});

describe('Save and continue on list pages', () => {
  it('shouldKeepTheSystemFormOpenOnSaveAndUpdateTheSameSystemNextTime', async () => {
    const { calls } = base([
      ['POST', /\/systems$/, { id: 55, name: 'refund-svc' }, 201],
      ['PUT', /\/systems\/55$/, { id: 55, name: 'refund-svc' }],
      ['GET', /\/settings\/essential$/, { productName: 'Demo', teams: [] }],
    ]);
    renderPage(<SystemsPage />);
    await screen.findByText('payment-svc');
    await userEvent.click(screen.getByRole('button', { name: 'Manual' }));
    const form = await screen.findByLabelText('Add system');
    await userEvent.type(within(form).getByLabelText('Name'), 'refund-svc');
    await userEvent.selectOptions(within(form).getByLabelText('Platform'), '10');
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    expect(await within(form).findByText('Saved')).toBeInTheDocument();
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/systems/55'))).toBe(true));
    expect(calls.filter((c) => c.method === 'POST' && c.url.endsWith('/systems'))).toHaveLength(1);
    await userEvent.click(within(form).getByRole('button', { name: 'Back' }));
    await waitFor(() => expect(screen.queryByLabelText('Add system')).not.toBeInTheDocument());
  });
});

describe('Tool address modes', () => {
  const envs = ENVS as never;
  const tool = (urls: Array<[number, string]>, baseUrl?: string) => ({ id: 1, name: 'T', vendor: 'v', category: 'logging' as const, baseUrl, environments: urls.map(([environmentId, u]) => ({ environmentId, baseUrl: u })) });

  it('shouldRestoreTheSavedAddressModeWhenReopened', () => {
    expect(modeOf(tool([]), envs).mode).toBe('same');
    expect(modeOf(tool([[1, 'https://d'], [2, 'https://d']], 'https://d'), envs).mode).toBe('same');
    expect(modeOf(tool([[1, 'https://nonprod'], [2, 'https://prod']], 'https://prod'), envs)).toEqual({ mode: 'split', urls: { prod: 'https://prod', nonprod: 'https://nonprod' } });
    expect(modeOf(tool([[1, 'https://one']], 'https://base'), envs).mode).toBe('split');
    const three = [...ENVS, { id: 3, name: 'uat', label: 'UAT', multiRegion: false }] as never;
    expect(modeOf(tool([[1, 'https://a'], [3, 'https://b']], 'https://p'), three).mode).toBe('per');
  });
});

describe('Organization Tools tab shows what was saved', () => {
  const org = { id: 1, name: 'Default organization', productCount: 0, environmentCount: 2, toolCount: 1 };

  it('shouldNotBuildRowsFromStaleCachedToolsAfterComingBack', async () => {
    const fresh = [
      { id: 1, name: 'Splunk', vendor: 'splunk', category: 'logging', baseUrl: 'https://splunk.prod.example', environments: [{ environmentId: 1, baseUrl: 'https://splunk.nonprod.example' }], productIds: [] },
    ];
    mockApi([
      ['GET', /\/organizations$/, [org]],
      ['GET', /\/organizations\/1$/, org],
      ['GET', /\/organizations\/1\/environments$/, ENVS.map((e) => ({ ...e, productIds: [] }))],
      ['GET', /\/organizations\/1\/tools$/, fresh],
      ['GET', /\/products$/, []],
    ]);
    const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 0 } } });
    // the cache still holds the tools as they were before the save
    client.setQueryData(['org', 1, 'tools'], [{ id: 1, name: 'Splunk', vendor: 'splunk', category: 'logging', baseUrl: 'https://old.example', environments: [], productIds: [] }]);
    client.setQueryData(['org', 1, 'environments'], ENVS.map((e) => ({ ...e, productIds: [] })));
    renderPage(<OrganizationsPage />, '/', client);
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    expect(await screen.findByText('Prod and non-prod ▸')).toBeInTheDocument();
    expect(screen.getByLabelText('Splunk default address')).toHaveValue('https://splunk.prod.example');
    await userEvent.click(screen.getByRole('radio', { name: 'Configure Splunk' }));
    expect(screen.getByLabelText('Production address')).toHaveValue('https://splunk.prod.example');
    expect(screen.getByLabelText('Non-production address')).toHaveValue('https://splunk.nonprod.example');
  });

  it('shouldKeepAllThreeAddressModesAcrossSaveAndReopen', async () => {
    const saved: Record<string, unknown> = {};
    const { calls } = mockApi([
      ['GET', /\/organizations$/, [org]],
      ['GET', /\/organizations\/1$/, org],
      ['GET', /\/organizations\/1\/environments$/, ENVS.map((e) => ({ ...e, productIds: [] }))],
      ['GET', /\/organizations\/1\/tools$/, () => [{ id: 1, name: 'Splunk', vendor: 'splunk', category: 'logging', productIds: [], ...saved }]],
      ['PUT', /\/organizations\/1\/tools\/1$/, (c: { body?: unknown }) => { Object.assign(saved, c.body); return { id: 1 }; }],
      ['GET', /\/products$/, []],
    ]);
    const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 0 } } });
    const scenarios: Array<{ pick: RegExp; fill: Array<[string, string]>; shown: string }> = [
      { pick: /Production and non-production/, fill: [['Production address', 'https://p'], ['Non-production address', 'https://n']], shown: 'Prod and non-prod ▸' },
      { pick: /A separate address per environment/, fill: [['Address for dev', 'https://d'], ['Address for prod', 'https://pr']], shown: 'Per environment ▸' },
      { pick: /Same address everywhere/, fill: [], shown: 'Same address ▸' },
    ];
    for (const sc of scenarios) {
      const view = renderPage(<OrganizationsPage />, '/', client);
      await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
      await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
      await screen.findByLabelText('Splunk default address');
      await userEvent.click(screen.getByRole('button', { name: 'Edit Splunk' }));
      if (!(screen.getByLabelText('Splunk default address') as HTMLInputElement).value) {
        await userEvent.type(screen.getByLabelText('Splunk default address'), 'https://default');
      }
      await userEvent.click(screen.getByLabelText(sc.pick));
      for (const [label, value] of sc.fill) {
        await userEvent.clear(screen.getByLabelText(label));
        await userEvent.type(screen.getByLabelText(label), value);
      }
      await userEvent.click(screen.getByRole('button', { name: 'Save tool' }));
      await screen.findByRole('status');
      view.unmount();
      const second = renderPage(<OrganizationsPage />, '/', client);
      await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
      await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
      const field = await screen.findByLabelText('Splunk default address');
      expect(within(field.closest('tr')!).getByText(sc.shown)).toBeInTheDocument();
      second.unmount();
    }
    expect(calls.filter((c) => c.method === 'PUT' && c.url.endsWith('/organizations/1/tools/1'))).toHaveLength(3);
  }, 30000);

  it('shouldMakeASavedToolEditableWithEditCancelWithoutSavingAndGoBackToReadOnlyAfterSave', async () => {
    const stored = { id: 1, name: 'Splunk', vendor: 'splunk', category: 'logging', links: ['log_search'], baseUrl: 'https://splunk.old', environments: [], productIds: [] };
    const { calls } = mockApi([
      ['GET', /\/organizations$/, [org]],
      ['GET', /\/organizations\/1$/, org],
      ['GET', /\/organizations\/1\/environments$/, ENVS.map((e) => ({ ...e, productIds: [] }))],
      ['GET', /\/organizations\/1\/tools$/, [stored]],
      ['PUT', /\/organizations\/1\/tools\/1$/, { id: 1 }],
      ['GET', /\/catalog\/dialects$/, [{ vendor: 'splunk', label: 'Splunk', version: '1', links: ['log_search'] }, { vendor: 'datadog', label: 'Datadog', version: '1', links: ['log_search', 'service'] }]],
      ['GET', /\/products$/, []],
    ]);
    renderPage(<OrganizationsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    const address = await screen.findByLabelText('Splunk default address');
    expect(address).toHaveAttribute('readonly');
    expect(screen.getByRole('button', { name: 'Save tool' })).toBeDisabled();

    // Edit, change, Cancel edit: nothing is sent and the stored value is back
    await userEvent.click(screen.getByRole('button', { name: 'Edit Splunk' }));
    await userEvent.clear(address);
    await userEvent.type(address, 'https://splunk.typed');
    await userEvent.click(screen.getByRole('button', { name: 'Cancel edit' }));
    expect(screen.getByLabelText('Splunk default address')).toHaveValue('https://splunk.old');
    expect(screen.getByLabelText('Splunk default address')).toHaveAttribute('readonly');
    expect(calls.some((c) => c.method === 'PUT')).toBe(false);

    // Edit, change the vendor and the address, Save tool: sent once, then read only again
    await userEvent.click(screen.getByRole('button', { name: 'Edit Splunk' }));
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Vendor' }), 'datadog');
    // the name follows the vendor while it still is the vendor's default name
    const edited = screen.getByLabelText('Datadog default address');
    await userEvent.clear(edited);
    await userEvent.type(edited, 'https://dd.new');
    await userEvent.click(screen.getByRole('button', { name: 'Save tool' }));
    await waitFor(() => expect(calls.filter((c) => c.method === 'PUT')).toHaveLength(1));
    expect(calls.find((c) => c.method === 'PUT')!.body).toMatchObject({ vendor: 'datadog', baseUrl: 'https://dd.new' });
    await waitFor(() => expect(screen.getByLabelText('Datadog default address')).toHaveAttribute('readonly'));
    expect(screen.getByRole('button', { name: 'Edit Datadog' })).toBeInTheDocument();
  });
});

describe('DataTable on Platforms', () => {
  it('shouldSearchSortAndResizeColumns', async () => {
    base();
    renderPage(<PlatformsPage />);
    await screen.findByText('Salesforce');
    const names = () => screen.getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell')[0].textContent);
    expect(names()).toEqual(['AKS', 'Salesforce']);
    await userEvent.click(screen.getByRole('button', { name: 'Sort by Name' }));
    await userEvent.click(screen.getByRole('button', { name: 'Sort by Name' }));
    expect(names()).toEqual(['Salesforce', 'AKS']);
    await userEvent.type(screen.getByLabelText('Search'), 'saas');
    expect(names()).toEqual(['Salesforce']);
    await userEvent.clear(screen.getByLabelText('Search'));
    const handle = screen.getByRole('separator', { name: 'Resize Name' });
    const col = () => document.querySelectorAll('col')[0] as HTMLElement;
    const before = parseInt(col().style.width, 10);
    fireEvent.mouseDown(handle, { clientX: 100 });
    fireEvent.mouseMove(document, { clientX: 160 });
    fireEvent.mouseUp(document);
    expect(parseInt(col().style.width, 10)).toBe(before + 60);
  });

  it('shouldShowEditAndRemoveAsIconButtonsThatDoNotWrap', async () => {
    base();
    renderPage(<PlatformsPage />);
    await screen.findByText('Salesforce');
    const row = screen.getByText('Salesforce').closest('tr')!;
    expect(within(row).getByRole('button', { name: 'Edit' }).querySelector('svg')).not.toBeNull();
    expect(within(row).getByRole('button', { name: 'Remove' }).querySelector('svg')).not.toBeNull();
    expect(within(row).getByRole('button', { name: 'Remove' })).toHaveAttribute('title', 'Remove Salesforce');
  });
});

describe('Topology folds repeated calls', () => {
  const tables = ['ledger_entries', 'audit_log', 'balances', 'outbox_events', 'settlements'];
  const view: TopologyView = {
    workflowId: 1, workflowName: 'Settle',
    nodes: [
      { systemId: 1, name: 'payment-api', type: 'application', entryPoint: true },
      { systemId: 2, name: 'payments-db', type: 'database' },
      { systemId: 3, name: 'kafka', type: 'messaging' },
    ],
    edges: [
      { connectionId: 10, fromSystemId: 1, toSystemId: 2, protocol: 'database_read', mode: 'sync', label: 'payments' },
      ...tables.map((t, i) => ({ connectionId: 20 + i, fromSystemId: 1, toSystemId: 2, protocol: 'database_write' as const, mode: 'sync', label: t })),
      { connectionId: 30, fromSystemId: 1, toSystemId: 3, protocol: 'kafka', mode: 'async', label: 'payments.settled' },
    ],
  };
  const connections = view.edges.map((e) => ({
    id: e.connectionId, fromSystemId: e.fromSystemId, toSystemId: e.toSystemId, fromSystemName: 'payment-api', toSystemName: 'payments-db',
    protocol: e.protocol!, mode: e.mode as 'sync' | 'async', label: e.label, request: { fields: [`col_${e.label}`] },
  }));

  it('shouldShowOneArrowForFiveTableWritesAndListThemOnHover', async () => {
    render(<TopologyGraph view={view} connections={connections as never} />);
    expect(screen.getByText('5 tables')).toBeInTheDocument();
    expect(screen.queryByText('table ledger_entries')).not.toBeInTheDocument();
    expect(document.querySelectorAll('[data-collapsed="5"]')).toHaveLength(1);
    // the read stays its own arrow and the two protocols do not hide each other
    expect(screen.getByText('table payments')).toBeInTheDocument();
    fireEvent.mouseMove(document.querySelector('[data-collapsed="5"]')!, { clientX: 50, clientY: 50 });
    const tip = await screen.findByRole('tooltip');
    for (const t of tables) expect(within(tip).getByText(`table ${t}`)).toBeInTheDocument();
  });

  it('shouldExpandToOneArrowPerTableWhenTheDatabaseIsClickedAndFoldAgain', async () => {
    render(<TopologyGraph view={view} connections={connections as never} />);
    const toggle = () => document.querySelector('[data-node="2"]')!;
    fireEvent.click(toggle());
    for (const t of tables) expect(screen.getByText(`table ${t}`)).toBeInTheDocument();
    expect(screen.queryByText('5 tables')).not.toBeInTheDocument();
    expect(document.querySelectorAll('[data-collapsed]')).toHaveLength(0);
    fireEvent.click(toggle());
    expect(screen.getByText('5 tables')).toBeInTheDocument();
  });

  it('shouldGrowTheDatabaseToFitEveryArrivingCall', () => {
    render(<TopologyGraph view={view} connections={connections as never} />);
    fireEvent.click(document.querySelector('[data-node="2"]')!);
    const rect = document.querySelector('[data-node="2"] rect')!;
    expect(Number(rect.getAttribute('height'))).toBeGreaterThan(100);
  });
});

describe('OrganizationsPage', () => {
  const org = { id: 1, name: 'Default organization', productCount: 0, environmentCount: 1, toolCount: 0 };
  const orgsBase = (extra: Parameters<typeof mockApi>[0] = []) =>
    mockApi([
      // routes earlier in the list win, so a test's own overrides go first
      ...extra,
      ['GET', /\/organizations$/, [org]],
      ['GET', /\/organizations\/1$/, org],
      ['GET', /\/organizations\/1\/environments$/, [{ id: 1, name: 'production', label: 'Production', multiRegion: false, productIds: [] }]],
      ['GET', /\/organizations\/1\/tools$/, []],
      ['GET', /\/products$/, []],
    ]);

  it('shouldSaveAnEnvironmentWithOneButtonCloseTheFormAndReopenItWithEdit', async () => {
    const { calls } = orgsBase([['POST', /\/organizations\/1\/environments$/, { id: 3 }, 201], ['PUT', /\/organizations\/1\/environments\/1$/, { id: 1 }]]);
    renderPage(<OrganizationsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await screen.findByText('production');
    await userEvent.click(screen.getByRole('button', { name: '+ Add environment' }));
    const form = await screen.findByLabelText('Environment form');
    await userEvent.type(within(form).getByLabelText('Name'), 'dr');
    await userEvent.click(within(form).getByLabelText(/Multi-region/));
    expect(within(form).queryByRole('button', { name: 'Save and close' })).not.toBeInTheDocument();
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    // saving closes the form, so adding another environment means pressing "+ Add environment" again
    await waitFor(() => expect(screen.queryByLabelText('Environment form')).not.toBeInTheDocument());
    expect(await screen.findByText('Saved environment dr.')).toBeInTheDocument();
    expect(calls.find((c) => c.method === 'POST' && c.url.endsWith('/environments'))!.body).toEqual({ name: 'dr', label: '', multiRegion: true });
    // Edit brings the environment back into the form
    await userEvent.click(screen.getByRole('button', { name: /Edit/ }));
    const again = await screen.findByLabelText('Environment form');
    expect(within(again).getByLabelText('Name')).toHaveValue('production');
    await userEvent.clear(within(again).getByLabelText('Label'));
    await userEvent.type(within(again).getByLabelText('Label'), 'Prod EU');
    await userEvent.click(within(again).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.url.endsWith('/environments/1'))).toBe(true));
    await waitFor(() => expect(screen.queryByLabelText('Environment form')).not.toBeInTheDocument());
  });

  it('shouldOpenTheToolsTabOfAnOrganizationWithNoToolsAndAddOne', async () => {
    orgsBase();
    renderPage(<OrganizationsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    expect(await screen.findByText(/No tools yet/)).toBeInTheDocument();
    expect(screen.queryByText('Configure a tool')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /Add another tool/ }));
    expect(screen.queryByText(/No tools yet/)).not.toBeInTheDocument();
    expect(screen.getByText('Configure a tool')).toBeInTheDocument();
    expect(screen.getByLabelText('Name of custom tool')).toBeInTheDocument();
  });

  it('shouldShowTheSetupStyleToolsEditorWithAddressModeAndTemplate', async () => {
    orgsBase([['GET', /\/organizations\/1\/tools$/, [{ id: 5, name: 'Splunk', vendor: 'splunk', category: 'logging', baseUrl: 'https://s.example', environments: [], productIds: [] }]]]);
    renderPage(<OrganizationsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    expect(await screen.findByText('Connect your tools')).toBeInTheDocument();
    expect(screen.getByText('Configure a tool')).toBeInTheDocument();
    expect(screen.getByLabelText('Splunk default address')).toHaveValue('https://s.example');
  });
});
