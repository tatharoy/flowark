import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { StreamEvent } from '../../api/askTypes';
import { mockApi, renderPage } from '../../test/helpers';
import { AskPanel } from './AskPanel';
import { askReducer, initialAsk } from './askState';

const RUN = 'run-1';
const event = (seq: number, type: string, data: object): StreamEvent => ({ runId: RUN, seq, type, data } as unknown as StreamEvent);
const ENVS = [{ id: 1, name: 'production', label: 'Production', multiRegion: false }];
const encoder = new TextEncoder();
const chunk = (e: StreamEvent) => encoder.encode(`event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', ...e })}\n\n`);

const Q1 = { question: 'Which workflow do you mean?', index: 1, max: 4, allowText: true, options: [{ id: 'w1', label: 'Place Order' }, { id: 'w2', label: 'Refund Payment' }] };
const Q2 = { question: 'Which time window?', index: 2, max: 4, allowText: true, options: [{ id: 'h1', label: 'Last hour' }, { id: 'h24', label: 'Last 24 hours' }] };

/** A stream the test can push events into after the page has started reading it. */
function pushable() {
  let controller!: ReadableStreamDefaultController<Uint8Array>;
  const body = new ReadableStream<Uint8Array>({ start(c) { controller = c; } });
  return { response: () => new Response(body, { status: 200 }), push: (e: StreamEvent) => controller.enqueue(chunk(e)), close: () => controller.close() };
}

function setup(withSecondQuestion = true) {
  const stream = pushable();
  const answers: Array<Record<string, unknown>> = [];
  const api = mockApi([
    ['GET', /\/environments$/, ENVS],
    ['POST', /\/products\/1\/ask$/, () => { setTimeout(() => stream.push(event(0, 'clarify', Q1)), 0); return stream.response(); }],
    ['POST', /\/ask\/run-1\/clarification$/, (call: { body?: unknown }) => {
      answers.push(call.body as Record<string, unknown>);
      if (answers.length === 1 && withSecondQuestion) setTimeout(() => stream.push(event(1, 'clarify', Q2)), 0);
      return undefined;
    }],
    ['DELETE', /\/ask\/run-1$/, () => undefined],
  ]);
  return { api, stream, answers };
}

async function ask(text = 'are settlements slow?') {
  await userEvent.type(screen.getByLabelText('Ask Flowark'), text);
  await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
}

describe('several clarifying questions (reducer)', () => {
  it('shouldReplaceThePendingQuestionAndKeepTheAnsweredOnesInAHistory', () => {
    let s = askReducer(initialAsk, { type: 'start' });
    s = askReducer(s, { type: 'event', event: event(0, 'clarify', Q1) });
    expect(s.phase).toBe('clarify');
    s = askReducer(s, { type: 'resume', label: 'Place Order' });
    expect(s.phase).toBe('working');
    expect(s.history).toEqual([{ question: 'Which workflow do you mean?', answer: 'Place Order' }]);
    s = askReducer(s, { type: 'event', event: event(1, 'clarify', Q2) });
    expect(s.phase).toBe('clarify');
    expect(s.clarification?.question).toBe('Which time window?');
    s = askReducer(s, { type: 'resume', label: 'Last 24 hours' });
    expect(s.history.map((h) => h.answer)).toEqual(['Place Order', 'Last 24 hours']);
  });

  it('shouldStartAFreshRunWithAnEmptyHistory', () => {
    let s = askReducer(initialAsk, { type: 'start' });
    s = askReducer(s, { type: 'event', event: event(0, 'clarify', Q1) });
    s = askReducer(s, { type: 'resume', label: 'Place Order' });
    expect(askReducer(s, { type: 'start' }).history).toEqual([]);
  });
});

