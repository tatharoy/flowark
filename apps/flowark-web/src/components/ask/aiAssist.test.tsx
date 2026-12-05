import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { AgentScope, StreamEvent } from '../../api/askTypes';
import { InvestigatePage } from '../../pages/InvestigatePage';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, WORKFLOWS, PRODUCT, mockApi, renderPage } from '../../test/helpers';
import { AskPanel } from './AskPanel';
import { investigationBody } from './askState';

const RUN = 'run-1';
const WINDOW = { from: '2026-10-28T10:00:00Z', to: '2026-10-28T11:00:00Z' };
const ASSISTED = { ...PRODUCT, investigationModeDefault: 'ai_assisted' as const };

const event = (seq: number, type: string, data: object): StreamEvent => ({ runId: RUN, seq, type, data } as unknown as StreamEvent);
const finding = (id: number, name: string, status: string) => ({
  runId: RUN, systemId: id, systemName: name, status, confidence: 'confirmed', summary: `${name} ${status}`,
});

function sse(events: StreamEvent[]): Response {
  const text = events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', ...e })}\n\n`).join('');
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({ start(c) { c.enqueue(encoder.encode(text)); c.close(); } });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

const INVESTIGATION = {
  mode: 'A', identifier: 'ORD-F58611', environmentId: 1, environmentName: 'dev', workflowId: 200,
  systems: [{ systemId: 100, systemName: 'payment-svc', systemType: 'application', platformName: 'AKS', deployed: true, deployedIn: ['dev'] }],
  links: [{ systemId: 100, systemName: 'payment-svc', systemType: 'application', toolName: 'Splunk', toolCategory: 'logging', kind: 'log_search',
    url: 'https://s.example/q', query: 'q', filters: '', context: [] }],
  missingLinks: [], dashboards: [], workflowLinks: [],
};

const routes = (scope?: AgentScope) => mockApi([
  ['GET', /\/environments$/, ENVS],
  ['GET', /\/tools$/, TOOLS],
  ['GET', /\/platforms$/, PLATFORMS],
  ['GET', /\/systems(\?|$)/, SYSTEMS],
  ['GET', /\/workflows(\?|$)/, WORKFLOWS],
  ['POST', /\/investigations$/, INVESTIGATION],
  ['POST', /\/products\/1\/ask$/, () => sse([
    event(1, 'system_result', finding(100, 'payment-svc', 'ok')),
    event(2, 'answer', { headline: 'Success: it went through.', ...(scope ? { scope } : {}), systems: [finding(100, 'payment-svc', 'ok')] }),
  ])],
]);

const lastInvestigation = (api: ReturnType<typeof mockApi>) =>
  api.calls.filter((c) => c.method === 'POST' && /\/investigations$/.test(c.url)).at(-1)?.body as Record<string, unknown>;

describe('AI Assist card', () => {
  it('shouldCallOutAiAssistWithABadgeAnAskButtonAndAChipsRow', async () => {
    routes();
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    const card = screen.getByTestId('ask-panel');
    expect(within(card).getByRole('heading', { name: 'AI Assist' })).toBeInTheDocument();
    expect(within(card).getByText('AI Assisted mode')).toBeInTheDocument();
    expect(within(card).queryByText(/paste an order, payment or customer id/)).not.toBeInTheDocument();
    expect(within(card).getByPlaceholderText('AI Assist, e.g. What happened to order ORD-F58611?')).toBeInTheDocument();
    expect(within(card).getByRole('button', { name: 'Ask' })).toBeDisabled();
    expect(within(card).queryByRole('button', { name: 'Manual search' })).not.toBeInTheDocument();  // it is in the left navigation now
    expect(within(card).queryByRole('button', { name: /Use fields instead/ })).not.toBeInTheDocument();
    expect(within(card).getByRole('button', { name: 'What happened to order ORD-F58611?' })).toBeInTheDocument();
    expect(within(card).getAllByRole('button').filter((b) => b.closest('.chips'))).toHaveLength(6);
    expect(within(card).getByText(/Ask about one id/)).toBeInTheDocument();
  });

  it('shouldShowAskingWhileTheRunIsWorking', async () => {
    mockApi([['GET', /\/environments$/, ENVS], ['POST', /\/products\/1\/ask$/, () => new Response(new ReadableStream<Uint8Array>({ start: () => undefined }), { status: 200 })]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened to ORD-1');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    expect(await screen.findByRole('button', { name: 'Asking…' })).toBeDisabled();
  });

  it('shouldShowAiAssistAtTheRootAndManualSearchWithModeFieldsOnTheSamePage', async () => {
    mockApi([['GET', /\/environments$/, ENVS], ['GET', /\/workflows/, { content: [] }], ['GET', /\/systems/, { content: [] }], ['GET', /\/platforms$/, []]]);
    const first = renderPage(<InvestigatePage />, '/', undefined, ASSISTED);
    expect(await screen.findByLabelText('Ask Flowark')).toBeInTheDocument();
    expect(screen.queryByLabelText('Identifier value')).not.toBeInTheDocument();
    first.unmount();
    mockApi([['GET', /\/environments$/, ENVS], ['GET', /\/workflows/, { content: [] }], ['GET', /\/systems/, { content: [] }], ['GET', /\/platforms$/, []]]);
    renderPage(<InvestigatePage />, '/?mode=fields', undefined, ASSISTED);
    expect(await screen.findByLabelText('Identifier value')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'AI Assist' })).not.toBeInTheDocument();  // the way back is the left navigation
    expect(screen.getByRole('heading', { name: 'Manual search' })).toBeInTheDocument();
  });

  it('shouldTitleThePageAfterTheLinkThatOpenedIt', async () => {
    mockApi([['GET', /\/environments$/, ENVS], ['GET', /\/workflows/, { content: [] }], ['GET', /\/systems/, { content: [] }], ['GET', /\/platforms$/, []]]);
    renderPage(<InvestigatePage />, '/', undefined, ASSISTED);
    expect(await screen.findByRole('heading', { name: 'AI Assist', level: 1 })).toBeInTheDocument();
    expect(screen.getByText(/Ask in your own words/)).toBeInTheDocument();
  });
});

describe('The read-only rule', () => {
  it('shouldSitAboveTheCardAndStayInEveryState', async () => {
    routes();
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    const rule = screen.getByTestId('read-only-rule');
    const card = document.querySelector('.assist') as HTMLElement;
    expect(rule).toHaveTextContent('Flowark only queries your tools with the read-only access');
    expect(rule.compareDocumentPosition(card) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.getByTestId('ask-panel').firstElementChild).toBe(rule);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'q');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    await screen.findByTestId('ask-answer');
    expect(screen.getByTestId('read-only-rule')).toBeInTheDocument();
  });
});

