import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { AgentScope, StreamEvent } from '../../api/askTypes';
import { InvestigatePage } from '../../pages/InvestigatePage';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, WORKFLOWS, PRODUCT, mockApi, renderPage } from '../../test/helpers';
import { AskPanel } from './AskPanel';
import { findingText, hasScope, investigationBody, oneLine } from './askState';

const RUN = 'run-1';
const WINDOW = { from: '2026-10-28T10:00:00Z', to: '2026-10-28T11:00:00Z' };
const SCOPE: AgentScope = { identifier: 'PAY-1', workflowId: 200, environmentId: 1, window: WINDOW };

const finding = (id: number, name: string, status: string, extra: object = {}) => ({
  runId: RUN, systemId: id, systemName: name, status, confidence: 'confirmed', summary: `${name} ${status}`, ...extra,
});
const event = (seq: number, type: string, data: object): StreamEvent => ({ runId: RUN, seq, type, data } as unknown as StreamEvent);

function sse(events: StreamEvent[]): Response {
  const text = events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', ...e })}\n\n`).join('');
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({
    start(controller) { controller.enqueue(encoder.encode(text)); controller.close(); },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

/** One investigation result with logs, health, trace and dashboard links, as the fields form gets it from the API. */
const INVESTIGATION = {
  mode: 'A', identifier: 'PAY-1', environmentId: 1, environmentName: 'dev', workflowId: 200,
  systems: [
    { systemId: 100, systemName: 'payment-svc', systemType: 'application', platformName: 'AKS', deployed: true, deployedIn: ['dev'] },
    { systemId: 101, systemName: 'ledger-db', systemType: 'database', platformName: 'AKS', deployed: true, deployedIn: ['dev'] },
  ],
  links: [
    { systemId: 100, systemName: 'payment-svc', systemType: 'application', toolName: 'Splunk', toolCategory: 'logging', kind: 'log_search',
      url: 'https://s.example/search?q=PAY-1', query: 'search index="pay" correlationId="PAY-1"', filters: 'index=pay', context: [] },
    { systemId: 100, systemName: 'payment-svc', systemType: 'application', toolName: 'Dynatrace', toolCategory: 'apm', kind: 'service',
      url: 'https://dt.example/service/payment-svc', filters: '', context: [] },
    { systemId: 100, systemName: 'payment-svc', systemType: 'application', toolName: 'Dynatrace', toolCategory: 'apm', kind: 'trace',
      url: 'https://dt.example/trace/PAY-1', filters: '', context: [] },
    { systemId: 100, systemName: 'payment-svc', systemType: 'application', toolName: 'Dynatrace', toolCategory: 'apm', kind: 'problems',
      url: 'https://dt.example/problems/payment-svc', filters: '', context: [] },
  ],
  missingLinks: [{ systemId: 101, systemName: 'ledger-db', reason: 'No tool configured for this system', code: 'no_tool' }],
  dashboards: [{ name: 'Payments overview', url: 'https://dash.example/payments', toolName: 'Dynatrace', ownerType: 'system', ownerName: 'payment-svc' }],
  workflowLinks: [],
};

/** Routes earlier in the list win, so a test's own overrides go first. */
const routes = (extra: Parameters<typeof mockApi>[0] = []) => mockApi([
  ...extra,
  ['GET', /\/environments$/, ENVS],
  ['GET', /\/tools$/, TOOLS],
  ['GET', /\/platforms$/, PLATFORMS],
  ['GET', /\/systems(\?|$)/, SYSTEMS],
  ['GET', /\/workflows(\?|$)/, WORKFLOWS],
  ['POST', /\/investigations$/, INVESTIGATION],
]);

const answer = (scope?: AgentScope, systems: object[] = [
  finding(100, 'payment-svc', 'failed', { summary: 'payment-svc could not reach ledger-db', evidence: ['ERROR connection refused'], sources: [{ tool: 'Splunk', kind: 'query', queryId: 'q1' }] }),
  finding(101, 'ledger-db', 'unknown', { confidence: 'unknown', summary: 'ledger-db has no log evidence' }),
]) => event(3, 'answer', {
  headline: 'Payment PAY-1 failed in payment-svc', cause: 'ledger-db refused the connection.', impact: 'Not charged.', causeConfidence: 'inferred',
  ...(scope ? { scope } : {}), systems, followUps: ['Is ledger-db up?'], assumptions: ['dev'],
});

const usage = event(4, 'usage', { total: { input: 100, output: 10 }, agents: [], reads: 2, cost: { amount: 0.04, currency: 'USD', source: 'price_list' } });

async function ask(question = 'what happened to PAY-1?') {
  await userEvent.type(screen.getByLabelText('Ask Flowark'), question);
  await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
}

describe('askState helpers', () => {
  it('shouldCutALongLineAtOneHundredFortyCharactersWithAnEllipsis', () => {
    const long = 'x'.repeat(300);
    expect(oneLine(long)).toHaveLength(140);
    expect(oneLine(long).endsWith('…')).toBe(true);
    expect(oneLine('short   text\nhere')).toBe('short text here');
    expect(findingText(finding(1, 'A', 'ok', { summary: long, reason: 'a different reason', checkError: { code: 'x', message: 'Splunk: 401' } }) as never)).toHaveLength(140);
  });

  it('shouldBuildTheSameRequestTheFieldsFormSends', () => {
    expect(investigationBody(SCOPE)).toEqual({
      environmentId: 1, identifier: 'PAY-1', searchAnywhere: true, workflowId: 200, timeFrom: WINDOW.from, timeTo: WINDOW.to,
    });
    expect(investigationBody({ environmentId: 1, systemId: 7 }, true)).toEqual({ environmentId: 1, systemId: 7, errorsOnly: true });
  });

  it('shouldKnowWhenAScopeNamesNothing', () => {
    expect(hasScope(undefined)).toBe(false);
    expect(hasScope({ environmentId: 1 })).toBe(false);
    expect(hasScope({ environmentId: 1, identifier: '  ' })).toBe(false);
    expect(hasScope({ environmentId: 1, systemId: 5 })).toBe(true);
  });
});

describe('Ask results', () => {
  it('shouldShowTheOneLineTraceFlowUnderTheHeadlineWhenTheAnswerHasOne', async () => {
    const withFlow = event(3, 'answer', {
      headline: 'Success: order went through', flow: 'Trace: Order Gateway → Product API. No span failed.',
      scope: SCOPE, systems: [finding(100, 'payment-svc', 'ok')],
    });
    routes([['POST', /\/products\/1\/ask$/, () => sse([event(0, 'plan', { steps: [] }), withFlow, usage])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await ask();
    expect(await screen.findByTestId('ask-flow')).toHaveTextContent('Trace: Order Gateway → Product API. No span failed.');
  });

  it('shouldShowTheSummaryOnTopThenTheSystemTableWithStatusAndTheOriginalLinks', async () => {
    const api = routes([['POST', /\/products\/1\/ask$/, () => sse([event(0, 'plan', { steps: [] }), event(1, 'system_result', finding(100, 'payment-svc', 'failed')), answer(SCOPE), usage])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await ask();

    const summary = await screen.findByTestId('ask-answer');
    expect(summary).toHaveTextContent('Payment PAY-1 failed in payment-svc');
    expect(summary).toHaveTextContent('ledger-db refused the connection.');
    expect(summary).toHaveTextContent('AI: 100 tokens in · 10 out · $0.04');
    expect(within(summary).getByRole('button', { name: 'Incident summary' })).toBeInTheDocument();

    const results = await screen.findByTestId('results');
    // the summary is above the table
    expect(summary.compareDocumentPosition(results) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const row = within(results).getByTestId('row-payment-svc');
    expect(row).toHaveTextContent('Failed');
    expect(row).toHaveTextContent('Confirmed');
    expect(row).toHaveTextContent('payment-svc could not reach ledger-db');
    expect(row).toHaveTextContent('Splunk · query');
    expect(row).toHaveTextContent('ERROR connection refused');
    const hrefs = within(row).getAllByRole('link').map((a) => a.getAttribute('href'));
    expect(hrefs).toEqual(expect.arrayContaining(['https://s.example/search?q=PAY-1', 'https://dt.example/service/payment-svc', 'https://dt.example/trace/PAY-1', 'https://dt.example/problems/payment-svc']));
    expect(within(results).getByRole('link', { name: /Payments overview/ })).toHaveAttribute('href', 'https://dash.example/payments');
    expect(within(results).getByTestId('row-ledger-db')).toHaveTextContent('ledger-db has no log evidence');
    expect(within(results).getByTestId('row-ledger-db')).toHaveTextContent('No tool configured for this system');

    const post = api.calls.find((c) => c.method === 'POST' && /\/investigations$/.test(c.url))!;
    expect(post.body).toEqual({ environmentId: 1, identifier: 'PAY-1', searchAnywhere: true, workflowId: 200, timeFrom: WINDOW.from, timeTo: WINDOW.to });
  });

  it('shouldShowTheSameSystemsAndLinksAsTheFieldsFormForTheSameScope', async () => {
    routes([['POST', /\/products\/1\/ask$/, () => sse([answer(SCOPE), usage])]]);
    const first = renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await ask();
    const fromAsk = await screen.findByTestId('results');
    const askNames = [...fromAsk.querySelectorAll('[data-testid^="row-"]')].map((r) => r.getAttribute('data-testid')).sort();
    const askLinks = [...fromAsk.querySelectorAll('a[href^="http"]')].map((a) => a.getAttribute('href')).sort();
    first.unmount();

    routes();
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    await userEvent.type(screen.getByLabelText('Identifier value'), 'PAY-1');
    await userEvent.selectOptions(screen.getByLabelText('Workflow'), '200');
    await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
    const fromFields = await screen.findByTestId('results');
    const fieldNames = [...fromFields.querySelectorAll('[data-testid^="row-"]')].map((r) => r.getAttribute('data-testid')).sort();
    const fieldLinks = [...fromFields.querySelectorAll('a[href^="http"]')].map((a) => a.getAttribute('href')).sort();

    expect(askNames.length).toBeGreaterThan(1);
    expect(askLinks.length).toBeGreaterThan(3);
    expect(askNames).toEqual(fieldNames);
    expect(askLinks).toEqual(fieldLinks);
  });

  it('shouldListAgentOnlyRowsUnderTheLinksTable', async () => {
    routes([['POST', /\/products\/1\/ask$/, () => sse([answer(SCOPE, [
      finding(100, 'payment-svc', 'ok'), finding(999, 'Kafka Order Events', 'unknown', { confidence: 'unknown', summary: 'no log entries' }),
    ]), usage])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await ask();
    await screen.findByTestId('results');
    const extra = await screen.findByTestId('ask-systems');
    expect(extra).toHaveTextContent('Kafka Order Events');
    expect(extra.closest('.card')).toHaveTextContent('Also checked by the agent');
    expect(extra).not.toHaveTextContent('payment-svc');
  });

  it('shouldKeepTheOwnTableAndSayLinksNeedAScopeWhenTheQuestionNamesNothing', async () => {
    const api = routes([['POST', /\/products\/1\/ask$/, () => sse([answer(undefined), usage])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await ask('are my platforms ok?');
    expect(await screen.findByTestId('ask-systems')).toHaveTextContent('payment-svc');
    expect(screen.getByTestId('ask-no-scope')).toHaveTextContent('Links need an identifier, a workflow or a system');
    expect(screen.queryByTestId('results')).not.toBeInTheDocument();
    expect(api.calls.some((c) => /\/investigations$/.test(c.url))).toBe(false);
  });

  it('shouldShowOneShortLineAndKeepTheFullTextInTheTitle', async () => {
    const long = `payment-svc rejected the order because ${'the stock reservation call returned 409 and it returned 409 to the caller. '.repeat(4)}`;
    routes([['POST', /\/products\/1\/ask$/, () => sse([answer(undefined, [finding(100, 'payment-svc', 'failed', { summary: long, reason: 'a different long reason', checkError: { code: 'timeout', message: 'Splunk: timed out' } })]), usage])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await ask();
    const row = await screen.findByTestId('ask-row-payment-svc');
    const line = row.querySelector('div[title]') as HTMLElement;
    expect(line.textContent!.length).toBeLessThanOrEqual(140);
    expect(line.textContent!.endsWith('…')).toBe(true);
    expect(line.getAttribute('title')).toBe(long);
    expect(row).not.toHaveTextContent('a different long reason');
    expect(row.querySelector('.muted')).toHaveTextContent('Splunk: timed out');
  });

  it('shouldShowTheLoadingTextWhileTheLinksLoadAndAnErrorWhenTheyFail', async () => {
    routes([['POST', /\/products\/1\/ask$/, () => sse([answer(SCOPE, [finding(100, 'payment-svc', 'ok')]), usage])],
      ['POST', /\/investigations$/, { status: 400, message: 'System is not available in this environment' }, 400]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await ask();
    expect(await screen.findByRole('alert')).toHaveTextContent('System is not available in this environment');
    expect(await screen.findByTestId('ask-systems')).toHaveTextContent('payment-svc');
  });
});

