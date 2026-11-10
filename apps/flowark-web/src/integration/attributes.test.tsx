import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { openApp, posts, selectOption, sent, useBackend } from './harness';

/**
 * Attributes & Tools (docs/design/attributes-api.md): what reaches a system, the final query per tool, learning fields from a
 * sample and saving changes, driven through the whole app against the recorded backend.
 */
describe('Attributes & Tools (integration)', () => {
  useBackend();

  async function openQuery(system?: string) {
    await openApp('/attributes');
    await userEvent.click(await screen.findByRole('tab', { name: 'System attributes & query' }));
    await screen.findByRole('option', { name: 'Payment API' });
    await selectOption('Environment', 'Production');
    if (system) await selectOption('System', system);
  }

  it('shouldShowEveryValueThatReachesASystemTheEffectiveFieldsAndTheFinalQueryPerTool', async () => {
    await openQuery('Payment API');
    const rows = await screen.findByTestId('attribute-rows');
    await waitFor(() => expect(within(rows).getAllByRole('row').length).toBeGreaterThan(2));
    expect(rows).toHaveTextContent('system');
    expect(rows).toHaveTextContent('platform');
    expect(screen.getByRole('heading', { name: 'Attributes for Payment API' })).toBeInTheDocument();
    const effective = screen.getByTestId('effective-rows');
    expect(effective).toHaveTextContent('kubernetes.namespace');
    const queries = screen.getByTestId('queries');
    expect(queries).toHaveTextContent('Splunk');
    expect(within(queries).getByTestId('query-log_search')).toHaveTextContent('search');
    expect(sent.some((s) => s.method === 'GET' && /systems\/\d+\/attributes$/.test(s.path))).toBe(true);
  });

  it('shouldFilterTheValuesByLayerAndText', async () => {
    await openQuery('Payment API');
    const rows = await screen.findByTestId('attribute-rows');
    await waitFor(() => expect(within(rows).getAllByRole('row').length).toBeGreaterThan(2));
    const total = within(rows).getAllByRole('row').length;
    await userEvent.click(within(screen.getByRole('group', { name: 'Layers' })).getByRole('button', { name: /^platform/ }));
    expect(within(rows).getAllByRole('row').length).toBeLessThan(total);
    await userEvent.click(screen.getByRole('button', { name: 'All layers' }));
    await userEvent.type(screen.getByLabelText('Search attributes'), 'zzz-no-such-field');
    expect(within(rows).getByText(/No attributes reach this view yet/)).toBeInTheDocument();
  });

  it('shouldShowWhatIsCommonToEverySystemWhenNoSystemIsChosen', async () => {
    await openQuery();
    await screen.findByRole('heading', { name: 'Attributes common to every system' });
    expect(sent.some((s) => s.method === 'GET' && /\/attributes$/.test(s.path) && !/systems/.test(s.path))).toBe(true);
  });

  it('shouldSaveAChangedValueRemoveAFieldAndAddOne', async () => {
    await openQuery('Payment API');
    const rows = await screen.findByTestId('attribute-rows');
    await waitFor(() => expect(within(rows).getAllByRole('row').length).toBeGreaterThan(2));
    // edit the first value saved on the system layer
    const systemRow = within(rows).getAllByRole('row').find((r) => /^system/.test(r.textContent?.trim() ?? '') || /system\s/.test((r as HTMLTableRowElement).cells?.[0]?.textContent ?? ''))!;
    await userEvent.click(within(systemRow).getByRole('button', { name: 'Edit' }));
    const input = within(systemRow).getByLabelText('New value');
    await userEvent.clear(input);
    await userEvent.type(input, 'changed-value');
    await userEvent.click(within(systemRow).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(posts(/attributes\/changes$/)).toHaveLength(1));
    expect(posts(/attributes\/changes$/)[0].body).toMatchObject({ changes: [{ action: 'set', ownerType: 'system', value: 'changed-value' }] });
    // remove one
    await userEvent.click(within(within(await screen.findByTestId('attribute-rows')).getAllByRole('row')[1]).getByRole('button', { name: 'Remove' }));
    await waitFor(() => expect(posts(/attributes\/changes$/)).toHaveLength(2));
    expect(posts(/attributes\/changes$/)[1].body).toMatchObject({ changes: [{ action: 'remove' }] });
    // add one on a layer
    await userEvent.click(screen.getByRole('button', { name: 'Add attribute' }));
    await userEvent.type(screen.getByLabelText('Field name'), 'team');
    await userEvent.type(screen.getByLabelText('Field value'), 'payments');
    await selectOption('Field role', 'Other');
    await userEvent.click(screen.getAllByRole('button', { name: 'Add attribute' }).pop()!);
    await waitFor(() => expect(posts(/attributes\/changes$/)).toHaveLength(3));
    expect(posts(/attributes\/changes$/)[2].body).toMatchObject({ changes: [{ action: 'set', name: 'team', value: 'payments', binding: 'any' }] });
  });

  it('shouldLearnFieldsFromAStarterSampleAndSaveTheConfirmedOnes', async () => {
    await openApp('/attributes');
    await userEvent.click(await screen.findByRole('button', { name: /Template library/ }));
    await userEvent.click(await screen.findByRole('button', { name: 'Spring Boot' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Find the fields' }));
    const table = await screen.findByTestId('learn-rows');
    expect(posts(/attributes\/detect$/)).toHaveLength(1);
    expect(table).toHaveTextContent('correlationId');
    // a field that changes with every request is ignored and never saved
    const ignored = within(table).getAllByRole('row').filter((r) => r.getAttribute('data-status') === 'ignored');
    expect(ignored.length).toBeGreaterThan(0);
    // drop one more field, then save the rest
    const rowsBefore = within(table).getAllByRole('row').filter((r) => ['auto', 'confirm'].includes(r.getAttribute('data-status') ?? ''));
    await userEvent.click(within(rowsBefore[0]).getByRole('button', { name: /Drop/ }));
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(posts(/attributes\/changes$/)).toHaveLength(1));
    const changes = (posts(/attributes\/changes$/)[0].body as { changes: Array<{ action: string; name: string }> }).changes;
    expect(changes.length).toBe(rowsBefore.length - 1);
    expect(changes.every((c) => c.action === 'set')).toBe(true);
    expect(await screen.findByRole('status')).toHaveTextContent('Saved');
  });

  it('shouldAnswerAnEmptySampleWithAMessageAndKeepTheButtonOff', async () => {
    await openApp('/attributes');
    expect(await screen.findByRole('button', { name: 'Find the fields' })).toBeDisabled();
    await userEvent.type(screen.getByLabelText('Sample'), 'a=1');
    expect(screen.getByRole('button', { name: 'Find the fields' })).toBeEnabled();
  });

  it('shouldPullTheStoredValuesIntoTheTableAndGoToTheQueryWithSaveAndViewQuery', async () => {
    await openApp('/attributes');
    await screen.findByRole('option', { name: 'Payment API' });
    await userEvent.click(screen.getByRole('button', { name: /Pull from product/ }));
    expect(screen.getByRole('button', { name: 'Pull from product', hidden: false })).toBeDisabled();
    await selectOption('Environment', 'Production');
    await selectOption('System', 'Payment API');
    await userEvent.click(screen.getByRole('button', { name: 'Pull from product' }));
    const table = await screen.findByTestId('learn-rows');
    await waitFor(() => expect(within(table).getAllByRole('row').length).toBeGreaterThan(1));
    expect(within(table).getAllByRole('row').slice(1).every((r) => r.getAttribute('data-status') === 'saved')).toBe(true);
    await userEvent.click(screen.getByRole('button', { name: 'Add a field' }));
    const rows = within(table).getAllByRole('row');
    const added = rows[rows.length - 1];
    await userEvent.type(within(added).getAllByRole('textbox')[0], 'owner');
    await userEvent.type(within(added).getAllByRole('textbox')[1], 'payments');
    await userEvent.click(screen.getByRole('button', { name: 'Save and view query' }));
    await waitFor(() => expect(posts(/attributes\/changes$/)).toHaveLength(1));
    expect(await screen.findByRole('heading', { name: /Attributes for Payment API/ })).toBeInTheDocument();
  });
});
