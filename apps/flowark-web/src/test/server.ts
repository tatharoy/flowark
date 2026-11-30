import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { handleApi, resetMock } from '../mock/install';

/** One request the app sent to the fake backend: the method, the path after /api/v1, the query and the JSON body. */
export interface Sent {
  method: string;
  path: string;
  query: Record<string, string>;
  body: Record<string, unknown>;
}

export const sent: Sent[] = [];

/**
 * Integration tests run the real pages against a fake backend that answers from data recorded from the real API (the same
 * answers the mock build gives). Requests are intercepted at the network layer by MSW, so the app's own fetch client,
 * query cache and routing all run as in the browser. `sent` records every call so a test can check what the page asked for.
 */
export const server = setupServer(
  http.all(/\/api\/v1\/.*/, async ({ request }) => {
    const url = new URL(request.url);
    const path = url.pathname.slice(url.pathname.indexOf('/api/v1') + '/api/v1'.length);
    const method = request.method.toUpperCase();
    let body: Record<string, unknown> = {};
    try {
      const text = await request.text();
      body = text ? JSON.parse(text) : {};
    } catch {
      body = {};
    }
    sent.push({ method, path, query: Object.fromEntries(url.searchParams.entries()), body });
    const response = handleApi(method, path, url.searchParams, body);
    const text = await response.text();
    return new HttpResponse(text || null, { status: response.status, headers: { 'Content-Type': 'application/json' } });
  }),
);

/** Call in beforeEach: a fresh copy of the recorded data and an empty call log. */
export function freshBackend() {
  resetMock();
  sent.length = 0;
}
