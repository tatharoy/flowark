import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { parseSse, SILENCE_LIMIT_MS, streamFailureMessage } from '../../api/ask';
import type { StreamEvent } from '../../api/askTypes';
import { mockApi, PRODUCT, renderPage } from '../../test/helpers';
import { InvestigatePage } from '../../pages/InvestigatePage';
import { AskPanel } from './AskPanel';
import { askReducer, initialAsk, tokensLine } from './askState';

const RUN = 'run-1';
const finding = (id: number, name: string, status: string, extra: object = {}) => ({
  runId: RUN, systemId: id, systemName: name, status, confidence: 'confirmed', summary: `${name} ${status}`, ...extra,
});
const event = (seq: number, type: string, data: object): StreamEvent => ({ runId: RUN, seq, type, data } as unknown as StreamEvent);

/** A server-sent-events body, delivered in two chunks cut in the middle of an event. */
function sse(events: StreamEvent[]): Response {
  const text = events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', ...e })}\n\n`).join('');
  const cut = Math.floor(text.length / 2);
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      controller.enqueue(encoder.encode(text.slice(0, cut)));
      controller.enqueue(encoder.encode(text.slice(cut)));
      controller.close();
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

const ENVS = [{ id: 1, name: 'production', label: 'Production', multiRegion: false }];

describe('parseSse', () => {
  it('shouldReturnCompleteEventsAndKeepTheUnfinishedRest', () => {
    const a = `data: ${JSON.stringify({ type: 'plan', seq: 0 })}\n\n`;
    const half = 'data: {"type":"progr';
    const parsed = parseSse(a + half);
    expect(parsed.events).toHaveLength(1);
    expect(parsed.rest).toBe(half);
    const next = parseSse(`${parsed.rest}ess","seq":1}\r\n\r\n`);
    expect(next.events[0]).toMatchObject({ type: 'progress', seq: 1 });
  });

  it('shouldDropABrokenEventAndIgnoreCommentLines', () => {
    expect(parseSse(': keep-alive\n\ndata: not json\n\n').events).toEqual([]);
  });
});

describe('askReducer', () => {
  it('shouldFillRowsAsTheyArriveAndFinishWithTheAnswer', () => {
    let s = askReducer(initialAsk, { type: 'start' });
    s = askReducer(s, { type: 'event', event: event(0, 'plan', { steps: [{ id: 's1', systemId: 1, signal: 'logs' }, { id: 's2', systemId: 2, signal: 'logs' }] }) });
    s = askReducer(s, { type: 'event', event: event(1, 'system_result', finding(1, 'Order API', 'ok')) });
    s = askReducer(s, { type: 'event', event: event(2, 'system_result', finding(1, 'Order API', 'failed')) });
    expect(s.findings.map((f) => f.status)).toEqual(['failed']);
    s = askReducer(s, { type: 'event', event: event(3, 'answer', { headline: 'H', systems: [] }) });
    expect(s.phase).toBe('done');
  });

  it('shouldKeepTheBetterRowWhenALaterSignalCouldNotTell', () => {
    let s = askReducer(initialAsk, { type: 'start' });
    s = askReducer(s, { type: 'event', event: event(1, 'system_result', finding(1, 'Order Gateway', 'ok')) });
    s = askReducer(s, { type: 'event', event: event(2, 'system_result', finding(1, 'Order Gateway', 'unknown')) });
    expect(s.findings.map((f) => f.status)).toEqual(['ok']);
    s = askReducer(s, { type: 'event', event: event(3, 'system_result', finding(1, 'Order Gateway', 'failed')) });
    expect(s.findings.map((f) => f.status)).toEqual(['failed']);
  });

  it('shouldEndWithAnErrorWhenTheStreamClosesWithoutAnAnswer', () => {
    const s = askReducer(askReducer(initialAsk, { type: 'start' }), { type: 'end' });
    expect(s.phase).toBe('error');
  });

  it('shouldKeepTheAnswerWhenCancelledAfterIt', () => {
    let s = askReducer(initialAsk, { type: 'start' });
    s = askReducer(s, { type: 'event', event: event(0, 'answer', { headline: 'H', systems: [] }) });
    expect(askReducer(s, { type: 'cancelled' }).phase).toBe('done');
  });

  it('shouldFormatTheUsageLine', () => {
    expect(tokensLine({ runId: RUN, total: { input: 18240, output: 1180 }, agents: [], reads: 5, cost: { amount: 0.11, currency: 'USD', source: 'price_list' } }))
      .toBe('AI: 18,240 tokens in · 1,180 out · $0.11');
  });
});

describe('AskPanel', () => {
  const answerEvents = [
    event(0, 'plan', { steps: [{ id: 's1', systemId: 1, signal: 'logs' }, { id: 's2', systemId: 6, signal: 'logs' }] }),
    event(1, 'system_result', finding(1, 'Payment API', 'failed', { reason: 'fraud check timeout', evidence: ['ERROR fraud check timeout'], sources: [{ tool: 'Dynatrace', kind: 'query', queryId: 'q1' }] })),
    event(2, 'system_result', finding(6, 'Customer API', 'failed', { observedFrom: 'Order API', contact: { ownerTeam: 'Customer 360', escalationChannel: '#cust-360-oncall' } })),
    event(3, 'answer', {
      headline: 'Order failed at Payment API', cause: 'The fraud check timed out.', impact: 'Not charged.', causeConfidence: 'inferred',
      systems: [finding(1, 'Payment API', 'failed', { reason: 'fraud check timeout', evidence: ['ERROR fraud check timeout'], sources: [{ tool: 'Dynatrace', kind: 'query', queryId: 'q1' }] }),
        finding(6, 'Customer API', 'failed', { observedFrom: 'Order API', contact: { ownerTeam: 'Customer 360', escalationChannel: '#cust-360-oncall' } })],
      followUps: ['Check Fraud Check cold starts'], assumptions: ['production'],
    }),
    event(4, 'usage', { total: { input: 100, output: 10 }, agents: [], reads: 2, cost: { amount: 0.04, currency: 'USD', source: 'price_list' } }),
  ];

  it('shouldStreamTheAnswerWithRowsEvidenceContactAndUsage', async () => {
    const api = mockApi([['GET', /\/environments$/, ENVS], ['POST', /\/products\/1\/ask$/, () => sse(answerEvents)]]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened to ord-1?');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));

    const answer = await screen.findByTestId('ask-answer');
    expect(within(answer).getByText('Order failed at Payment API')).toBeInTheDocument();
    expect(answer).toHaveTextContent('The fraud check timed out.');
    expect(answer).toHaveTextContent('AI: 100 tokens in · 10 out · $0.04');
    const table = screen.getByTestId('ask-systems');
    expect(within(table).getByTestId('ask-row-Payment API')).toHaveTextContent('Failed');
    expect(within(table).getByTestId('ask-row-Payment API')).toHaveTextContent('ERROR fraud check timeout');
    expect(within(table).getByTestId('ask-row-Payment API')).toHaveTextContent('Dynatrace · query');
    expect(within(table).getByTestId('contact-block')).toHaveTextContent('Handed over to Customer 360');
    const sentBody = api.calls.find((c) => c.method === 'POST' && /\/ask$/.test(c.url))?.body as Record<string, unknown>;
    expect(sentBody).toMatchObject({ question: 'what happened to ord-1?', environmentId: 1 });
    expect(typeof sentBody.timeFrom).toBe('string');
  });

  it('shouldAskOneQuestionWithButtonsAndSendTheChosenId', async () => {
    const api = mockApi([
      ['GET', /\/environments$/, ENVS],
      ['POST', /\/products\/1\/ask$/, () => sse([event(0, 'clarify', { question: 'Which environment?', options: [{ id: 'prod', label: 'production' }, { id: 'stg', label: 'staging' }] })])],
      ['POST', /\/ask\/run-1\/clarification$/, () => undefined],
    ]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'are my platforms ok?');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const group = await screen.findByRole('group', { name: 'Question from Flowark' });
    await userEvent.click(within(group).getByRole('button', { name: 'staging' }));
    await waitFor(() => expect(api.calls.some((c) => /clarification$/.test(c.url))).toBe(true));
    expect(api.calls.find((c) => /clarification$/.test(c.url))?.body).toMatchObject({ runId: RUN, optionId: 'stg' });
  });

  it('shouldShowTheFallbackMessageAndTheLinks', async () => {
    mockApi([
      ['GET', /\/environments$/, ENVS],
      ['POST', /\/products\/1\/ask$/, () => sse([event(0, 'fallback', { reason: 'agent_unavailable', message: 'AI query failed, check directly' })])],
    ]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened?');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const banner = await screen.findByTestId('ai-fallback');
    expect(banner).toHaveTextContent('AI query failed, check directly');
    expect(screen.getByText(/names no identifier, workflow or system/)).toBeInTheDocument();
  });

  it('shouldShowAnErrorWhenTheApiRefusesTheQuestion', async () => {
    mockApi([['GET', /\/environments$/, ENVS], ['POST', /\/products\/1\/ask$/, { status: 404, message: 'Environment 9 was not found' }, 404]]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'hi');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    expect(await screen.findByTestId('ask-error')).toHaveTextContent('Environment 9 was not found');
  });

  it('shouldCancelARunAndTellTheApi', async () => {
    let release: () => void = () => undefined;
    const open = new Promise<void>((resolve) => { release = resolve; });
    const api = mockApi([
      ['GET', /\/environments$/, ENVS],
      ['POST', /\/products\/1\/ask$/, () => {
        const encoder = new TextEncoder();
        const body = new ReadableStream<Uint8Array>({
          async start(controller) {
            controller.enqueue(encoder.encode(`data: ${JSON.stringify({ version: 'flowark/v1', ...event(0, 'plan', { steps: [{ id: 's1', systemId: 1, signal: 'logs' }] }) })}\n\n`));
            await open;
            controller.close();
          },
        });
        return new Response(body, { status: 200 });
      }],
      ['DELETE', /\/ask\/run-1$/, () => undefined],
    ]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'slow one');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    await screen.findByText(/Checking 1 system/);
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'DELETE')).toBe(true));
    expect(await screen.findByTestId('ask-error')).toHaveTextContent('Stopped');
    release();
  });

  it('shouldSayConnectionClosedAfterTheSilenceLimitAndOtherwiseConnectionLost', () => {
    expect(streamFailureMessage(SILENCE_LIMIT_MS)).toBe('Connection closed. Please start a new question.');
    expect(streamFailureMessage(115_000)).toBe('Connection closed. Please start a new question.');
    expect(streamFailureMessage(3_000)).toBe('The connection was lost. Please start a new question.');
  });

  it('shouldShowOneClearMessageWhenTheStreamBreaksNotTwoRawOnes', async () => {
    mockApi([
      ['GET', /\/environments$/, ENVS],
      ['POST', /\/products\/1\/ask$/, () => new Response(new ReadableStream<Uint8Array>({ start(c) { c.error(new TypeError('network error')); } }), { status: 200 })],
    ]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'q');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const error = await screen.findByTestId('ask-error');
    expect(error).toHaveTextContent('The connection was lost. Please start a new question.');
    expect(error).not.toHaveTextContent('The answer stopped');
    expect(screen.getAllByRole('alert')).toHaveLength(1);
  });

  it('shouldSayConnectionClosedAndOfferTheSuggestionsAgainWhenTheQuestionWentUnanswered', async () => {
    const clarify = event(1, 'clarify', { question: 'What should I look into?', options: [{ id: 'wf-1', label: 'Place Order' }] });
    mockApi([
      ['GET', /\/environments$/, ENVS],
      ['POST', /\/products\/1\/ask$/, () => new Response(new ReadableStream<Uint8Array>({
        start(c) {
          c.enqueue(new TextEncoder().encode(`data: ${JSON.stringify({ version: 'flowark/v1', ...clarify })}

`));
          setTimeout(() => c.error(new TypeError('network error')), 30);
        },
      }), { status: 200 })],
    ]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'try anything');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const error = await screen.findByTestId('ask-error');
    expect(error).toHaveTextContent('Connection closed. Please start a new question.');
    expect(error.textContent).not.toMatch(/Flowark asked/);  // short, not a paragraph
    expect(screen.getByRole('button', { name: /What happened to order/ })).toBeInTheDocument();  // the suggestions are back
  });

  it('shouldOfferTheFieldsFormInsteadAndComeBack', async () => {
    mockApi([['GET', /\/environments$/, ENVS], ['GET', /\/workflows/, { content: [] }], ['GET', /\/systems/, { content: [] }], ['GET', /\/platforms$/, []]]);
    renderPage(<InvestigatePage />, '/', undefined, { ...PRODUCT, investigationModeDefault: 'ai_assisted' });
    await userEvent.click(await screen.findByRole('button', { name: 'Manual search' }));
    expect(await screen.findByLabelText('Identifier value')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'AI Assist' }));
    expect(await screen.findByLabelText('Ask Flowark')).toBeInTheDocument();
  });

  it('shouldKeepALinksOnlyProductOnTheFieldsFormWithAHintToSwitchMode', async () => {
    mockApi([['GET', /\/environments$/, ENVS], ['GET', /\/workflows/, { content: [] }], ['GET', /\/systems/, { content: [] }], ['GET', /\/platforms$/, []]]);
    renderPage(<InvestigatePage />);
    expect(await screen.findByLabelText('Identifier value')).toBeInTheDocument();
    expect(screen.queryByLabelText('Ask Flowark')).not.toBeInTheDocument();
    expect(screen.getByText(/Links-Only mode/)).toHaveTextContent('AI Assisted');
  });
});
