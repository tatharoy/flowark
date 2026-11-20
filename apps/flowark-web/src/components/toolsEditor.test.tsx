import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import type { DialectInfo } from '../api/types';
import { ENVS } from '../test/helpers';
import { ToolsEditor } from './ToolsEditor';
import {
  PURPOSES, ToolRow, blankRow, defaultTemplate, isGeneratedTemplate, purposeOf, purposesFor,
} from './toolsEditorModel';

const DIALECTS: DialectInfo[] = [
  {
    vendor: 'splunk', label: 'Splunk Enterprise / Splunk Cloud', version: '1.0.0', links: ['log_search'],
    examples: [{
      kind: 'log_search', name: 'log search by correlation id', address: 'https://splunk.example.com',
      query: 'search index="payments" correlationId="corr-abc-123"',
      url: 'https://splunk.example.com/en-US/app/search/search?q=search%20index%3D%22payments%22',
    }],
  },
  {
    vendor: 'datadog', label: 'Datadog (Logs, APM)', version: '1.0.0', links: ['log_search', 'service', 'trace', 'problems'],
    examples: [{
      kind: 'service', name: 'service health page', address: 'https://app.datadoghq.eu',
      url: 'https://app.datadoghq.eu/apm/services/payment-svc',
    }],
  },
];
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const envs = ENVS as any;

const saved = (over: Partial<ToolRow>): ToolRow => ({
  key: 'k1', id: 1, enabled: true, name: 'Splunk', vendor: 'splunk', category: 'logging', links: ['log_search'],
  baseUrl: 'https://splunk.example', mode: 'same', urls: {}, template: '', status: 'Saved', ...over,
});

describe('tool purposes', () => {
  it('shouldOfferExactlyTheSixPurposesTheProductDefines', () => {
    expect(PURPOSES.map((p) => p.label)).toEqual([
      'Log aggregator', 'Monitoring (APM) only', 'APM and traces', 'Traces only', 'Metrics / dashboards', 'Other',
    ]);
  });

  it('shouldAlwaysMapAToolToOneOfThePurposesNeverToACustomOne', () => {
    // an APM entry that also searches logs used to become "Custom: logs"
    expect(PURPOSES.map((p) => p.id)).toContain(purposeOf('apm', ['log_search']).id);
    expect(purposeOf('apm', ['log_search']).id).toBe('apm');
    expect(purposeOf('apm', ['service', 'trace', 'problems', 'log_search']).id).toBe('apm-traces');
    expect(purposeOf('logging', []).id).toBe('logs');
    expect(purposeOf('other', []).id).toBe('other');
  });

  it('shouldOfferEveryPurposeForAVendorWithoutADialectAndOnlySupportedOnesForABuiltInVendor', () => {
    expect(purposesFor('custom', DIALECTS)).toHaveLength(6);
    expect(purposesFor('splunk', DIALECTS).map((p) => p.id)).toEqual(['logs', 'metrics', 'other']);
    expect(purposesFor('datadog', DIALECTS)).toHaveLength(6);
  });

  it('shouldKnowWhichTemplatesItGeneratedSoItNeverOverwritesTheUsersOwn', () => {
    expect(isGeneratedTemplate('')).toBe(true);
    expect(isGeneratedTemplate(defaultTemplate('traces'))).toBe(true);
    expect(isGeneratedTemplate('https://my.tool/find?x={{correlation_id}}')).toBe(false);
  });
});

function Harness({ initial }: { initial: ToolRow[] }) {
  const [rows, setRows] = useState(initial);
  const [selected, setSelected] = useState(0);
  return (
    <ToolsEditor
      rows={rows}
      selected={selected}
      onSelect={setSelected}
      onPatch={(i, p) => setRows(rows.map((r, x) => (x === i ? { ...r, ...p } : r)))}
      onAddRow={() => { setRows([...rows, blankRow(`new-${rows.length}`)]); setSelected(rows.length); }}
      onEdit={(i) => { setSelected(i); setRows(rows.map((r, x) => (x === i ? { ...r, editing: true } : r))); }}
      envs={envs}
      dialects={DIALECTS}
      lead="lead"
    />
  );
}

