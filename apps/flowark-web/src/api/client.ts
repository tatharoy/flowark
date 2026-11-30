import type { ErrorResponse, FieldErrorDetail } from './types';

/** An API error: the server's error envelope with the HTTP status. */
export class ApiError extends Error {
  readonly status: number;
  readonly details: FieldErrorDetail[];
  /** The server's `X-Request-Id`: the same id is in the backend log line of this call. Absent when the server did not answer. */
  readonly requestId?: string;

  constructor(status: number, message: string, details: FieldErrorDetail[] = [], requestId?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.details = details;
    this.requestId = requestId;
  }
}

/** One console line per failed call (status, path, reason, request id), so what the page saw can be matched with the backend log. */
function logFailure(method: string, path: string, error: ApiError) {
  console.error(`[flowark] ${method} ${path} -> ${error.status || 'no response'}: ${error.message}` +
    `${error.requestId ? ` (request ${error.requestId})` : ''}`, error.details.length ? error.details : '');
}

const BASE = '/api/v1';

type Query = Record<string, string | number | boolean | undefined | null | Array<string | number>>;

export function buildQuery(query?: Query): string {
  if (!query) return '';
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    if (value === undefined || value === null || value === '') continue;
    if (Array.isArray(value)) {
      value.forEach((v) => params.append(key, String(v)));
    } else {
      params.append(key, String(value));
    }
  }
  const text = params.toString();
  return text ? `?${text}` : '';
}

async function request<T>(method: string, path: string, body?: unknown, query?: Query): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`${BASE}${path}${buildQuery(query)}`, {
      method,
      headers: body === undefined ? { Accept: 'application/json' } : { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
    });
  } catch (cause) {
    const failure = new ApiError(0, `The API did not answer (${cause instanceof Error ? cause.message : 'network error'}). Is it running?`);
    logFailure(method, path, failure);
    throw failure;
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  const data = text ? safeParse(text) : undefined;
  if (!response.ok) {
    const error = (data ?? {}) as Partial<ErrorResponse>;
    const failure = new ApiError(response.status, error.message ?? `Request failed (${response.status})`, error.details ?? [],
      response.headers?.get?.('X-Request-Id') ?? undefined);
    logFailure(method, path, failure);
    throw failure;
  }
  return data as T;
}

async function fetchBody(path: string): Promise<Response> {
  const response = await fetch(`${BASE}${path}`);
  if (!response.ok) {
    const data = safeParse(await response.text()) as Partial<ErrorResponse> | undefined;
    throw new ApiError(response.status, data?.message ?? `Request failed (${response.status})`, data?.details ?? []);
  }
  return response;
}

function safeParse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

export const api = {
  get: <T>(path: string, query?: Query) => request<T>('GET', path, undefined, query),
  post: <T>(path: string, body?: unknown, query?: Query) => request<T>('POST', path, body ?? {}, query),
  put: <T>(path: string, body?: unknown, query?: Query) => request<T>('PUT', path, body ?? {}, query),
  patch: <T>(path: string, body?: unknown) => request<T>('PATCH', path, body ?? {}),
  del: <T = void>(path: string) => request<T>('DELETE', path),
  /** A text file (a prompt), not JSON. */
  text: async (path: string) => (await fetchBody(path)).text(),
  /** A binary file (a zip). */
  blob: async (path: string) => (await fetchBody(path)).blob(),
};
