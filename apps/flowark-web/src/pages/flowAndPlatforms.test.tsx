import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, mockApi, renderPage } from '../test/helpers';
import { PlatformsPage } from './PlatformsPage';

describe('PlatformsPage with organization platforms', () => {
  const org = { id: 10, name: 'AKS', deploymentModel: 'cloud', provider: 'azure', environmentIds: [], locations: [], organizationId: 1, productIds: [1], productAttributes: [] };
  const priv = { id: 12, name: 'Stripe', deploymentModel: 'saas', environmentIds: [], locations: [], organizationId: 1, ownerProductId: 1, productIds: [1] };
  const routes = (extra: Parameters<typeof mockApi>[0] = []) =>
    mockApi([
      ...extra,
      ['GET', /\/environments$/, ENVS],
      ['GET', /\/tools$/, TOOLS],
      ['GET', /\/platforms$/, [org, priv]],
      ['GET', /\/scope$/, { productId: 1, organizationId: 1, environments: [], tools: [], platforms: [
        { id: 10, name: 'AKS', used: true, productCount: 1 },
        { id: 13, name: 'GKE', used: false, productCount: 0 },
        { id: 12, name: 'Stripe', used: true, productCount: 1, privateToProduct: true },
      ] }],
      ['GET', /\/systems(\?|$)/, { ...SYSTEMS, content: [] }],
    ]);

  it('shouldShowWhoOwnsEachPlatformAndOnlyEditAndDeleteIcons', async () => {
    routes();
    renderPage(<PlatformsPage />);
    const row = (await screen.findByText('Stripe')).closest('tr')!;
    expect(within(row).getByText('This product only')).toBeInTheDocument();
    expect(within(row).getByRole('button', { name: 'Edit' })).toBeInTheDocument();
    expect(screen.queryByText(/share with/i)).not.toBeInTheDocument();
    expect(PLATFORMS.length).toBeGreaterThan(0);
  });

  it('shouldAskBeforeRemovingAnOrganizationPlatformFromTheProduct', async () => {
    const { calls } = routes([['DELETE', /\/scope\/platforms\/10$/, { productId: 1, organizationId: 1, environments: [], tools: [], platforms: [] }]]);
    renderPage(<PlatformsPage />);
    const row = (await screen.findByText('AKS')).closest('tr')!;
    await userEvent.click(within(row).getByRole('button', { name: 'Remove' }));
    const dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveTextContent('stays in the organization');
    expect(calls.some((c) => c.method === 'DELETE')).toBe(false);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Remove from product' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE' && /scope\/platforms\/10/.test(c.url))).toBe(true));
  });

  it('shouldDeleteAPrivatePlatformAfterConfirmation', async () => {
    const { calls } = routes([['DELETE', /\/platforms\/12$/, undefined]]);
    renderPage(<PlatformsPage />);
    const row = (await screen.findByText('Stripe')).closest('tr')!;
    await userEvent.click(within(row).getByRole('button', { name: 'Remove' }));
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Delete platform' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE' && /\/platforms\/12$/.test(c.url))).toBe(true));
  });

  it('shouldOfferUnusedOrganizationPlatformsAndStartUsingOne', async () => {
    const { calls } = routes([['PUT', /\/scope\/platforms\/13$/, { productId: 1, organizationId: 1, environments: [], tools: [], platforms: [] }]]);
    renderPage(<PlatformsPage />);
    await screen.findByText('AKS');
    await userEvent.click(screen.getByRole('button', { name: 'Use an organization platform' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Use GKE' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && /scope\/platforms\/13/.test(c.url))).toBe(true));
  });
});
