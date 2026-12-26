import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { openApp, posts, selectOption, sent, useBackend } from './harness';

/**
 * Attributes & Tools (docs/design/attributes-api.md), one page: the systems, what reaches the system that is open, the final query
 * per tool, learning fields from a sample and saving changes, driven through the whole app against the recorded backend.
 */
describe('Attributes & Tools (integration)', () => {
  useBackend();

  async function openSystem(name: string) {
    await openApp('/attributes');
    const list = await screen.findByTestId('system-list');
    await userEvent.click(await within(list).findByTestId(`row-${name}`));
    await screen.findByRole('heading', { name: new RegExp(`^${name} in `) });
  }

  /** The sample box is folded while the attributes are there; "Learn from a sample log instead" unfolds it. */
  async function unfold() {
    await userEvent.click(await screen.findByRole('button', { name: 'Learn from a sample log instead' }));
    return screen.getByTestId('sample-box');
  }

  it('shouldShowOnePageWithoutTabsWhereTheSystemsAreListedAndTheCommonValuesOpenFirst', async () => {
    await openApp('/attributes');
    expect(screen.queryByRole('tab')).not.toBeInTheDocument();
    await screen.findByRole('heading', { name: 'Attributes common to every system' });
    expect(within(screen.getByTestId('system-list')).getByTestId('row-common')).toBeInTheDocument();
    expect(sent.some((s) => s.method === 'GET' && /\/attributes$/.test(s.path) && !/systems/.test(s.path))).toBe(true);
  });

  it('shouldShowTheAttributesOfTheSystemOpenedTheEveryLayerViewTheEffectiveFieldsAndTheQueryPerTool', async () => {
    await openSystem('Payment API');
    const simple = await screen.findByTestId('attribute-rows');
    await waitFor(() => expect(within(simple).getAllByRole('row').length).toBeGreaterThan(1));
    expect(simple).toHaveTextContent('This system');
    expect(screen.getByTestId('searches')).toHaveTextContent('Splunk');
    // the detailed view keeps every layer, the effective fields and the queries behind More
    const more = screen.getByTestId('more');
    const all = within(more).getByTestId('attribute-rows-detailed');
    await waitFor(() => expect(within(all).getAllByRole('row').length).toBeGreaterThan(2));
    expect(all).toHaveTextContent('platform');
    expect(within(more).getByTestId('effective-rows')).toHaveTextContent('kubernetes.namespace');
    expect(within(within(more).getByTestId('queries')).getByTestId('query-log_search')).toHaveTextContent('search');
    expect(sent.some((s) => s.method === 'GET' && /systems\/\d+\/attributes$/.test(s.path))).toBe(true);
  });

  it('shouldFilterTheEveryLayerViewByLayerAndText', async () => {
    await openSystem('Payment API');
    const more = screen.getByTestId('more');
    const all = await within(more).findByTestId('attribute-rows-detailed');
    await waitFor(() => expect(within(all).getAllByRole('row').length).toBeGreaterThan(2));
    const total = within(all).getAllByRole('row').length;
    await userEvent.click(within(within(more).getByRole('group', { name: 'Layers' })).getByRole('button', { name: /^platform/ }));
    expect(within(all).getAllByRole('row').length).toBeLessThan(total);
    await userEvent.click(within(more).getByRole('button', { name: 'All layers' }));
    await userEvent.type(within(more).getByLabelText('Search attributes'), 'zzz-no-such-field');
    expect(within(all).getByText(/No attributes reach this view yet/)).toBeInTheDocument();
  });

  it('shouldSaveAChangedValueRemoveAFieldAndAddOne', async () => {
    await openSystem('Payment API');
    const rows = await screen.findByTestId('attribute-rows');
    await waitFor(() => expect(within(rows).getAllByRole('row').length).toBeGreaterThan(1));
    // edit the first value of the system
    const systemRow = within(rows).getAllByRole('row').find((r) => /This system/.test(r.textContent ?? ''))!;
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
    await userEvent.click(within(screen.getByTestId('system-detail')).getAllByRole('button', { name: 'Add attribute' })[0]);
    await userEvent.type(screen.getAllByLabelText('Field name')[0], 'team');
    await userEvent.type(screen.getAllByLabelText('Field value')[0], 'payments');
    await selectOption('Field role', 'Other');
    await userEvent.click(screen.getAllByRole('button', { name: 'Add attribute' }).filter((b) => b.classList.contains('primary')).pop()!);
    await waitFor(() => expect(posts(/attributes\/changes$/)).toHaveLength(3));
    expect(posts(/attributes\/changes$/)[2].body).toMatchObject({ changes: [{ action: 'set', name: 'team', value: 'payments', binding: 'any' }] });
  });

  it('shouldLearnFieldsFromAStarterSampleAndSaveTheConfirmedOnes', async () => {
    await openApp('/attributes');
    const box = await unfold();
    await userEvent.click(await within(box).findByRole('button', { name: 'Spring Boot' }));
    await userEvent.click(within(box).getByRole('button', { name: 'Find the fields' }));
    const table = await within(box).findByTestId('learn-rows');
    expect(posts(/attributes\/detect$/)).toHaveLength(1);
    expect(table).toHaveTextContent('correlationId');
    // a field that changes with every request is ignored and never saved
    const ignored = within(table).getAllByRole('row').filter((r) => r.getAttribute('data-status') === 'ignored');
    expect(ignored.length).toBeGreaterThan(0);
    // drop one more field, then save the rest
    const rowsBefore = within(table).getAllByRole('row').filter((r) => ['auto', 'confirm'].includes(r.getAttribute('data-status') ?? ''));
    await userEvent.click(within(rowsBefore[0]).getByRole('button', { name: /Drop/ }));
    await userEvent.click(within(box).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(posts(/attributes\/changes$/)).toHaveLength(1));
    const changes = (posts(/attributes\/changes$/)[0].body as { changes: Array<{ action: string; name: string }> }).changes;
    expect(changes.length).toBe(rowsBefore.length - 1);
    expect(changes.every((c) => c.action === 'set')).toBe(true);
    expect(await within(box).findByRole('status')).toHaveTextContent('Saved');
  });

  it('shouldKeepFindTheFieldsOffForAnEmptySample', async () => {
    await openApp('/attributes');
    const box = await unfold();
    expect(within(box).getByRole('button', { name: 'Find the fields' })).toBeDisabled();
    await userEvent.type(within(box).getByLabelText('Sample'), 'a=1');
    expect(within(box).getByRole('button', { name: 'Find the fields' })).toBeEnabled();
  });

  it('shouldSendTheSystemAndEnvironmentOfTheOpenSystemWithTheSample', async () => {
    await openSystem('Payment API');
    const box = await unfold();
    await userEvent.type(within(box).getByLabelText('Sample'), 'service=payment-api level=INFO');
    await userEvent.click(within(box).getByRole('button', { name: 'Find the fields' }));
    await within(box).findByTestId('learn-rows');
    expect(posts(/attributes\/detect$/)[0].body).toMatchObject({ systemId: expect.any(Number), environmentId: expect.any(Number) });
  });
});
