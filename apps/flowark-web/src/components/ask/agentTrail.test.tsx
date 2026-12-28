import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import type { AgentTrace, StreamEvent } from '../../api/askTypes';
import { mockApi, renderPage } from '../../test/helpers';
import { AgentTrailDrawer, slowest, tokenSplit } from './AgentTrailDrawer';
import { AskPanel } from './AskPanel';

const RUN = 'run-1';
const ENVS = [{ id: 1, name: 'production', label: 'Production', multiRegion: false }];
const event = (seq: number, type: string, data: object): StreamEvent => ({ runId: RUN, seq, type, data } as unknown as StreamEvent);

function sse(events: StreamEvent[]): Response {
  const text = events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', ...e })}\n\n`).join('');
  return new Response(new ReadableStream<Uint8Array>({ start(c) { c.enqueue(new TextEncoder().encode(text)); c.close(); } }), { status: 200 });
}

const ANSWERED: AgentTrace = {
  status: 'answered', startedAt: '2026-12-04T14:02:11Z', durationMs: 41200, tokens: { input: 2380, output: 889 }, cost: 0.04,
  reads: 1, readsLimit: 40, timeLimitMs: 90000, level: 'full',
  spans: [
    { id: 's1', kind: 'request', name: 'Request received', startMs: 0, durationMs: 0, status: 'ok', input: 'What happened to order ORD-1?' },
    { id: 's2', kind: 'orchestrator', name: 'Orchestrator: focus', agent: 'orchestrator', model: 'claude-sonnet-5-5', startMs: 10, durationMs: 3600, tokens: { input: 1282, output: 164 }, cost: 0.006, status: 'ok', input: 'the focus prompt', output: 'the focus reply' },
    { id: 's3', kind: 'flowark_api', name: 'Flowark API: get_queries', startMs: 3700, durationMs: 90, status: 'ok' },
    { id: 's4', kind: 'subagent', name: 'Log agent: Order Gateway', agent: 'logs', judge: 'code', startMs: 8500, durationMs: 600, status: 'ok', output: 'ok: 3 log lines' },
    { id: 's5', parentId: 's4', kind: 'tool', name: 'Splunk: search_logs', startMs: 8510, durationMs: 520, status: 'ok', rows: 3 },
    { id: 's6', parentId: 's5', kind: 'attempt', name: 'Attempt 1', attempt: 1, startMs: 8510, durationMs: 520, status: 'ok', exitCode: 0, command: "splunkctl search export 'search index=shopflark' --yes --output json" },
    { id: 's7', kind: 'orchestrator', name: 'Orchestrator: answer', agent: 'orchestrator', model: 'claude-sonnet-5-5', startMs: 9700, durationMs: 31500, tokens: { input: 1098, output: 725 }, status: 'ok' },
  ],
};

const TIMED_OUT: AgentTrace = {
  status: 'timed_out', reason: 'The time limit was reached; the systems not checked are listed.', startedAt: '2026-12-04T14:02:11Z',
  durationMs: 90500, tokens: { input: 1282, output: 164 }, reads: 3, level: 'metadata',
  spans: [
    { id: 's1', kind: 'request', name: 'Request received', startMs: 0, durationMs: 0, status: 'ok' },
    { id: 's2', kind: 'orchestrator', name: 'Orchestrator: focus', model: 'claude-sonnet-5-5', startMs: 10, durationMs: 3600, tokens: { input: 1282, output: 164 }, status: 'ok' },
    { id: 's3', kind: 'subagent', name: 'Log agent: Fulfillment Worker', judge: 'code', startMs: 4000, durationMs: 86000, status: 'ok' },
    { id: 's4', parentId: 's3', kind: 'tool', name: 'Splunk: search_logs', startMs: 4000, durationMs: 86000, status: 'timeout', error: 'Splunk: timed out' },
    { id: 's5', parentId: 's4', kind: 'attempt', name: 'Attempt 1', attempt: 1, startMs: 4000, durationMs: 30000, status: 'timeout', error: 'Splunk: timed out (retried after 1 s)' },
    { id: 's6', parentId: 's4', kind: 'attempt', name: 'Attempt 2', attempt: 2, startMs: 35000, durationMs: 30000, status: 'timeout', error: 'Splunk: timed out (retried after 2 s)' },
    { id: 's7', parentId: 's4', kind: 'attempt', name: 'Circuit opened for Splunk: skipped for the rest of the run', startMs: 90000, durationMs: 0, status: 'skipped' },
  ],
};

const FAILED: AgentTrace = {
  status: 'failed', reason: 'The agent failed: the model was not reachable', startedAt: '2026-12-04T14:02:11Z', durationMs: 2100,
  tokens: { input: 0, output: 0 }, reads: 0, level: 'full',
  spans: [
    { id: 's1', kind: 'request', name: 'Request received', startMs: 0, durationMs: 0, status: 'ok' },
    { id: 's2', kind: 'orchestrator', name: 'Orchestrator: focus', model: 'claude-sonnet-5-5', startMs: 10, durationMs: 2000, status: 'failed', error: 'the model was not reachable' },
  ],
};

