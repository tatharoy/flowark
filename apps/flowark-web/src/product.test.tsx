import { screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { ProductProvider } from './product';
import { mockApi, renderPage } from './test/helpers';

describe('ProductProvider load errors', () => {
  it('shouldSayTheApiAnsweredWithAnErrorInsteadOfNotReachableAndNameTheStatus', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    mockApi([['GET', /\/products$/, { status: 500, message: 'An unexpected error occurred' }, 500]]);
    renderPage(<ProductProvider><div>app</div></ProductProvider>);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('The API returned an error (500): An unexpected error occurred');
    expect(alert).not.toHaveTextContent('not reachable');
  });

  it('shouldSayNotReachableWhenNothingAnswered', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch'); }));
    renderPage(<ProductProvider><div>app</div></ProductProvider>);
    expect(await screen.findByRole('alert')).toHaveTextContent('The API is not reachable: The API did not answer');
  });
});