describe('ToolsEditor', () => {
  it('shouldPickTheToolToConfigureWithARadioButtonInsteadOfACheckboxAndADropdown', async () => {
    render(<Harness initial={[saved({}), saved({ key: 'k2', id: 2, name: 'Datadog', vendor: 'datadog', baseUrl: 'https://dd.example' })]} />);
    expect(screen.queryByLabelText('Tool to configure')).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /Use / })).not.toBeInTheDocument();
    const [splunk, datadog] = screen.getAllByRole('radio', { name: /Configure (Splunk|Datadog)$/ });
    expect(splunk).toBeChecked();
    expect(screen.getByTestId('configured-tool')).toHaveTextContent('Splunk');
    await userEvent.click(datadog);
    expect(datadog).toBeChecked();
    expect(screen.getByTestId('configured-tool')).toHaveTextContent('Datadog');
  });

  it('shouldListTheVendorsInADropdownForANewToolInsteadOfAFreeTextBoxFilteredByItsOwnValue', async () => {
    render(<Harness initial={[]} />);
    await userEvent.click(screen.getByRole('button', { name: /Add another tool/ }));
    const vendor = screen.getByRole('combobox', { name: 'Vendor' });
    expect(within(vendor).getAllByRole('option').map((o) => o.getAttribute('value'))).toEqual(['splunk', 'datadog', 'custom']);
    expect(vendor).toHaveValue('custom');
  });

  it('shouldFillTheNameOfANewToolFromItsVendorAndDropTheCustomTemplate', async () => {
    render(<Harness initial={[]} />);
    await userEvent.click(screen.getByRole('button', { name: /Add another tool/ }));
    expect(screen.getByLabelText('Link template')).toHaveValue(defaultTemplate('logs'));
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Vendor' }), 'splunk');
    expect(screen.getByLabelText('Name of splunk tool')).toHaveValue('Splunk');
    // a built-in vendor already knows its link: the generic template is gone and its example link is shown instead
    expect(screen.queryByLabelText('Link template')).not.toBeInTheDocument();
    expect(screen.getByTestId('dialect-example-url')).toBeInTheDocument();
  });

  it('shouldPrefillTheLinkTemplateOfACustomToolFromItsPurposeAndKeepOneTheUserTyped', async () => {
    render(<Harness initial={[]} />);
    await userEvent.click(screen.getByRole('button', { name: /Add another tool/ }));
    const purpose = screen.getByRole('combobox', { name: 'New tool is for' });
    expect(within(purpose).getAllByRole('option').map((o) => o.textContent)).toEqual(PURPOSES.map((p) => p.label));
    await userEvent.selectOptions(purpose, 'traces');
    expect(screen.getByLabelText('Link template')).toHaveValue(defaultTemplate('traces'));
    expect(screen.getByTestId('template-preview')).toHaveTextContent('https://tool.example.com/traces?q=PAY-20261027-4829');

    fireEvent.change(screen.getByLabelText('Link template'), { target: { value: 'https://mine/{{correlation_id}}' } });
    await userEvent.selectOptions(purpose, 'logs');
    expect(screen.getByLabelText('Link template')).toHaveValue('https://mine/{{correlation_id}}');
  });

  it('shouldNotShowACustomOptionForAToolWhoseLinksDoNotMatchAChoice', () => {
    render(<Harness initial={[saved({ name: 'Datadog', vendor: 'datadog', category: 'apm', links: ['log_search'] })]} />);
    const select = screen.getByRole('combobox', { name: 'Datadog is for' });
    expect(within(select).queryByRole('option', { name: /Custom/ })).not.toBeInTheDocument();
    expect(select).toHaveDisplayValue('Monitoring (APM) only');
  });

  it('shouldKeepASavedToolReadOnlyUntilEditIsPressedThenLetEverythingChangeIncludingTheVendor', async () => {
    render(<Harness initial={[saved({})]} />);
    expect(screen.getByRole('combobox', { name: 'Splunk is for' })).toBeDisabled();
    expect(screen.getByLabelText('Splunk default address')).toHaveAttribute('readonly');
    expect(screen.queryByLabelText(/Name of splunk tool/)).not.toBeInTheDocument();
    expect(screen.getByLabelText('Vendor')).toHaveAttribute('readonly');
    expect(screen.getByRole('radio', { name: /Production and non-production/ })).toBeDisabled();
    expect(screen.getByText(/It is read only/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Edit Splunk' }));
    expect(screen.getByRole('combobox', { name: 'Splunk is for' })).toBeEnabled();
    expect(screen.getByLabelText('Splunk default address')).not.toHaveAttribute('readonly');
    expect(screen.getByLabelText('Name of splunk tool')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Production and non-production/ })).toBeEnabled();
    // the vendor can be changed while editing
    const vendor = screen.getByRole('combobox', { name: 'Vendor' });
    await userEvent.selectOptions(vendor, 'datadog');
    expect(vendor).toHaveValue('datadog');
    expect(screen.queryByRole('button', { name: 'Edit Splunk' })).not.toBeInTheDocument();
  });

  it('shouldShowHowTheBuiltInLinkLooksOnTheEnteredAddressInsteadOfALeaveItEmptySentence', () => {
    render(<Harness initial={[saved({ baseUrl: 'https://splunk.acme.com/' })]} />);
    expect(screen.queryByText(/Leave this empty to use it/)).not.toBeInTheDocument();
    expect(screen.getByTestId('dialect-example-query')).toHaveTextContent('search index="payments" correlationId="corr-abc-123"');
    // the example's own address is swapped for the tool's
    expect(screen.getByTestId('dialect-example-url')).toHaveTextContent(
      'https://splunk.acme.com/en-US/app/search/search?q=search%20index%3D%22payments%22');
    expect(screen.getByText('2. Example link')).toBeInTheDocument();
  });

  it('shouldFollowThePurposeWithTheExamplesOfThePurposesLinkKinds', async () => {
    render(<Harness initial={[saved({ name: 'Datadog', vendor: 'datadog', category: 'apm', links: ['service', 'problems'], baseUrl: 'https://dd.acme.com' })]} />);
    await userEvent.click(screen.getByRole('button', { name: 'Edit Datadog' }));
    // APM: service health has an example, problems does not
    expect(screen.getByTestId('dialect-example-url')).toHaveTextContent('https://dd.acme.com/apm/services/payment-svc');
    // a purpose with no example (or no links at all) leaves the whole section out instead of explaining why
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Datadog is for' }), 'traces');
    expect(screen.queryByText('2. Example link')).not.toBeInTheDocument();
    expect(screen.queryByTestId('dialect-example')).not.toBeInTheDocument();
    expect(screen.getByText('2. How time ranges are passed to this tool')).toBeInTheDocument();
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Datadog is for' }), 'metrics');
    expect(screen.queryByText('2. Example link')).not.toBeInTheDocument();
  });

  it('shouldNumberTheSectionsWithoutAGapWhenAKnownVendorHasNoExample', () => {
    render(<Harness initial={[saved({ name: 'Datadog', vendor: 'datadog', category: 'tracing', links: ['trace'] })]} />);
    expect(screen.queryByTestId('builtin-link')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Link template')).not.toBeInTheDocument();
    expect(screen.getByText('2. How time ranges are passed to this tool')).toBeInTheDocument();
  });

  it('shouldStillAskForATemplateForACustomVendorAndNotShowAnExample', () => {
    render(<Harness initial={[saved({ vendor: 'custom', name: 'Mine', template: 'https://mine/{{correlation_id}}' })]} />);
    expect(screen.queryByTestId('builtin-link')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Link template')).toHaveValue('https://mine/{{correlation_id}}');
    expect(screen.getByText(/is not a built-in vendor/)).toBeInTheDocument();
  });
});
