import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { openApp, selectOption, sent, useBackend } from './harness';

const puts = (re: RegExp) => sent.filter((s) => s.method === 'PUT' && re.test(s.path));
const creates = (re: RegExp) => sent.filter((s) => s.method === 'POST' && re.test(s.path));

/** The configuration screens that gained fields: where a system is deployed, tools that do not apply, calls per environment, link options. */
describe('Configure (integration)', () => {
  useBackend();

  it('shouldSaveWhereASystemIsDeployedAndWhichToolsDoNotApplyToIt', async () => {
    await openApp('/systems');
    await userEvent.click(await screen.findByRole('button', { name: 'Manual' }));
    await userEvent.type(await screen.findByPlaceholderText('e.g. refund-svc'), 'ledger-svc');
    await selectOption('Platform', 'AWS EKS cluster');
    expect(screen.getByLabelText('Deployed in Production')).not.toBeChecked();
    await userEvent.click(screen.getByLabelText('Deployed in Production'));
    await userEvent.click(screen.getByLabelText('Splunk does not apply'));
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await waitFor(() => expect(creates(/\/systems$/)).toHaveLength(1));
    const body = creates(/\/systems$/)[0].body as { environmentIds: number[]; excludedToolIds: number[] };
    expect(body.environmentIds).toHaveLength(1);
    expect(body.excludedToolIds).toHaveLength(1);
  });

  it('shouldOnlyOfferTheEnvironmentsOfThePlatformForADeployedInChoice', async () => {
    await openApp('/systems');
    await userEvent.click(await screen.findByRole('button', { name: 'Manual' }));
    // Lambda and MuleSoft run in staging and production only
    await selectOption('Platform', 'AWS Lambda');
    expect(screen.queryByLabelText('Deployed in Development')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Deployed in Production')).toBeInTheDocument();
  });

  it('shouldDrawTheTopologyOfOneEnvironmentWithNotDeployedSystemsDimmed', async () => {
    const view = await openApp('/workflows');
    await userEvent.click(await screen.findByRole('tab', { name: 'Topology' }));
    await selectOption('Workflow', 'Create Payment');
    await waitFor(() => expect(view.container.querySelectorAll('[data-node]').length).toBeGreaterThan(3));
    expect(view.container.querySelector('[data-deployed="false"]')).toBeNull();
    await selectOption('Topology environment', 'Development');
    await waitFor(() => expect(sent.some((s) => /topology$/.test(s.path) && s.query.environmentId === '1')).toBe(true));
    await waitFor(() => expect(view.container.querySelector('[data-deployed="false"]')).not.toBeNull());
    expect(view.container.textContent).toContain('not deployed here');
  });

  it('shouldLimitACallToAnEnvironmentInTheWorkflowEditor', async () => {
    await openApp('/workflows');
    const card = (await screen.findByText('Create Payment')).closest('.wf-card') as HTMLElement;
    await userEvent.click(within(card).getByRole('button', { name: /^Edit$/ }));
    const only = await screen.findByLabelText('Connection 1 only in Production');
    await userEvent.click(only);
    await userEvent.click(screen.getByRole('button', { name: 'Save and continue' }));
    await waitFor(() => expect(puts(/\/workflows\/\d+$/)).toHaveLength(1));
    const connections = (puts(/\/workflows\/\d+$/)[0].body as { connections: Array<{ environmentIds?: number[] }> }).connections;
    expect(connections[0].environmentIds).toEqual([3]);
    expect(connections[1].environmentIds).toBeUndefined();
  });

  it('shouldOfferOnlyTheLinkOptionsTheVendorSupportsAndSaveTheChosenOne', async () => {
    await openApp('/organizations');
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    await screen.findByText('Connect your tools');
    const splunk = await screen.findByLabelText('Splunk is for');
    // Splunk only searches logs; Dynatrace can also show service health and traces
    expect(within(splunk).queryByRole('option', { name: 'APM and traces' })).not.toBeInTheDocument();
    expect(within(splunk).getByRole('option', { name: 'Log aggregator' })).toBeInTheDocument();
    const apm = await screen.findByLabelText('Datadog APM is for');
    expect(within(apm).getByRole('option', { name: 'APM and traces' })).toBeInTheDocument();
    // a saved tool is read only until Edit is pressed on its row
    expect(apm).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Edit Datadog APM' }));
    expect(apm).toBeEnabled();
    await userEvent.selectOptions(apm, within(apm).getByRole('option', { name: 'Monitoring (APM) only' }).getAttribute('value')!);
    // the radio button in front of the row picks the tool that "Save tool" saves
    await userEvent.click(screen.getByRole('radio', { name: 'Configure Datadog APM' }));
    await userEvent.click(screen.getByRole('button', { name: 'Save tool' }));
    await waitFor(() => expect(puts(/\/tools\/\d+$/).length).toBeGreaterThan(0));
    const saved = puts(/\/tools\/\d+$/).map((s) => s.body as { name: string; links?: string[] });
    expect(saved).toHaveLength(1);
    expect(saved[0].name).toBe('Datadog APM');
    expect(saved[0].links).toEqual(['service', 'problems']);
  });

  it('shouldNeverOfferACustomPurposeAndKeepTheLinksOfAToolThatWasNotTouched', async () => {
    await openApp('/organizations');
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    // Datadog is an APM entry that is also used for logs: the select shows one of the six choices, never "Custom: ..."
    const datadog = await screen.findByLabelText('Datadog is for');
    expect(within(datadog).queryByRole('option', { name: /Custom/ })).not.toBeInTheDocument();
    expect(within(datadog).getAllByRole('option').map((o) => o.textContent)).toEqual(
      expect.arrayContaining(['Log aggregator', 'Monitoring (APM) only']));
    // ...and a save that did not touch it must not rewrite its links
    await userEvent.click(screen.getByRole('button', { name: 'Edit Datadog' }));
    await userEvent.click(screen.getByRole('button', { name: 'Save tool' }));
    await waitFor(() => expect(puts(/\/tools\/\d+$/).length).toBeGreaterThan(0));
    const saved = puts(/\/tools\/\d+$/).map((s) => s.body as { name: string; links?: string[] });
    expect(saved.find((t) => t.name === 'Datadog')?.links).toEqual(['log_search']);
  });

  it('shouldListTheVendorsFromTheDialectCatalogInTheToolsStep', async () => {
    await openApp('/organizations');
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tools' }));
    await screen.findByText('Connect your tools');
    await waitFor(() => expect(sent.some((s) => s.method === 'GET' && s.path === '/catalog/dialects')).toBe(true));
  });
});
