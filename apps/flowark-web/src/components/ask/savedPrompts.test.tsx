import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { AgentFinding } from '../../api/askTypes';
import type { PromptDto } from '../../api/promptTypes';
import { ENVS, mockApi, PRODUCT, renderPage, SYSTEMS, WORKFLOWS } from '../../test/helpers';
import { ConnectorsSection } from '../settings/ConnectorsSection';
import { AssistPanel } from './AssistPanel';

const ASSISTED = { ...PRODUCT, organizationId: 5, investigationModeDefault: 'ai_assisted' as const };
const DT = [
  { id: 1, name: 'Dynatrace Logs', vendor: 'dynatrace', category: 'logging', environments: [{ environmentId: 1, baseUrl: 'https://abc12345.apps.dynatrace.com' }] },
  { id: 2, name: 'Dynatrace APM', vendor: 'dynatrace', category: 'apm', environments: [] },
];
const CONNECTED = [{ toolId: 1, toolName: 'Dynatrace Logs', vendor: 'dynatrace', capabilities: ['search_logs'], configured: true }];

const prompt = (over: Partial<PromptDto>): PromptDto => ({ key: 'x', name: 'X', text: 'X?', favorite: true, builtIn: false, changed: false, version: 0, query: null, queryTool: null, previousQuery: null, ...over });
const HEALTH = prompt({ key: 'full-health-check', name: 'Full health check', text: 'Check every system in {workflow}: errors.', builtIn: true });
const HEALTHY = prompt({ key: 'system-healthy', name: 'Is this system healthy', text: 'Is {system} healthy?', builtIn: true });
const FOLLOW = prompt({ key: 'follow-id', name: 'Follow one id', text: 'What happened to {id}?', builtIn: true });
const ERRORS = prompt({ key: 'p 1', name: 'Most common errors', text: 'Which errors does {system} log?', version: 2, query: 'fetch logs | filter service.name == "{system}"', queryTool: 'dynatrace' });

const sse = (events: Array<[string, unknown]>) => () =>
  new Response(events.map(([type, data], seq) => `data: ${JSON.stringify({ type, runId: 'r1', seq, data })}\n\n`).join(''), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
const answer = (rows: Array<Partial<AgentFinding>>, over: object = {}) => sse([['answer', {
  runId: 'r1', headline: 'Done', systems: rows.map((r) => ({ runId: 'r1', systemId: 100, systemName: 'payment-svc', status: 'ok', confidence: 'confirmed', summary: 'fine', ...r })), ...over,
}]]);

type Route = Parameters<typeof mockApi>[0][number];
function backend({ tools = DT, connectors = CONNECTED as unknown[], prompts = [HEALTH, HEALTHY, FOLLOW, ERRORS], ask = answer([{}]), extra = [] as Route[] } = {}) {
  return mockApi([
    ...extra,
    ['GET', /\/products\/1\/tools$/, tools],
    ['GET', /\/organizations\/5\/connectors$/, connectors],
    ['GET', /\/organizations\/5\/tools$/, tools],
    ['GET', /\/products\/1\/prompts$/, prompts],
    ['GET', /\/products\/1\/environments$/, ENVS],
    ['GET', /\/products\/1\/workflows/, WORKFLOWS],
    ['GET', /\/products\/1\/systems/, SYSTEMS],
    ['POST', /\/products\/1\/ask$/, ask],
  ]);
}
const panel = () => renderPage(<AssistPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
const asked = (api: ReturnType<typeof mockApi>) => api.calls.filter((c) => c.method === 'POST' && /\/ask$/.test(c.url)).map((c) => c.body as Record<string, unknown>);
const favorite = async (name: string) => userEvent.click(await screen.findByRole('button', { name: new RegExp(`^${name}`) }));
const askNow = () => userEvent.click(screen.getByRole('button', { name: 'Ask' }));

describe('saved prompts: which products', () => {
  it('shouldShowTheMessageAndNeverReadPromptsWithoutDynatraceForLogsAndApm', async () => {
    const api = backend({ tools: [DT[0]] });
    panel();
    expect(await screen.findByTestId('prompts-need-dynatrace')).toHaveTextContent('Saved prompts need Dynatrace for logs and APM.');
    expect(screen.queryByRole('button', { name: 'Prompt library' })).not.toBeInTheDocument();
    expect(api.calls.some((c) => c.url.includes('/prompts'))).toBe(false);
  });

  it('shouldAskToConnectDynatraceFirst', async () => {
    backend({ connectors: [{ ...CONNECTED[0], configured: false }] });
    panel();
    expect(await screen.findByTestId('connect-first')).toHaveTextContent('Connect Dynatrace to use AI Assist');
  });
});

describe('saved prompts: asking', () => {
  it('shouldSendThePromptKeyValuesAndTheIdOfThePickedWorkflow', async () => {
    const api = backend();
    panel();
    await favorite('Full health check');
    await askNow();
    await waitFor(() => expect(asked(api)).toHaveLength(1));
    expect(asked(api)[0]).toMatchObject({
      question: 'Check every system in Payment Processing: errors.', promptKey: 'full-health-check', promptValues: { workflow: 'Payment Processing' }, workflowId: 200,
    });
    expect(asked(api)[0]).not.toHaveProperty('systemId');
  });

  it('shouldSendThePickedSystemAndTheTypedId', async () => {
    const api = backend();
    panel();
    await favorite('Is this system healthy');
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'System' }), 'ledger-db');
    await askNow();
    await waitFor(() => expect(asked(api)).toHaveLength(1));
    expect(asked(api)[0]).toMatchObject({ promptKey: 'system-healthy', systemId: 101, promptValues: { system: 'ledger-db' } });
    await userEvent.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await userEvent.click(within(await screen.findByTestId('prompt-Follow one id')).getByRole('button', { name: 'Use' }));
    await userEvent.type(screen.getByRole('textbox', { name: 'Id' }), 'ORD-7');
    await askNow();
    await waitFor(() => expect(asked(api)).toHaveLength(2));
    expect(asked(api)[1]).toMatchObject({ promptKey: 'follow-id', identifier: 'ORD-7', promptValues: { id: 'ORD-7' } });
    expect(asked(api)[1]).not.toHaveProperty('systemId');
  });

  it('shouldDropThemAfterEditTheWords', async () => {
    const api = backend();
    panel();
    await favorite('Full health check');
    await userEvent.click(screen.getByRole('button', { name: 'Edit the words' }));
    await askNow();
    await waitFor(() => expect(asked(api)).toHaveLength(1));
    for (const field of ['promptKey', 'promptValues', 'workflowId', 'systemId', 'identifier']) expect(asked(api)[0]).not.toHaveProperty(field);
  });
});