describe('What AI Assist searched', () => {
  it('shouldNameTheIdKindAndTheFollowedCorrelationId', async () => {
    routes({ identifier: 'ORD-F58611', identifierRole: 'object_id', correlationId: 'ui-zfsjp8yt', workflowId: 200, environmentId: 1, window: WINDOW });
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened to order ORD-F58611');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const results = await screen.findByTestId('results');
    expect(results).toHaveTextContent('AI Assist searched:');
    expect(results).toHaveTextContent('object id');
    expect(results).toHaveTextContent('ORD-F58611');
    expect(results).toHaveTextContent('and followed correlation id');
    expect(results).toHaveTextContent('ui-zfsjp8yt');
  });

  it('shouldSayIdWhenTheKindIsAnyAndLeaveOutTheFollowedIdWhenThereIsNone', async () => {
    routes({ identifier: 'ORD-F58611', identifierRole: 'any', workflowId: 200, environmentId: 1, window: WINDOW });
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened to order ORD-F58611');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const results = await screen.findByTestId('results');
    expect(results).toHaveTextContent('AI Assist searched:');
    expect(within(results).getAllByText('id').length).toBeGreaterThan(0);
    expect(results).not.toHaveTextContent('and followed correlation id');
  });
});

describe('The links call after an answer', () => {
  it('shouldSearchAnywhereWhenTheKindIsAnyOrMissing', async () => {
    const api = routes({ identifier: 'ORD-1', identifierRole: 'any', workflowId: 200, environmentId: 1, window: WINDOW });
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'q');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    await screen.findByTestId('results');
    expect(lastInvestigation(api)).toMatchObject({ identifier: 'ORD-1', searchAnywhere: true });
    expect(lastInvestigation(api)).not.toHaveProperty('identifierRole');
  });

  it.each(['correlation_id', 'object_id'] as const)('shouldSendTheRole_%s_as_it_is', async (role) => {
    const api = routes({ identifier: 'ORD-1', identifierRole: role, workflowId: 200, environmentId: 1, window: WINDOW });
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'q');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    await screen.findByTestId('results');
    expect(lastInvestigation(api)).toMatchObject({ identifier: 'ORD-1', identifierRole: role });
    expect(lastInvestigation(api)).not.toHaveProperty('searchAnywhere');
  });

  it('shouldKeepTheErrorsOnlyToggleAndTheSearchModeInTheNextRequest', async () => {
    const api = routes({ identifier: 'ORD-1', identifierRole: 'any', workflowId: 200, environmentId: 1, window: WINDOW });
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, ASSISTED);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'q');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    await userEvent.click(await screen.findByLabelText(/Errors only/));
    await waitFor(() => expect(lastInvestigation(api)).toMatchObject({ errorsOnly: true, searchAnywhere: true }));
  });

  it('shouldBuildTheBodyFromTheScopeForEveryKind', () => {
    const base = { identifier: ' X ', environmentId: 1, workflowId: 5 };
    expect(investigationBody({ ...base, identifierRole: 'any' })).toEqual({ environmentId: 1, identifier: 'X', searchAnywhere: true, workflowId: 5 });
    expect(investigationBody({ ...base })).toEqual({ environmentId: 1, identifier: 'X', searchAnywhere: true, workflowId: 5 });
    expect(investigationBody({ ...base, identifierRole: 'object_id' })).toEqual({ environmentId: 1, identifier: 'X', identifierRole: 'object_id', workflowId: 5 });
    expect(investigationBody({ environmentId: 1, systemId: 3 })).toEqual({ environmentId: 1, systemId: 3 });
  });

  it('shouldSendTheResolvedCorrelationIdSoTraceLinksSearchIt', () => {
    const scope = { identifier: 'ORD-1', identifierRole: 'any' as const, environmentId: 1, workflowId: 5 };
    expect(investigationBody({ ...scope, correlationId: ' gen-1-order ' })).toEqual({
      environmentId: 1, identifier: 'ORD-1', searchAnywhere: true, workflowId: 5, correlationId: 'gen-1-order',
    });
    // the same id as the identifier adds nothing
    expect(investigationBody({ ...scope, identifier: 'gen-1-order', correlationId: 'gen-1-order' })).not.toHaveProperty('correlationId');
  });
});