describe('several clarifying questions (panel)', () => {
  it('shouldAskTwoQuestionsInOneRunWithACounterAndAHistory', async () => {
    const { answers } = setup();
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await ask();
    let group = await screen.findByRole('group', { name: 'Question from Flowark' });
    expect(group).toHaveTextContent('Question 1 of up to 4');
    expect(screen.getByText('Waiting for your answer')).toBeInTheDocument();
    expect(within(group).getAllByRole('button')[0]).toHaveClass('primary');
    await userEvent.click(within(group).getByRole('button', { name: 'Place Order' }));

    group = await screen.findByText('Which time window?').then(() => screen.getByRole('group', { name: 'Question from Flowark' }));
    expect(group).toHaveTextContent('Question 2 of up to 4');
    expect(screen.getByTestId('ask-history')).toHaveTextContent('You answered: Place Order');
    await userEvent.click(within(group).getByRole('button', { name: 'Last 24 hours' }));

    await waitFor(() => expect(answers).toHaveLength(2));
    expect(answers[0]).toMatchObject({ version: 'flowark/v1', runId: RUN, optionId: 'w1' });
    expect(answers[1]).toMatchObject({ optionId: 'h24' });
    expect(answers[0]).not.toHaveProperty('text');
    expect(screen.getByTestId('ask-history')).toHaveTextContent('Place Order');
    expect(screen.getByTestId('ask-history')).toHaveTextContent('Last 24 hours');
  });

  it('shouldSendSomethingElseAsOtherWithTheTypedText', async () => {
    const { answers } = setup(false);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await ask();
    const group = await screen.findByRole('group', { name: 'Question from Flowark' });
    await userEvent.type(within(group).getByLabelText('Something else'), 'the nightly settlement report');
    await userEvent.click(within(group).getByRole('button', { name: 'Send' }));
    await waitFor(() => expect(answers).toHaveLength(1));
    expect(answers[0]).toMatchObject({ optionId: 'other', text: 'the nightly settlement report' });
    expect(await screen.findByTestId('ask-history')).toHaveTextContent('You answered: the nightly settlement report');
  });

  it('shouldSubmitTheTextWithEnter', async () => {
    const { answers } = setup(false);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await ask();
    const group = await screen.findByRole('group', { name: 'Question from Flowark' });
    await userEvent.type(within(group).getByLabelText('Something else'), 'payments only{Enter}');
    await waitFor(() => expect(answers).toHaveLength(1));
    expect(answers[0]).toMatchObject({ optionId: 'other', text: 'payments only' });
  });

  it('shouldKeepSendDisabledForBlankTextAndLimitItTo300Characters', async () => {
    setup(false);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await ask();
    const group = await screen.findByRole('group', { name: 'Question from Flowark' });
    const send = within(group).getByRole('button', { name: 'Send' });
    const box = within(group).getByLabelText('Something else') as HTMLInputElement;
    expect(send).toBeDisabled();
    await userEvent.type(box, '   ');
    expect(send).toBeDisabled();
    expect(box).toHaveAttribute('maxlength', '300');
    await userEvent.clear(box);
    await userEvent.type(box, 'abc');
    expect(send).toBeEnabled();
    expect(group).toHaveTextContent('3/300');
  });

  it('shouldNotOfferTheTextBoxWhenTheQuestionDoesNotAllowIt', async () => {
    const stream = pushable();
    mockApi([['GET', /\/environments$/, ENVS], ['POST', /\/products\/1\/ask$/, () => {
      setTimeout(() => stream.push(event(0, 'clarify', { question: 'Which environment?', options: [{ id: 'a', label: 'prod' }, { id: 'b', label: 'stg' }] })), 0);
      return stream.response();
    }]]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await ask();
    const group = await screen.findByRole('group', { name: 'Question from Flowark' });
    expect(within(group).queryByLabelText('Something else')).not.toBeInTheDocument();
    expect(group).not.toHaveTextContent('Question 1 of');
  });

  it('shouldCancelWhileAQuestionIsOpen', async () => {
    const { api } = setup(false);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await ask();
    await screen.findByRole('group', { name: 'Question from Flowark' });
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(api.calls.some((c) => c.method === 'DELETE')).toBe(true));
    expect(await screen.findByTestId('ask-error')).toHaveTextContent('Stopped');
    expect(screen.queryByRole('group', { name: 'Question from Flowark' })).not.toBeInTheDocument();
  });
});
