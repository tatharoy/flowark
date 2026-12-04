import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { ConnectorDto } from '../../api/agentSettingsTypes';
import { SettingsPage } from '../../pages/SettingsPage';
import { mockApi, PRODUCT, renderPage } from '../../test/helpers';
import { AiModelSection } from './AiModelSection';
import { ConnectorsSection, defaultCapabilities } from './ConnectorsSection';

const ORG = 5;
const ASSISTED = { ...PRODUCT, organizationId: ORG, investigationModeDefault: 'ai_assisted' as const };
const AI = `/organizations/${ORG}/ai-model`;
const CONN = `/organizations/${ORG}/connectors`;
const re = (path: string, end = '$') => new RegExp(`${path.replace(/\//g, '\\/')}${end}`);

const settings = {
  environments: [{ environmentId: 1, environmentName: 'production', enabled: false }, { environmentId: 2, environmentName: 'staging', enabled: true }],
  limits: { timeSeconds: 60, reads: 40 },
  spentThisMonth: 18.4,
  month: '2026-12',
};

describe('Settings → AI model', () => {
  it('shouldPointALinksOnlyProductToSetupAndCallNothing', () => {
    const api = mockApi([]);
    renderPage(<AiModelSection />, '/');
    expect(screen.getByText(/Switch this product to/)).toHaveTextContent('AI Assisted');
    expect(screen.getByRole('link', { name: /Open Setup, step 3/ })).toHaveAttribute('href', '/setup');
    expect(api.calls).toHaveLength(0);
  });

  it('shouldShowTheSwitchesLimitsSpendAndWhatIsNotASetting', async () => {
    mockApi([['GET', re(AI), settings]]);
    renderPage(<AiModelSection />, '/', undefined, ASSISTED);
    expect(await screen.findByLabelText('AI on in production')).not.toBeChecked();
    expect(screen.getByLabelText('AI on in staging')).toBeChecked();
    expect(screen.getByLabelText('Time per investigation')).toHaveValue(60);
    expect(screen.getByLabelText('Reads per investigation')).toHaveValue(40);
    expect(screen.getByLabelText('Spend per month')).toHaveValue('');
    expect(screen.getByTestId('ai-spend')).toHaveTextContent('18.40');
    expect(screen.getByTestId('ai-spend')).toHaveTextContent('2026-12');
    expect(screen.getByTestId('ai-config-note')).toHaveTextContent(/models, the AI gateway, retries, prices, concurrency and the logging level/);
  });

  it('shouldSaveTheSwitchesLimitsAndCap', async () => {
    const api = mockApi([['GET', re(AI), settings], ['PUT', re(AI), (c: { body?: unknown }) => ({ ...settings, ...(c.body as object), spentThisMonth: 18.4 })]]);
    renderPage(<AiModelSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByLabelText('AI on in production'));
    await userEvent.clear(screen.getByLabelText('Time per investigation'));
    await userEvent.type(screen.getByLabelText('Time per investigation'), '45');
    await userEvent.clear(screen.getByLabelText('Reads per investigation'));
    await userEvent.type(screen.getByLabelText('Reads per investigation'), '25');
    await userEvent.type(screen.getByLabelText('Spend per month'), '200');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByRole('status');
    const put = api.calls.find((c) => c.method === 'PUT')!;
    expect(put.body).toEqual({
      environments: [{ environmentId: 1, enabled: true }, { environmentId: 2, enabled: true }],
      limits: { timeSeconds: 45, reads: 25 },
      monthlySpendCap: 200,
    });
  });

  it('shouldLeaveTheCapOutWhenTheFieldIsEmpty', async () => {
    const api = mockApi([['GET', re(AI), settings], ['PUT', re(AI), (c: { body?: unknown }) => ({ ...settings, ...(c.body as object) })]]);
    renderPage(<AiModelSection />, '/', undefined, ASSISTED);
    await screen.findByLabelText('AI on in staging');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'PUT')).toBe(true));
    expect(api.calls.find((c) => c.method === 'PUT')!.body).not.toHaveProperty('monthlySpendCap');
  });

  it('shouldRefuseLimitsOutOfRangeAndANegativeCapWithAMessage', async () => {
    mockApi([['GET', re(AI), settings]]);
    renderPage(<AiModelSection />, '/', undefined, ASSISTED);
    await screen.findByLabelText('Time per investigation');
    await userEvent.clear(screen.getByLabelText('Time per investigation'));
    await userEvent.type(screen.getByLabelText('Time per investigation'), '3');
    expect(screen.getByText(/between 5 and 600 seconds/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    await userEvent.clear(screen.getByLabelText('Time per investigation'));
    await userEvent.type(screen.getByLabelText('Time per investigation'), '60');
    await userEvent.clear(screen.getByLabelText('Reads per investigation'));
    await userEvent.type(screen.getByLabelText('Reads per investigation'), '0');
    expect(screen.getByText(/between 1 and 500/)).toBeInTheDocument();
    await userEvent.clear(screen.getByLabelText('Reads per investigation'));
    await userEvent.type(screen.getByLabelText('Reads per investigation'), '40');
    await userEvent.type(screen.getByLabelText('Spend per month'), '-5');
    expect(screen.getByText(/monthly cap must be a number/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  });

  it('shouldShowAnApiErrorOnSave', async () => {
    mockApi([['GET', re(AI), settings], ['PUT', re(AI), { status: 400, message: 'Environment 9 does not belong to this organization' }, 400]]);
    renderPage(<AiModelSection />, '/', undefined, ASSISTED);
    await screen.findByLabelText('AI on in staging');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('does not belong to this organization');
  });
});

const dynatrace: ConnectorDto = { toolId: 7, toolName: 'Dynatrace Logs', vendor: 'dynatrace', capabilities: [], configured: false };
const splunk: ConnectorDto = {
  toolId: 8, toolName: 'Splunk', vendor: 'splunk', transport: 'cli', capabilities: ['search_logs'], cliVersion: '2.3.0',
  secretRef: 'vault:secret/flowark/splunk-ro', configured: true,
};

describe('Settings → Connectors', () => {
  it('shouldPointALinksOnlyProductToSetup', () => {
    mockApi([]);
    renderPage(<ConnectorsSection />, '/');
    expect(screen.getByText(/Switch this product to/)).toHaveTextContent('AI Assisted');
  });

  it('shouldListEveryToolWithItsConnectionOrNotSetUp', async () => {
    mockApi([['GET', re(CONN), [dynatrace, splunk]]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    const d = await screen.findByTestId('connector-Dynatrace Logs');
    expect(d).toHaveTextContent('Not set up');
    expect(within(d).getByRole('button', { name: 'Set up' })).toBeInTheDocument();
    const s = screen.getByTestId('connector-Splunk');
    expect(s).toHaveTextContent('CLI');
    expect(s).toHaveTextContent('vault:secret/flowark/splunk-ro');
    expect(s).toHaveTextContent('search_logs');
    expect(s).toHaveTextContent('Experimental');  // splunkctl is not GA
    expect(d).not.toHaveTextContent('Experimental');
    expect(screen.getByText(/only makes read and query calls with a read-only credential/)).toBeInTheDocument();
  });

  const datadog: ConnectorDto = { toolId: 9, toolName: 'Datadog Logs', vendor: 'datadog', capabilities: [], configured: false };
  const grafana: ConnectorDto = { toolId: 10, toolName: 'Grafana', vendor: 'grafana', capabilities: [], configured: false };

  async function drawerOf(connector: ConnectorDto) {
    mockApi([['GET', re(CONN), [connector]]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Set up' }));
    return screen.findByLabelText(`${connector.toolName}: connection`);
  }

  it('shouldShowEachDynatraceReadWithTheScopeItNeedsAndHowToCreateTheToken', async () => {
    const drawer = await drawerOf(dynatrace);
    expect(within(drawer).getAllByRole('checkbox').filter((b) => (b as HTMLInputElement).type === 'checkbox')).toHaveLength(6);
    expect(within(drawer).getByTestId('needs-search_logs')).toHaveTextContent('Needs: storage:logs:read');
    expect(within(drawer).getByTestId('needs-get_dashboard')).toHaveTextContent('document:documents:read');
    const guide = within(drawer).getByTestId('credential-guide');
    expect(guide).toHaveTextContent('How to create the Dynatrace credential');
    expect(guide).toHaveTextContent('Platform tokens');
    expect(guide).toHaveTextContent('FLOWARK_DT_URL');
    expect(guide).toHaveTextContent(':write or :delete');  // never a write scope
  });

  it('shouldOfferOnlyWhatDatadogCanReadAndSayWhichKeysAreNeeded', async () => {
    const drawer = await drawerOf(datadog);
    expect(within(drawer).queryByText('service_health')).not.toBeInTheDocument();  // not read through Datadog
    expect(within(drawer).getByTestId('needs-get_trace')).toHaveTextContent('apm_read');
    expect(within(drawer).getByTestId('needs-list_problems')).toHaveTextContent('monitors_read');
    expect(within(drawer).getByText(/Service health is not read through Datadog yet/)).toBeInTheDocument();
    const guide = within(drawer).getByTestId('credential-guide');
    expect(guide).toHaveTextContent('Service Accounts');
    expect(guide).toHaveTextContent('FLOWARK_DD_APP_KEY');
    expect(within(drawer).getByLabelText('Secret reference')).toHaveAttribute('placeholder', 'env:FLOWARK_DD_API_KEY');
  });

  it('shouldOfferOnlySplunkSearchesAlertsAndDashboardsAndExplainThePort', async () => {
    const drawer = await drawerOf({ ...splunk, configured: false, capabilities: [] });
    expect(within(drawer).queryByText('get_trace')).not.toBeInTheDocument();
    expect(within(drawer).getByTestId('needs-search_logs')).toHaveTextContent('search capability');
    expect(within(drawer).getByTestId('credential-guide')).toHaveTextContent('port 8089');
    expect(within(drawer).getByText(/Traces and service health are not read through Splunk/)).toBeInTheDocument();
  });

  it('shouldKeepEveryReadAndNoGuideForAToolWithoutAnAgentAdapter', async () => {
    const drawer = await drawerOf(grafana);
    expect(within(drawer).getAllByRole('checkbox')).toHaveLength(6);
    expect(within(drawer).queryByTestId('credential-guide')).not.toBeInTheDocument();
  });

  it('shouldSayInTheSplunkDrawerThatItIsExperimentalUntilSplunkctlIsGa', async () => {
    mockApi([['GET', re(CONN), [dynatrace, splunk]]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    const s = await screen.findByTestId('connector-Splunk');
    await userEvent.click(within(s).getByRole('button', { name: 'Edit' }));
    expect(await screen.findByTestId('experimental-note')).toHaveTextContent(/splunkctl.*not released as generally available/);
  });

  it('shouldStartDynatraceWithAllSixReadsAndSaveOnlyAReference', async () => {
    const api = mockApi([['GET', re(CONN), [dynatrace]], ['PUT', re(`${CONN}/7`), (c: { body?: unknown }) => ({ ...dynatrace, ...(c.body as object), configured: true })]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Set up' }));
    const drawer = await screen.findByLabelText('Dynatrace Logs: connection');
    expect(within(drawer).getAllByRole('checkbox').filter((b) => (b as HTMLInputElement).checked)).toHaveLength(6);
    expect(within(drawer).getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(within(drawer).getByText(/never the token/)).toBeInTheDocument();
    await userEvent.type(within(drawer).getByLabelText('Secret reference'), 'env:FLOWARK_DT_READ_TOKEN');
    await userEvent.type(within(drawer).getByLabelText('CLI version'), '0.40.0');
    await userEvent.type(within(drawer).getByLabelText('Rate cap'), '60');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'PUT')).toBe(true));
    expect(api.calls.find((c) => c.method === 'PUT')!.body).toEqual({
      transport: 'cli',
      capabilities: ['search_logs', 'get_trace', 'list_problems', 'service_health', 'get_dashboard', 'run_panel_query'],
      secretRef: 'env:FLOWARK_DT_READ_TOKEN',
      cliVersion: '0.40.0',
      rateLimitPerMinute: 60,
    });
    await waitFor(() => expect(screen.queryByLabelText('Dynatrace Logs: connection')).not.toBeInTheDocument());
  });

  it('shouldNeedAnAddressForAnMcpServerAndAtLeastOneRead', async () => {
    const api = mockApi([['GET', re(CONN), [dynatrace]], ['PUT', re(`${CONN}/7`), (c: { body?: unknown }) => ({ ...dynatrace, ...(c.body as object), configured: true })]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Set up' }));
    const drawer = await screen.findByLabelText('Dynatrace Logs: connection');
    await userEvent.click(within(drawer).getByLabelText('MCP server'));
    await userEvent.type(within(drawer).getByLabelText('Secret reference'), 'vault:secret/flowark/dynatrace-ro');
    expect(within(drawer).getByTestId('connector-problems')).toHaveTextContent('Enter the MCP server address');
    expect(within(drawer).getByRole('button', { name: 'Save' })).toBeDisabled();
    await userEvent.type(within(drawer).getByLabelText('MCP server address'), 'https://dt-mcp.example.internal');
    expect(within(drawer).getByRole('button', { name: 'Save' })).toBeEnabled();
    for (const box of within(drawer).getAllByRole('checkbox')) await userEvent.click(box);
    expect(within(drawer).getByTestId('connector-problems')).toHaveTextContent('Tick at least one');
    await userEvent.click(within(drawer).getByLabelText(/Search logs/));
    await userEvent.click(within(drawer).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'PUT')).toBe(true));
    expect(api.calls.find((c) => c.method === 'PUT')!.body).toEqual({
      transport: 'mcp', capabilities: ['search_logs'], secretRef: 'vault:secret/flowark/dynatrace-ro', mcpUrl: 'https://dt-mcp.example.internal',
    });
  });

  it('shouldShowTheApiMessageWhenItRefusesWhatLooksLikeAToken', async () => {
    mockApi([['GET', re(CONN), [dynatrace]],
      ['PUT', re(`${CONN}/7`), { status: 400, message: 'The secret reference looks like a real token; give a reference such as env:NAME' }, 400]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Set up' }));
    const drawer = await screen.findByLabelText('Dynatrace Logs: connection');
    await userEvent.type(within(drawer).getByLabelText('Secret reference'), 'dt0s16.ABCDEFGH.SECRET');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Save' }));
    expect(await within(drawer).findByRole('alert')).toHaveTextContent('looks like a real token');
  });

  it('shouldTestAReadAndShowTheResultOnceWithoutStoringIt', async () => {
    const api = mockApi([['GET', re(CONN), [splunk]], ['POST', re(`${CONN}/8/test`), { ok: true, message: 'Splunk: read worked (1 row)', durationMs: 420 }]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    const drawer = await screen.findByLabelText('Splunk: connection');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Test read' }));
    const result = await within(drawer).findByTestId('test-result');
    expect(result).toHaveTextContent('Read worked');
    expect(result).toHaveTextContent('Splunk: read worked (1 row)');
    expect(result).toHaveTextContent('420 ms, not stored');
    expect(api.calls.filter((c) => c.method === 'POST')).toHaveLength(1);
  });

  it('shouldShowAFailedTestAndKeepTestReadOffUntilTheConnectionIsSaved', async () => {
    mockApi([['GET', re(CONN), [dynatrace, splunk]], ['POST', re(`${CONN}/8/test`), { ok: false, message: 'Splunk: insufficient_scope', durationMs: 90 }]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Set up' }));
    expect(within(await screen.findByLabelText('Dynatrace Logs: connection')).getByRole('button', { name: 'Test read' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }));
    const drawer = await screen.findByLabelText('Splunk: connection');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Test read' }));
    expect(await within(drawer).findByTestId('test-result')).toHaveTextContent('Read failed');
  });

  it('shouldPointAFailedTestWithAMissingPermissionToTheNeedsListAndTheSteps', async () => {
    mockApi([['GET', re(CONN), [splunk]], ['POST', re(`${CONN}/8/test`), { ok: false, message: 'Splunk: not allowed (no permission)', durationMs: 90 }]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    const drawer = await screen.findByLabelText('Splunk: connection');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Test read' }));
    expect(await within(drawer).findByTestId('scope-hint')).toHaveTextContent('Compare it with the Needs lines');
  });

  it('shouldRemoveAConnectionAfterConfirming', async () => {
    const api = mockApi([['GET', re(CONN), [splunk]], ['DELETE', re(`${CONN}/8`), undefined]]);
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    const drawer = await screen.findByLabelText('Splunk: connection');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Remove' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Remove connection' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'DELETE')).toBe(true));
  });

  it('shouldDefaultCapabilitiesByVendor', () => {
    expect(defaultCapabilities('dynatrace')).toHaveLength(6);
    expect(defaultCapabilities('Splunk')).toEqual(['search_logs', 'list_problems', 'get_dashboard', 'run_panel_query']);
    expect(defaultCapabilities('datadog')).not.toContain('service_health');
    expect(defaultCapabilities('datadog')).toContain('get_trace');
    expect(defaultCapabilities('grafana')).toEqual(['search_logs']);
    expect(defaultCapabilities(undefined)).toEqual(['search_logs']);
  });
});

describe('SettingsPage sections', () => {
  it('shouldOfferAiModelAndConnectorsAsRealSections', async () => {
    mockApi([['GET', /\/settings\/essential$/, { productName: 'Demo', teams: [] }], ['GET', re(AI), settings], ['GET', re(CONN), [splunk]],
      ['GET', /\/environments$/, []], ['GET', /\/tools$/, []], ['GET', /\/organizations$/, []]]);
    renderPage(<SettingsPage />, '/', undefined, ASSISTED);
    await userEvent.click(screen.getByRole('button', { name: 'AI Model' }));
    expect(await screen.findByLabelText('AI on in production')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Connectors' }));
    expect(await screen.findByTestId('connector-Splunk')).toBeInTheDocument();
  });
});
