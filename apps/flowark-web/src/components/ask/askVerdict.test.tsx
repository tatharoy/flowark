import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { AgentAnswer, AgentScope, AgentStatus, StreamEvent } from '../../api/askTypes';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, WORKFLOWS, PRODUCT, mockApi, renderPage } from '../../test/helpers';
import { AskPanel } from './AskPanel';
import { askReducer, initialAsk, investigationBody, statusOf } from './askState';
import { draftIncident } from './incident';

const RUN = 'run-1';
const WINDOW = { from: '2026-10-28T10:00:00Z', to: '2026-10-28T11:00:00Z' };
const NA_LINE = 'No logs for this system. Attach a system dashboard to see its health.';

const finding = (id: number, name: string, status: string, extra: object = {}) => ({
  runId: RUN, systemId: id, systemName: name, status, confidence: 'confirmed', summary: `${name} ${status}`, ...extra,
});
const notRead = (id: number, name: string) => finding(id, name, 'not_applicable', { confidence: 'unknown', summary: NA_LINE });
const event = (seq: number, type: string, data: object): StreamEvent => ({ runId: RUN, seq, type, data } as unknown as StreamEvent);

function sse(events: StreamEvent[]): Response {
  const text = events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', ...e })}\n\n`).join('');
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({ start(c) { c.enqueue(encoder.encode(text)); c.close(); } });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

const INVESTIGATION = {
  mode: 'A', identifier: 'ORD-1', environmentId: 1, environmentName: 'dev', workflowId: 200,
  systems: [
    { systemId: 100, systemName: 'payment-svc', systemType: 'application', platformName: 'AKS', deployed: true, deployedIn: ['dev'] },
    { systemId: 101, systemName: 'ledger-db', systemType: 'database', platformName: 'AKS', deployed: true, deployedIn: ['dev'] },
  ],
  links: [{ systemId: 100, systemName: 'payment-svc', systemType: 'application', toolName: 'Splunk', toolCategory: 'logging', kind: 'log_search',
    url: 'https://s.example/search?q=ORD-1', query: 'x', filters: '', context: [] }],
  missingLinks: [{ systemId: 101, systemName: 'ledger-db', reason: 'No tool configured for this system', code: 'no_tool' }],
  dashboards: [], workflowLinks: [],
};

const routes = (extra: Parameters<typeof mockApi>[0] = []) => mockApi([
  ...extra,
  ['GET', /\/environments$/, ENVS],
  ['GET', /\/tools$/, TOOLS],
  ['GET', /\/platforms$/, PLATFORMS],
  ['GET', /\/systems(\?|$)/, SYSTEMS],
  ['GET', /\/workflows(\?|$)/, WORKFLOWS],
  ['POST', /\/investigations$/, INVESTIGATION],
]);

const ROWS = [finding(100, 'payment-svc', 'ok', { confidence: 'inferred' }), notRead(101, 'ledger-db')];

const answer = (extra: Partial<AgentAnswer> & { scope?: AgentScope }, systems: object[] = ROWS) => event(3, 'answer', {
  headline: 'Success: payment-svc accepted the order and none of the systems with logs shows an error.', systems, ...extra,
});

const AI = { ...PRODUCT, investigationModeDefault: 'ai_assisted' as const };

async function ask(question = 'what happened to order ORD-1?') {
  await userEvent.type(screen.getByLabelText('Ask Flowark'), question);
  await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
}

describe('not_applicable (Not read)', () => {
  it('shouldMapNotApplicableToAGreyNotReadStatusThatIsNotAProblem', () => {
    const s = statusOf('not_applicable');
    expect(s.label).toBe('Not read');
    expect(s.st).toBe('na');
  });

  it('shouldKeepTheMoreInformativeRowByPriority', () => {
    const feed = (...statuses: AgentStatus[]) => statuses.reduce((state, status, i) => askReducer(state,
      { type: 'event', event: event(i, 'system_result', finding(101, 'ledger-db', status)) }), askReducer(initialAsk, { type: 'start' }));
    expect(feed('ok', 'not_applicable').findings[0].status).toBe('ok');
    expect(feed('not_applicable', 'unknown').findings[0].status).toBe('not_applicable');
    expect(feed('unknown', 'not_applicable').findings[0].status).toBe('not_applicable');
    expect(feed('not_applicable', 'not_reached').findings[0].status).toBe('not_applicable');
    expect(feed('not_applicable', 'not_checked').findings[0].status).toBe('not_applicable');
    expect(feed('not_applicable', 'ok').findings[0].status).toBe('ok');
    expect(feed('not_applicable', 'failed').findings[0].status).toBe('failed');
  });

  it('shouldShowNotReadWithTheAttachDashboardLineAndNotCountItAsAProblem', async () => {
    routes([['POST', /\/products\/1\/ask$/, () => sse([event(1, 'system_result', notRead(101, 'ledger-db')), answer({ verdict: 'success', scope: { identifier: 'ORD-1', workflowId: 200, environmentId: 1, window: WINDOW } })])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, AI);
    await ask();
    const results = await screen.findByTestId('results');
    const row = within(results).getByTestId('row-ledger-db');
    expect(row).toHaveTextContent('Not read');
    expect(row).toHaveTextContent(NA_LINE);
    expect(row).not.toHaveTextContent('Unknown');
    expect(row.querySelector('.st.na')).not.toBeNull();
    expect(row.querySelector('.st.unk')).toBeNull();
    // no confidence chip for a system that was not read
    expect(row.querySelector('.conf')).toBeNull();
    // the answer card is a success, not a warning
    const card = screen.getByTestId('ask-answer');
    expect(card.className).toContain('ok');
    expect(card.className).not.toContain('warn');
  });

  it('shouldShowNotReadInTheOwnTableWhenThereIsNoScope', async () => {
    routes([['POST', /\/products\/1\/ask$/, () => sse([answer({ verdict: 'success' })])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, AI);
    await ask('is everything ok?');
    const row = await screen.findByTestId('ask-row-ledger-db');
    expect(row).toHaveTextContent('Not read');
    expect(row).toHaveTextContent(NA_LINE);
    expect(row.querySelector('.st.na')).not.toBeNull();
    expect(row.querySelector('.conf')).toBeNull();
  });
});

describe('identifierRole of the scope', () => {
  it('shouldSendTheScopesIdentifierRoleInTheInvestigationsRequest', () => {
    const base: AgentScope = { identifier: 'ORD-1', workflowId: 200, environmentId: 1, window: WINDOW };
    expect(investigationBody({ ...base, identifierRole: 'object_id' }).identifierRole).toBe('object_id');
    expect(investigationBody({ ...base, identifierRole: 'correlation_id' }).identifierRole).toBe('correlation_id');
    expect(investigationBody(base)).toMatchObject({ searchAnywhere: true });
    expect(investigationBody(base)).not.toHaveProperty('identifierRole');
    expect(investigationBody({ environmentId: 1, systemId: 3, identifierRole: 'object_id' })).not.toHaveProperty('identifierRole');
  });

  it('shouldCallInvestigationsWithObjectIdAndSayObjectIdInTheChips', async () => {
    const api = routes([['POST', /\/products\/1\/ask$/, () => sse([answer({ verdict: 'success', scope: { identifier: 'ORD-1', identifierRole: 'object_id', workflowId: 200, environmentId: 1, window: WINDOW } })])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, AI);
    await ask();
    const results = await screen.findByTestId('results');
    const post = api.calls.find((c) => c.method === 'POST' && /\/investigations$/.test(c.url))!;
    expect(post.body).toMatchObject({ identifier: 'ORD-1', identifierRole: 'object_id' });
    expect(within(results.parentElement as HTMLElement).getAllByText('object id').length).toBeGreaterThan(0);
  });

  it('shouldCallInvestigationsWithCorrelationIdByDefaultAndSayCorrelationId', async () => {
    const api = routes([['POST', /\/products\/1\/ask$/, () => sse([answer({ verdict: 'success', scope: { identifier: 'ORD-1', identifierRole: 'correlation_id', workflowId: 200, environmentId: 1, window: WINDOW } })])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, AI);
    await ask();
    const results = await screen.findByTestId('results');
    expect(api.calls.find((c) => c.method === 'POST' && /\/investigations$/.test(c.url))!.body).toMatchObject({ identifierRole: 'correlation_id' });
    expect(within(results.parentElement as HTMLElement).getAllByText('correlation id').length).toBeGreaterThan(0);
  });
});

describe('verdict', () => {
  const cardFor = async (verdict: AgentAnswer['verdict'], systems: object[], extra: object = {}) => {
    routes([['POST', /\/products\/1\/ask$/, () => sse([answer({ verdict, ...extra }, systems)])]]);
    renderPage(<AskPanel onUseFields={() => undefined} />, '/', undefined, AI);
    await ask();
    return screen.findByTestId('ask-answer');
  };

  it('shouldStyleASuccessGreen', async () => {
    const card = await cardFor('success', ROWS);
    expect(card.className).toContain('ok');
  });

  it('shouldStyleAFailureRedAndAnEffectOnlyAmber', async () => {
    const red = await cardFor('failed', [finding(100, 'payment-svc', 'failed')]);
    expect(red.className).not.toMatch(/\b(ok|warn|unclear)\b/);
  });

  it('shouldStyleAFailedVerdictWithOnlyAffectedRowsAmber', async () => {
    const amber = await cardFor('failed', [finding(100, 'payment-svc', 'affected')]);
    expect(amber.className).toContain('warn');
  });

  it('shouldStyleUnclearGrey', async () => {
    const card = await cardFor('unclear', [finding(100, 'payment-svc', 'unknown', { confidence: 'unknown' })]);
    expect(card.className).toContain('unclear');
    expect(card.className).not.toMatch(/\b(ok|warn)\b/);
  });

  it('shouldFallBackToTheRowsWhenThereIsNoVerdict', async () => {
    const card = await cardFor(undefined, ROWS);
    expect(card.className).toContain('ok');
  });

  it('shouldLeaveOutTheCauseAndImpactBlockForASuccessWithoutThem', async () => {
    const card = await cardFor('success', ROWS);
    expect(card.querySelector('.cause')).toBeNull();
    expect(card).not.toHaveTextContent('Likely cause');
    expect(card).not.toHaveTextContent('Impact');
  });

  it('shouldStillShowCauseAndImpactWhenTheyAreGiven', async () => {
    const card = await cardFor('failed', [finding(100, 'payment-svc', 'failed')], { cause: 'The fraud check timed out.', impact: 'Not charged.' });
    expect(card).toHaveTextContent('Likely cause');
    expect(card).toHaveTextContent('Not charged.');
  });
});

describe('incident draft for a success', () => {
  const success = { version: 'flowark/v1', runId: RUN, verdict: 'success' as const, headline: 'Success: payment-svc accepted the order.', assumptions: ['dev'],
    systems: [
      finding(100, 'payment-svc', 'ok', { confidence: 'inferred', sources: [{ tool: 'Splunk', kind: 'query' }] }),
      finding(102, 'orders-api', 'unknown', { confidence: 'unknown', summary: 'No log lines found.' }),
      notRead(101, 'ledger-db'), notRead(103, 'Kafka Order Events'),
    ] } as unknown as AgentAnswer;

  it('shouldSayNoFailureFoundAndListWhatWasChecked', () => {
    const draft = draftIncident(success);
    expect(draft.text).toContain('No failure found.');
    expect(draft.text).toContain('Checked: payment-svc.');
    expect(draft.text).not.toContain('What failed');
  });

  it('shouldListNotReadSystemsNeutrallyAndNeverAsProblemsOrNotChecked', () => {
    const text = draftIncident(success).text;
    expect(text).toContain('Not read: ledger-db, Kafka Order Events');
    expect(text).not.toMatch(/Not checked:[^\n]*ledger-db/);
    expect(text).not.toMatch(/What failed:[\s\S]*ledger-db/);
    expect(text).toMatch(/Not checked:[^\n]*orders-api/);
  });

  it('shouldKeepTheFailureLayoutForAFailure', () => {
    const failed = { ...success, verdict: 'failed', impact: 'Not charged.', systems: [finding(100, 'payment-svc', 'failed'), notRead(101, 'ledger-db')] } as unknown as AgentAnswer;
    const text = draftIncident(failed).text;
    expect(text).toContain('What failed:');
    expect(text).not.toContain('No failure found.');
    expect(text).toContain('Not read: ledger-db');
  });
});
