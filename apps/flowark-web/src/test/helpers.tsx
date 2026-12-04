import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactElement } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import type { ProductDto } from '../api/types';
import { ConfirmProvider } from '../components/ConfirmDialog';
import { ProductTestProvider } from '../product';

export const PRODUCT: ProductDto = {
  id: 1, name: 'Demo', defaultEnvironmentId: 1, defaultToolId: 1, investigationModeDefault: 'links_only', setupCompleted: true,
};

export function renderPage(ui: ReactElement, route = '/', existing?: QueryClient, product: ProductDto = PRODUCT) {
  const client = existing ?? new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 0 } } });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>
        <ProductTestProvider value={{ product, productId: 1, products: [product], select: () => undefined }}>
          <ConfirmProvider>{ui}</ConfirmProvider>
        </ProductTestProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

export interface RecordedCall {
  method: string;
  url: string;
  body?: unknown;
}

type Handler = unknown | ((call: RecordedCall) => unknown);
type Route = [method: string, pattern: RegExp, handler: Handler, status?: number];

/** Replaces fetch with a router over JSON responses and records every call. */
export function mockApi(routes: Route[]) {
  const calls: RecordedCall[] = [];
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const method = (init?.method ?? 'GET').toUpperCase();
    const raw = init?.body as string | undefined;
    let body: unknown = raw;
    try {
      body = raw ? JSON.parse(raw) : undefined;
    } catch {
      /* keep raw text */
    }
    const call = { method, url, body };
    calls.push(call);
    const route = routes.find(([m, re]) => m === method && re.test(url));
    if (!route) {
      return new Response(JSON.stringify({ status: 404, message: `No mock for ${method} ${url}` }), { status: 404 });
    }
    const [, , handler, status = 200] = route;
    const payload = typeof handler === 'function' ? (handler as (c: RecordedCall) => unknown)(call) : handler;
    if (payload === undefined) return new Response(null, { status: 204 });
    if (payload instanceof Response) return payload; // a text or binary file
    return new Response(JSON.stringify(payload), { status, headers: { 'Content-Type': 'application/json' } });
  });
  vi.stubGlobal('fetch', fn);
  return { fn, calls };
}

export const ENVS = [
  { id: 1, name: 'dev', label: 'Development', multiRegion: false },
  { id: 2, name: 'prod', label: 'Production', multiRegion: true },
];

export const TOOLS = [
  { id: 1, name: 'Splunk', vendor: 'splunk', category: 'logging', environments: [{ environmentId: 1, baseUrl: 'https://s.example' }] },
  { id: 2, name: 'Dynatrace', vendor: 'dynatrace', category: 'apm', environments: [] },
];

export const PLATFORMS = [
  {
    id: 10, name: 'AKS', deploymentModel: 'cloud', provider: 'azure', type: 'kubernetes', environmentIds: [],
    locations: [{ name: 'eastus', default: true }, { name: 'westus' }],
  },
  { id: 11, name: 'Salesforce', deploymentModel: 'saas', environmentIds: [1], locations: [] },
];

export const SYSTEMS = {
  content: [
    { id: 100, name: 'payment-svc', type: 'application', platformId: 10, platformName: 'AKS', environmentIds: [1, 2], metadata: { owner: 'Payments', framework: 'Spring Boot' }, workflows: [{ id: 200, name: 'Payment Processing' }, { id: 201, name: 'Refunds' }] },
    { id: 101, name: 'ledger-db', type: 'database', platformId: 10, platformName: 'AKS', environmentIds: [1, 2], workflows: [] },
  ],
  totalElements: 2, totalPages: 1, number: 0, size: 200,
};

export const WORKFLOWS = {
  content: [
    { id: 200, name: 'Payment Processing', entryPoint: { systemId: 100, method: 'POST', endpoint: '/pay' }, entrySystemName: 'payment-svc', favorite: false, tags: ['core'], systemCount: 2, connectionCount: 1 },
  ],
  totalElements: 1, totalPages: 1, number: 0, size: 200,
};

/** Opens a table row's actions menu (Systems, Workflows) and presses one of its actions. */
export async function rowAction(row: HTMLElement, action: string) {
  await userEvent.click(within(row).getByRole('button', { name: /^Actions for / }));
  await userEvent.click(within(row).getByRole('button', { name: action }));
}
