import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { openApp, posts, selectOption, useBackend } from './harness';

/**
 * The six Investigate cases (docs/decisions.md, scenarios LE-02 to LE-07 and LE-47 to LE-58) driven through the whole app
 * against the recorded backend: the form, the request the page sends and what it draws from the answer.
 */
describe('Investigate (integration)', () => {
  useBackend();

  async function fill({ role = 'Correlation id', id = '', workflow = '', system = '', env = 'Production' }: {
    role?: string; id?: string; workflow?: string; system?: string; env?: string;
  }) {
    await selectOption('Identifier type', role);
    if (id) await userEvent.type(screen.getByLabelText('Identifier value'), id);
    if (workflow) await selectOption('Workflow', workflow);
    if (system) await selectOption('System', system);
    await selectOption('Environment', env);
  }

  const investigate = () => userEvent.click(screen.getByRole('button', { name: 'Investigate' }));

  it('shouldShowTopologyWorkflowCardsAndOneRowPerSystemForWorkflowAndIdentifier', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Create Payment' });
    await fill({ id: 'corr-42', workflow: 'Create Payment' });
    await investigate();

    const results = await screen.findByTestId('results');
    // topology of the workflow (nodes for every system) and the workflow-wide cards
    await waitFor(() => expect(within(results).getAllByText('Payment API').length).toBeGreaterThan(0));
    const cards = within(results).getByTestId('workflow-links');
    expect(cards).toHaveTextContent('Trace: the whole transaction');
    expect(cards).toHaveTextContent('Logs: every system of the workflow');
    expect(cards).toHaveTextContent('Problems in APM');
    // one row per system, the typed identifier is in the links
    const table = within(results).getByTestId('systems-table');
    expect(within(table).getByTestId('row-Payment API')).toBeInTheDocument();
    expect(within(table).getByTestId('row-Payments DB')).toBeInTheDocument();
    const logLink = within(within(table).getByTestId('row-Payment API')).getAllByRole('link')[0];
    expect(decodeURIComponent(logLink.getAttribute('href') ?? '')).toContain('corr-42');
    const body = posts(/investigations$/)[0].body;
    expect(body).toMatchObject({ identifier: 'corr-42', identifierRole: 'correlation_id', workflowId: expect.any(Number) });
  });

  it('shouldKeepASystemThatIsNotDeployedAsAWarningRowAndShowItOnRequest', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Create Payment' });
    await fill({ id: 'corr-1', workflow: 'Create Payment', env: 'Development' });
    await investigate();
    const row = await screen.findByTestId('row-Fraud Check Lambda');
    expect(row).toHaveTextContent('Not deployed in Development');
    await userEvent.click(within(row).getByRole('button', { name: 'Show anyway' }));
    await waitFor(() => expect(posts(/investigations$/)).toHaveLength(2));
    expect(posts(/investigations$/)[1].body).toMatchObject({ showUndeployed: true });
    await waitFor(() => expect(within(screen.getByTestId('row-Fraud Check Lambda')).queryByRole('button', { name: 'Show anyway' })).not.toBeInTheDocument());
    expect(screen.getByTestId('row-Fraud Check Lambda')).toHaveTextContent('not deployed here');
  });

  it('shouldAskForAnIdentifierWhereATraceNeedsOneWhenNoneIsChosen', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Create Payment' });
    await fill({ role: 'None', workflow: 'Create Payment' });
    expect(screen.getByLabelText('Identifier value')).toBeDisabled();
    await investigate();
    const results = await screen.findByTestId('results');
    expect(posts(/investigations$/)[0].body).not.toHaveProperty('identifier');
    expect(within(results).getByTestId('workflow-links')).toHaveTextContent(/Needs an identifier|No trace tool/);
    expect(within(results).getByTestId('systems-table')).toBeInTheDocument();
  });

  it('shouldShowLogsHealthAndTraceForOneSystemAndTheWorkflowsItIsIn', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Payment API' });
    await fill({ role: 'None', system: 'Payment API' });
    await investigate();
    const card = await screen.findByTestId('system-card');
    expect(card).toHaveTextContent('Logs');
    expect(card).toHaveTextContent('Health');
    expect(card).toHaveTextContent('Trace');
    expect(card).toHaveTextContent('No identifier: fields and time window only.');
    // the workflows chips re-run the investigation with that workflow
    const chip = await screen.findByRole('button', { name: /Create Payment/ });
    await userEvent.click(chip);
    await waitFor(() => expect(posts(/investigations$/)).toHaveLength(2));
    expect(posts(/investigations$/)[1].body).toMatchObject({ workflowId: expect.any(Number), systemId: expect.any(Number) });
  });

  it('shouldShowWhatASystemReceivesAndSendsInsideAWorkflow', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Payment API' });
    await fill({ role: 'None', workflow: 'Create Payment', system: 'Payment API' });
    await investigate();
    const heading = await screen.findByRole('heading', { name: /what Payment API receives and sends/ });
    const section = heading.closest('.card') as HTMLElement;
    expect(section).toHaveTextContent('Receives');
    expect(section).toHaveTextContent('Sends');
    expect(within(section).getAllByRole('row').length).toBeGreaterThan(2);
  });

  it('shouldSearchEverywhereForAnIdentifierOnlyAndOfferTheWorkflows', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Create Payment' });
    await fill({ id: 'corr-9', env: 'Staging' });
    await investigate();
    expect(await screen.findByTestId('search-logs')).toHaveTextContent('Search in');
    expect(screen.getByTestId('search-trace')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Want links per system?' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /Create Payment/ }));
    await waitFor(() => expect(posts(/investigations$/)).toHaveLength(2));
    expect(posts(/investigations$/)[1].body).toMatchObject({ identifier: 'corr-9', workflowId: expect.any(Number) });
  });

  it('shouldAddTheErrorClauseWhenErrorsOnlyIsSwitchedOn', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Create Payment' });
    await fill({ id: 'corr-1', workflow: 'Create Payment' });
    await investigate();
    await screen.findByTestId('results');
    await userEvent.click(screen.getByLabelText('Errors only'));
    await waitFor(() => expect(posts(/investigations$/)).toHaveLength(2));
    expect(posts(/investigations$/)[1].body).toMatchObject({ errorsOnly: true });
    await waitFor(() => expect(within(screen.getByTestId('systems-table')).getAllByText(/· errors/).length).toBeGreaterThan(0));
  });

  it('shouldRefuseToInvestigateWithoutIdentifierWorkflowOrSystem', async () => {
    await openApp('/investigate?mode=fields');
    await screen.findByRole('option', { name: 'Create Payment' });
    await selectOption('Identifier type', 'None');
    await investigate();
    expect(await screen.findByRole('alert')).toHaveTextContent('identifier, a workflow or a system');
    expect(posts(/investigations$/)).toHaveLength(0);
  });
});
