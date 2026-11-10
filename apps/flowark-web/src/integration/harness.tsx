import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterAll, afterEach, beforeAll, beforeEach } from 'vitest';
import { App } from '../App';
import { freshBackend, sent, server } from '../test/server';

/** Boots MSW and gives every test a fresh copy of the recorded backend. Call once at the top of a test file. */
export function useBackend() {
  beforeAll(() => server.listen({ onUnhandledRequest: 'error' }));
  beforeEach(() => {
    freshBackend();
    try { window.localStorage.clear(); } catch { /* not available */ }
  });
  afterEach(() => server.resetHandlers());
  afterAll(() => server.close());
}

/** Renders the whole app at a route, as the browser would. */
export async function openApp(route: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 0 } } });
  const view = render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  // the product picker shows once the products are loaded
  await screen.findByLabelText('Product');
  return view;
}

export const user = () => userEvent.setup();

/** The demo product has Flowark Demo with these environments: 1 dev, 2 staging, 3 production. */
export async function selectOption(label: string, optionText: string) {
  const select = screen.getByLabelText(label) as HTMLSelectElement;
  const option = within(select).getByRole('option', { name: optionText }) as HTMLOptionElement;
  await userEvent.selectOptions(select, option.value);
}

export const posts = (path: RegExp) => sent.filter((s) => s.method === 'POST' && path.test(s.path));
export { sent };
