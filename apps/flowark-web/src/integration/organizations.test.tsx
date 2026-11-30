import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { openApp, useBackend } from './harness';

/** Organizations: the shared environments and tools of the two recorded demo products, and creating a new product. */
describe('Organizations (integration)', () => {
  useBackend();

  it('shouldShowTheSharedOrganizationWithBothDemoProductsAndTheirMergedEnvironmentsAndTools', async () => {
    await openApp('/organizations');
    const row = await screen.findByRole('row', { name: /Default organization/ });
    expect(within(row).getByRole('cell', { name: '2' })).toBeInTheDocument(); // productCount
    await userEvent.click(within(row).getByRole('button', { name: 'Default organization' }));

    // Environments: dev, staging and production (production is shared by both demo products, so 3, not 4).
    const envTable = await screen.findByRole('table');
    expect(within(envTable).getAllByRole('row')).toHaveLength(4); // header + 3
    expect(within(envTable).getByText('production')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    const toolTable = await screen.findByRole('table');
    expect(within(toolTable).getByText('Datadog')).toBeInTheDocument();
    expect(within(toolTable).getAllByRole('row')).toHaveLength(9); // header + 8 distinct tools
  });

  it('shouldAddAnEnvironmentToTheOrganizationAndSeeItListed', async () => {
    await openApp('/organizations');
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('button', { name: '+ Add environment' }));
    await userEvent.type(screen.getByLabelText('Name'), 'qa');
    expect(screen.queryByRole('button', { name: 'Save and close' })).not.toBeInTheDocument(); // one Save button, not two
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(screen.getByText('qa')).toBeInTheDocument());
    // saving closes the form, so the next environment starts from "+ Add environment"
    expect(screen.queryByLabelText('Environment form')).not.toBeInTheDocument();
  });

  it('shouldCreateAProductFromTheNewProductPageNotFromTheOrganizationScreen', async () => {
    await openApp('/organizations');
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Products' }));
    expect(screen.queryByLabelText('New product name')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: '+ New product' }));
    await userEvent.type(await screen.findByLabelText('Product name'), 'Third Product');
    expect(screen.getByLabelText('Organization')).toHaveDisplayValue('Default organization');
    await userEvent.click(screen.getByRole('button', { name: 'Create and open Setup' }));
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Product' })).toHaveDisplayValue('Third Product'));
  });

  it('shouldShowTheSettingsOfTheProductThatIsChosenAfterSwitching', async () => {
    await openApp('/settings');
    const name = await screen.findByRole('textbox', { name: 'Product name' });
    await waitFor(() => expect(name).toHaveValue('Flowark Demo'));
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Product' }), 'Logistics Platform');
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Product name' })).toHaveValue('Logistics Platform'));
  });
});
