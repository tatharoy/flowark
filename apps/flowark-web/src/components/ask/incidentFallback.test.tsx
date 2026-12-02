import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import type { StreamEvent } from '../../api/askTypes';
import { mockApi, renderPage } from '../../test/helpers';
import { AskPanel } from './AskPanel';
import { asMarkdown, draftIncident } from './incident';

const RUN = 'run-1';
const ENVS = [{ id: 1, name: 'production', label: 'Production', multiRegion: false }];
const event = (seq: number, type: string, data: object): StreamEvent => ({ runId: RUN, seq, type, data } as unknown as StreamEvent);
const finding = (id: number, name: string, status: string, extra: object = {}) => ({
  runId: RUN, systemId: id, systemName: name, status, confidence: 'confirmed', summary: `${name} ${status}`, ...extra,
});

function sse(events: StreamEvent[]): Response {
  const text = events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify({ version: 'flowark/v1', ...e })}\n\n`).join('');
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({ start(c) { c.enqueue(encoder.encode(text)); c.close(); } });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

const ask = async (route: () => Response) => {
  const api = mockApi([['GET', /\/environments$/, ENVS], ['POST', /\/products\/1\/ask$/, route]]);
  renderPage(<AskPanel onUseFields={() => undefined} />);
  await userEvent.type(screen.getByLabelText('Ask Flowark'), 'what happened?');
  await userEvent.click(screen.getByRole('button', { name: 'Investigate' }));
  return api;
};

describe('fallback help', () => {
  it.each([
    ['ai_disabled', 'Settings → AI model', '/settings'],
    ['not_configured', 'Settings → Connectors', '/settings'],
    ['spend_cap_reached', 'Settings → AI model', '/settings'],
    ['mode_links_only', 'Setup, step 3', '/setup'],
  ])('shouldExplainWhy_%s_AndWhereToChangeIt', async (reason, link, to) => {
    await ask(() => sse([event(0, 'fallback', { reason, message: 'Here are the links.' })]));
    const help = await screen.findByTestId('ai-fallback-help');
    expect(help).toHaveTextContent('Here are the links.');
    expect(within(help).getByRole('link', { name: link })).toHaveAttribute('href', to);
    expect(screen.queryByTestId('ai-fallback')).not.toBeInTheDocument();
  });

  it('shouldKeepTheCheckDirectlyBannerForAnAgentFailure', async () => {
    await ask(() => sse([event(0, 'fallback', { reason: 'agent_failed', message: 'AI query failed, check directly' })]));
    expect(await screen.findByTestId('ai-fallback')).toHaveTextContent('AI query failed, check directly');
    expect(screen.queryByTestId('ai-fallback-help')).not.toBeInTheDocument();
  });
});

describe('incident summary', () => {
  const answer = {
    runId: RUN, headline: 'Order failed at Payment API', cause: 'The fraud check timed out.', impact: 'The order was not charged.', causeConfidence: 'inferred',
    assumptions: ['production'],
    systems: [
      finding(1, 'Payment API', 'failed', { reason: 'fraud check timeout', sources: [{ tool: 'Dynatrace', kind: 'query' }] }),
      finding(2, 'Order API', 'ok'),
      finding(3, 'Notification Service', 'not_checked'),
      finding(6, 'Customer API', 'failed', { reason: 'answered 503 after 30 s', contact: { ownerTeam: 'Customer 360', escalationChannel: '#cust-360-oncall' } }),
    ],
  } as unknown as Parameters<typeof draftIncident>[0];

  it('shouldDraftImpactFailuresCauseEvidenceHandoverAndWhatWasNotChecked', () => {
    const d = draftIncident(answer);
    expect(d.title).toBe('Order failed at Payment API');
    expect(d.text).toContain('Impact: The order was not charged.');
    expect(d.text).toContain('- Payment API (Failed, Confirmed): fraud check timeout');
    expect(d.text).not.toContain('- Order API');
    expect(d.text).toContain('Likely cause (Inferred): The fraud check timed out.');
    expect(d.text).toContain('Evidence: Dynatrace (query).');
    expect(d.text).toContain('Handed over to:\n- Customer 360 (#cust-360-oncall): Customer API, answered 503 after 30 s. Flowark did not look inside that system.');
    expect(d.text).toContain('Not checked: Notification Service.');
    expect(asMarkdown(d).startsWith('# Order failed at Payment API\n\n')).toBe(true);
  });

  it('shouldOpenEditAndCopyTheSummaryWithoutPostingAnything', async () => {
    const writeText = vi.fn(async () => undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    const api = await ask(() => sse([event(0, 'answer', answer as unknown as object)]));
    await userEvent.click(await screen.findByRole('button', { name: 'Incident summary' }));
    const drawer = await screen.findByLabelText('Incident summary');
    expect(within(drawer).getByLabelText('Summary title')).toHaveValue('Order failed at Payment API');
    expect((within(drawer).getByLabelText('Summary text') as HTMLTextAreaElement).value).toContain('Handed over to');
    expect(within(drawer).getByText(/does not post it anywhere/)).toBeInTheDocument();
    await userEvent.clear(within(drawer).getByLabelText('Summary title'));
    await userEvent.type(within(drawer).getByLabelText('Summary title'), 'Payments failing');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Copy' }));
    await waitFor(() => expect(writeText).toHaveBeenCalled());
    expect((writeText.mock.calls[0] as unknown as string[])[0].startsWith('# Payments failing')).toBe(true);
    expect(await within(drawer).findByRole('status')).toHaveTextContent('Copied as Markdown.');
    expect(api.calls.filter((c) => c.method !== 'GET' && !/\/ask$/.test(c.url))).toHaveLength(0);
  });

  it('shouldDownloadTheSummaryAsAMarkdownFile', async () => {
    const created: Blob[] = [];
    (URL as unknown as { createObjectURL: (b: Blob) => string }).createObjectURL = (b: Blob) => { created.push(b); return 'blob:x'; };
    (URL as unknown as { revokeObjectURL: (u: string) => void }).revokeObjectURL = () => undefined;
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    await ask(() => sse([event(0, 'answer', answer as unknown as object)]));
    await userEvent.click(await screen.findByRole('button', { name: 'Incident summary' }));
    const drawer = await screen.findByLabelText('Incident summary');
    await userEvent.click(within(drawer).getByRole('button', { name: 'Download' }));
    expect(await within(drawer).findByRole('status')).toHaveTextContent('Downloaded incident-summary.md');
    expect(created).toHaveLength(1);
    const text = await new Promise<string>((resolve) => { const r = new FileReader(); r.onload = () => resolve(String(r.result)); r.readAsText(created[0]); });
    expect(text).toContain('# Order failed at Payment API');
  });
});