describe('agent trail', () => {
  it('shouldShowTheLinkNextToManualSearchOnceTheRunSentItsTrailAndOpenTheDrawer', async () => {
    mockApi([
      ['GET', /\/environments$/, ENVS],
      ['POST', /\/products\/1\/ask$/, () => sse([event(0, 'answer', { headline: 'Order went through', systems: [] }), event(1, 'trace', ANSWERED)])],
    ]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    expect(screen.queryByTestId('trail-link')).not.toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened to ORD-1');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const link = await screen.findByTestId('trail-link');
    expect(link).toHaveAttribute('title', '41.2 s · 3,269 tokens · $0.04');
    await userEvent.click(link);
    const drawer = screen.getByRole('complementary', { name: 'Agent trail' });
    expect(within(drawer).getByTestId('trail-status')).toHaveTextContent('Answered');
    expect(within(drawer).getByTestId('trail-meta')).toHaveTextContent('41.2 s end to end');
    expect(within(drawer).getByTestId('trail-meta')).toHaveTextContent('1 of 40 reads');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('complementary', { name: 'Agent trail' })).not.toBeInTheDocument();
  });

  it('shouldAlsoOpenTheTrailFromTheLinkNextToTheTokenLine', async () => {
    const usage = { total: { input: 2380, output: 889 }, cost: { amount: 0.04 }, reads: 1 };
    mockApi([
      ['GET', /\/environments$/, ENVS],
      ['POST', /\/products\/1\/ask$/, () => sse([event(0, 'answer', { headline: 'Order went through', systems: [] }), event(1, 'usage', usage), event(2, 'trace', ANSWERED)])],
    ]);
    renderPage(<AskPanel onUseFields={() => undefined} />);
    await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened to ORD-1');
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }));
    const link = await within(await screen.findByTestId('ask-answer')).findByRole('button', { name: 'Agent trail' });
    expect(link.closest('.meta')).toHaveTextContent('tokens in');
    await userEvent.click(link);
    expect(screen.getByRole('complementary', { name: 'Agent trail' })).toBeInTheDocument();
  });

  it('shouldIndentChildrenAndOpenEachRowToItsDetails', async () => {
    renderPage(<AgentTrailDrawer trace={ANSWERED} runId={RUN} onClose={() => undefined} />);
    const subagent = screen.getByTestId('trail-s4');
    expect(subagent).toHaveTextContent('Judged in code, no AI');
    const attemptRow = within(screen.getByTestId('trail-s6')).getByRole('button');
    expect(attemptRow.style.paddingLeft).toBe('44px');  // two levels under the subagent
    await userEvent.click(within(subagent).getByRole('button'));
    expect(screen.getByTestId('trail-detail-s4')).toHaveTextContent('a log line fails on level ERROR or FATAL');
    await userEvent.click(attemptRow);
    expect(screen.getByTestId('trail-detail-s6')).toHaveTextContent("splunkctl search export 'search index=shopflark'");
    expect(screen.getByTestId('trail-detail-s6')).toHaveTextContent('never in the command');
    await userEvent.click(within(screen.getByTestId('trail-s2')).getByRole('button'));
    expect(screen.getByTestId('trail-detail-s2')).toHaveTextContent('the focus prompt');
    expect(screen.getByTestId('trail-detail-s2')).toHaveTextContent('the focus reply');
    await userEvent.click(within(screen.getByTestId('trail-s2')).getByRole('button'));
    expect(screen.queryByTestId('trail-detail-s2')).not.toBeInTheDocument();
  });

  it('shouldAddUpTheTokensAndNameTheSlowestStep', () => {
    expect(tokenSplit(ANSWERED)).toEqual({ orchestrator: [2380, 889], subagents: [0, 0], sum: [2380, 889] });
    expect(slowest(ANSWERED)?.name).toBe('Orchestrator: answer');
    renderPage(<AgentTrailDrawer trace={ANSWERED} onClose={() => undefined} />);
    const totals = screen.getByTestId('trail-totals');
    expect(totals).toHaveTextContent('orchestrator 2,380 / 889 + subagents and tools 0 / 0 = 2,380 / 889');
    expect(totals).toHaveTextContent('Slowest step: Orchestrator: answer, 31.5 s of 41.2 s');
  });

  it('shouldShowATimedOutRunWithItsAttemptsAndOnlyTheStepsThatWentWrong', async () => {
    renderPage(<AgentTrailDrawer trace={TIMED_OUT} onClose={() => undefined} />);
    expect(screen.getByTestId('trail-status')).toHaveTextContent('Timed out');
    expect(screen.getByTestId('trail-reason')).toHaveTextContent('time limit was reached');
    expect(screen.getByLabelText('Errors only')).toBeChecked();
    expect(screen.queryByTestId('trail-s2')).not.toBeInTheDocument();  // the focus step ended OK
    expect(screen.getByTestId('trail-s5')).toHaveTextContent('Timed out');
    expect(screen.getByTestId('trail-s7')).toHaveTextContent('Circuit opened for Splunk');
    await userEvent.click(within(screen.getByTestId('trail-s5')).getByRole('button'));
    expect(screen.getByTestId('trail-detail-s5')).toHaveTextContent('retried after 1 s');
    expect(screen.getByTestId('trail-detail-s5')).toHaveTextContent('Not kept at logging level metadata');
    await userEvent.click(screen.getByLabelText('Errors only'));
    expect(screen.getByTestId('trail-s2')).toBeInTheDocument();
  });

  it('shouldShowAFailedRunWithItsReason', () => {
    renderPage(<AgentTrailDrawer trace={FAILED} onClose={() => undefined} />);
    expect(screen.getByTestId('trail-status')).toHaveTextContent('Failed');
    expect(screen.getByTestId('trail-reason')).toHaveTextContent('The agent failed');
    expect(screen.getByTestId('trail-s2')).toHaveTextContent('Failed');
  });
});
