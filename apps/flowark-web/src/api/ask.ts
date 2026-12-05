import type { AskRequest, StreamEvent } from './askTypes';
import { ApiError } from './client';
import type { ErrorResponse } from './types';

const BASE = '/api/v1';

/** Turns a growing text into server-sent events: returns the complete events and the unfinished rest. */
export function parseSse(buffer: string): { events: StreamEvent[]; rest: string } {
  const events: StreamEvent[] = [];
  const blocks = buffer.replace(/\r\n/g, '\n').split('\n\n');
  const rest = blocks.pop() ?? '';
  for (const block of blocks) {
    const data = block.split('\n').filter((l) => l.startsWith('data:')).map((l) => l.slice(5).trimStart()).join('');
    if (!data) continue;
    try {
      events.push(JSON.parse(data) as StreamEvent);
    } catch {
      /* a broken event is dropped, like the API drops one that breaks the contract */
    }
  }
  return { events, rest };
}

/**
 * Asks in plain words. The answer streams in as server-sent events; `onEvent` gets each one as it arrives. Resolves when the
 * stream ends. `signal` stops reading (Cancel); the caller also tells the API with {@link cancelAsk}.
 */
export async function streamAsk(productId: number, body: AskRequest, onEvent: (event: StreamEvent) => void, signal?: AbortSignal): Promise<void> {
  let response: Response;
  try {
    response = await fetch(`${BASE}/products/${productId}/ask`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      body: JSON.stringify(body),
      signal,
    });
  } catch (cause) {
    if (signal?.aborted) return;
    throw new ApiError(0, `The API did not answer (${cause instanceof Error ? cause.message : 'network error'}). Is it running?`);
  }
  if (!response.ok) {
    let data: Partial<ErrorResponse> | undefined;
    try {
      data = JSON.parse(await response.text()) as Partial<ErrorResponse>;
    } catch {
      data = undefined;
    }
    throw new ApiError(response.status, data?.message ?? `Request failed (${response.status})`, data?.details ?? []);
  }
  if (!response.body) return;
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let lastByteAt = Date.now();
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      lastByteAt = Date.now();
      buffer += decoder.decode(value, { stream: true });
      const parsed = parseSse(buffer);
      buffer = parsed.rest;
      parsed.events.forEach(onEvent);
    }
    parseSse(`${buffer}\n\n`).events.forEach(onEvent);
  } catch (cause) {
    if (signal?.aborted) return;
    throw new ApiError(0, streamFailureMessage(Date.now() - lastByteAt));
  }
}

/** The web server closes an Ask stream that has been silent for two minutes (while a question waits for the user, or a tool is slow). */
export const SILENCE_LIMIT_MS = 120_000;

/** What to tell the user when the stream broke: after about a minute of silence it is the 60 second limit, else a lost connection. */
export function streamFailureMessage(silentMs: number): string {
  return silentMs >= SILENCE_LIMIT_MS - 10_000 ? 'Connection closed. Please start a new question.' : 'The connection was lost. Please start a new question.';
}

export const CLARIFY_TEXT_MAX = 300;

/** Answers the pending question with a button (`optionId`) or with typed text (`optionId` `other` and `text`). */
export async function answerClarification(productId: number, runId: string, optionId: string, text?: string): Promise<void> {
  await fetch(`${BASE}/products/${productId}/ask/${encodeURIComponent(runId)}/clarification`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ version: 'flowark/v1', runId, optionId, ...(text ? { text: text.slice(0, CLARIFY_TEXT_MAX) } : {}) }),
  });
}

export async function cancelAsk(productId: number, runId: string): Promise<void> {
  await fetch(`${BASE}/products/${productId}/ask/${encodeURIComponent(runId)}`, { method: 'DELETE' }).catch(() => undefined);
}