describe('saved prompts: answers', () => {
  it('shouldShowOneColumnPerCheckWithItsStatus', async () => {
    backend({
      ask: answer([{ status: 'failed', checks: [
        { kind: 'errors', status: 'failed', value: '14 lines', note: 'Timeout', url: 'https://dt.example/logs' },
        { kind: 'problems', status: 'not_checked', value: 'Not checked' },
        { kind: 'dashboard', status: 'not_applicable', value: 'None attached' },
      ] }]),
    });
    panel();
    await favorite('Full health check');
    await askNow();
    const table = await screen.findByTestId('checks-table');
    expect(within(table).getByRole('link', { name: '14 lines' })).toHaveAttribute('href', 'https://dt.example/logs');
    expect(within(table).getByRole('link', { name: 'Attach one' })).toBeInTheDocument();
    expect(within(table).getAllByRole('link')).toHaveLength(2);  // what was not read is never a link to a result
  });

  it('shouldAnswerASavedQueryInWordsAndShowTheQueryOnlyWhenAsked', async () => {
    const api = backend({
      ask: answer([{ status: 'info', summary: 'Mostly timeouts.', run: { promptKey: 'p 1', query: 'fetch logs | filter service.name == "payment-svc"', rows: 3, durationMs: 800 } }], { verdict: 'info' }),
      extra: [['POST', /\/prompts\/test$/, { rows: 1, durationMs: 5 }], ['PUT', /\/prompts\//, ERRORS]],
    });
    panel();
    await favorite('Most common errors');
    await askNow();
    const table = await screen.findByTestId('query-answer');
    expect(table).toHaveTextContent('Mostly timeouts.');
    expect(screen.getByTestId('ask-answer')).toHaveClass('unclear');  // neither green nor red
    expect(document.body).not.toHaveTextContent('fetch logs');
    await userEvent.click(screen.getByRole('button', { name: 'Show query' }));
    expect(screen.getByTestId('native-query')).toHaveTextContent('service.name == "payment-svc"');
    expect(screen.getByRole('complementary')).toHaveTextContent('ran in 0.8 s, 3 rows');
    await userEvent.click(screen.getByRole('button', { name: 'Edit query' }));
    await userEvent.click(screen.getByRole('button', { name: 'Run test' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Save' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'PUT')).toBe(true));
    expect(api.calls.find((c) => c.url.endsWith('/prompts/test'))!.body).toEqual({ tool: 'dynatrace', query: ERRORS.query, values: { system: 'payment-svc' } });
    const put = api.calls.find((c) => c.method === 'PUT')!;
    expect(put.url).toMatch(/\/prompts\/p%201$/);
    expect(put.body).toEqual({ name: ERRORS.name, text: ERRORS.text, favorite: true, version: 2, query: ERRORS.query, queryTool: 'dynatrace' });
  });

  it('shouldSendARunAgainWithThePromptKey', async () => {
    const api = backend({ ask: answer([{ status: 'unknown', run: { promptKey: 'p 1', query: 'fetch logs', rows: 0, durationMs: 1, error: 'field missing' } }], { verdict: 'unclear' }) });
    panel();
    await favorite('Most common errors');
    await askNow();
    expect(await screen.findByText(/field missing/)).toBeInTheDocument();
    await askNow();
    await waitFor(() => expect(asked(api)).toHaveLength(2));
    expect(asked(api)[1]).toMatchObject({ promptKey: 'p 1' });
  });
});

describe('saved prompts: from a query', () => {
  it('shouldTakeTheWordsFromTheServerAndSaveWithTheTool', async () => {
    const api = backend({
      extra: [
        ['POST', /\/prompts\/convert$/, { name: 'Server name', text: 'Server words for {system}', source: 'fetch logs', query: 'fetch logs | filter a == "{system}"', steps: ['Reads logs'], notes: [], values: [] }],
        ['POST', /\/prompts$/, prompt({ key: 'n' }), 201],
      ],
    });
    panel();
    await userEvent.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await userEvent.click(await screen.findByRole('button', { name: '+ From a query' }));
    expect(screen.queryByRole('button', { name: /Fill in/ })).not.toBeInTheDocument();  // examples are for the mock builds
    await userEvent.type(screen.getByRole('textbox', { name: 'Dynatrace query' }), 'fetch logs');
    await userEvent.click(screen.getByRole('button', { name: 'Check and convert' }));
    expect(await screen.findByRole('textbox', { name: 'Prompt' })).toHaveValue('Server words for {system}');
    await userEvent.click(screen.getByRole('checkbox', { name: /I checked/ }));
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByRole('textbox', { name: 'Search prompts' });
    expect(api.calls.find((c) => c.url.endsWith('/convert'))!.body).toEqual({ tool: 'dynatrace', query: 'fetch logs' });
    expect(api.calls.find((c) => c.method === 'POST' && c.url.endsWith('/prompts'))!.body)
      .toEqual({ name: 'Server name', text: 'Server words for {system}', favorite: true, query: 'fetch logs | filter a == "{system}"', queryTool: 'dynatrace' });
  });

  it('shouldShowTheServersReasonWhenItCannotConvert', async () => {
    backend({ extra: [['POST', /\/prompts\/convert$/, { status: 503, message: 'The agent is not set up' }, 503]] });
    panel();
    await userEvent.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await userEvent.click(await screen.findByRole('button', { name: '+ From a query' }));
    await userEvent.type(screen.getByRole('textbox', { name: 'Dynatrace query' }), 'fetch logs');
    await userEvent.click(screen.getByRole('button', { name: 'Check and convert' }));
    expect(await screen.findByText(/The agent is not set up/)).toBeInTheDocument();
  });

  it('shouldResetAChangedDefaultByItsKey', async () => {
    const api = backend({ prompts: [{ ...HEALTH, changed: true }], extra: [['DELETE', /\/prompts\/full-health-check$/, undefined, 204]] });
    panel();
    await userEvent.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Reset to original' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Reset prompt' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'DELETE')).toBe(true));
  });
});

describe('Dynatrace through MCP', () => {
  it('shouldFillTheAddressFromTheToolAndNameTheExtraScopes', async () => {
    const api = backend({
      connectors: [{ toolId: 1, toolName: 'Dynatrace Logs', vendor: 'dynatrace', capabilities: [], configured: false }, { toolId: 2, toolName: 'Dynatrace APM', vendor: 'dynatrace', capabilities: [], configured: false }],
      extra: [['PUT', /\/connectors\/\d+$/, {}]],
    });
    renderPage(<ConnectorsSection />, '/', undefined, ASSISTED);
    await userEvent.click((await screen.findAllByRole('button', { name: 'Set up' }))[0]);
    await userEvent.click(await screen.findByRole('radio', { name: 'MCP server' }));
    expect(screen.getByRole('textbox', { name: 'MCP server address' })).toHaveValue('https://abc12345.apps.dynatrace.com/platform-reserved/mcp-gateway/v0.1/servers/dynatrace-mcp/mcp');
    expect(screen.getByTestId('credential-guide')).toHaveTextContent('mcp-gateway:servers:invoke');
    await userEvent.type(screen.getByRole('textbox', { name: 'Secret reference' }), 'env:FLOWARK_DT_READ_TOKEN');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(api.calls.filter((c) => c.method === 'PUT').map((c) => c.url.split('/').pop())).toEqual(['1', '2']));
  });
});
