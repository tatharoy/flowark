import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import type { AttributeEntry, Dashboard, Metadata } from '../api/types';
import { AttributesEditor, cleanAttributes } from './AttributesEditor';
import { DashboardsEditor, cleanDashboards } from './DashboardsEditor';
import { MetadataEditor } from './MetadataEditor';
import { ENVS, TOOLS } from '../test/helpers';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const tools = TOOLS as any;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const envs = ENVS as any;

function AttrHarness({ onChange }: { onChange: (v: AttributeEntry[]) => void }) {
  const [v, setV] = useState<AttributeEntry[]>([]);
  return <AttributesEditor value={v} onChange={(n) => { setV(n); onChange(n); }} tools={tools} environments={envs} />;
}

describe('AttributesEditor', () => {
  it('shouldAddAnEntryWithAnEmptyField', async () => {
    const onChange = vi.fn();
    render(<AttrHarness onChange={onChange} />);
    await userEvent.click(screen.getByText('+ Attribute entry'));
    expect(screen.getByLabelText('Entry 1 field 1 name')).toBeInTheDocument();
    expect(onChange).toHaveBeenLastCalledWith([{ type: null, toolId: null, fields: [{ name: '', value: '' }] }]);
  });

  it('shouldBindToolEnvironmentAndRegion', async () => {
    const onChange = vi.fn();
    render(<AttrHarness onChange={onChange} />);
    await userEvent.click(screen.getByText('+ Attribute entry'));
    await userEvent.selectOptions(screen.getByLabelText('Entry 1 tool'), '1');
    await userEvent.selectOptions(screen.getByLabelText('Entry 1 field 1 environment'), '2');
    await userEvent.type(screen.getByLabelText('Entry 1 field 1 region'), 'eastus');
    await userEvent.type(screen.getByLabelText('Entry 1 field 1 name'), 'kubernetes.cluster');
    await userEvent.type(screen.getByLabelText('Entry 1 field 1 value'), 'aks-prod');
    const last = onChange.mock.calls.at(-1)![0] as AttributeEntry[];
    expect(last[0].toolId).toBe(1);
    expect(last[0].fields![0]).toMatchObject({ environmentId: 2, region: 'eastus', name: 'kubernetes.cluster', value: 'aks-prod' });
  });

  it('shouldRemoveFieldAndEntry', async () => {
    const onChange = vi.fn();
    render(<AttrHarness onChange={onChange} />);
    await userEvent.click(screen.getByText('+ Attribute entry'));
    await userEvent.click(screen.getByLabelText('Remove entry 1 field 1'));
    expect((onChange.mock.calls.at(-1)![0] as AttributeEntry[])[0].fields).toEqual([]);
    await userEvent.click(screen.getByText('Remove entry 1'));
    expect(onChange).toHaveBeenLastCalledWith([]);
  });

  it('shouldCleanEmptyRowsBeforeSending', () => {
    const cleaned = cleanAttributes([
      { type: 'logging', toolId: null, fields: [{ name: ' a ', value: '1', environmentId: 2, region: 'eu' }, { name: '', value: 'x' }] },
      { type: null, toolId: null, fields: [{ name: '', value: '' }] },
      { toolId: 5, fields: [] },
    ]);
    expect(cleaned).toEqual([
      { type: 'logging', fields: [{ name: 'a', value: '1', environmentId: 2, region: 'eu' }] },
      { toolId: 5, fields: [] },
    ]);
  });
});

describe('DashboardsEditor', () => {
  function Harness({ onChange }: { onChange: (v: Dashboard[]) => void }) {
    const [v, setV] = useState<Dashboard[]>([]);
    return <DashboardsEditor value={v} onChange={(n) => { setV(n); onChange(n); }} tools={tools} environments={envs} />;
  }

  it('shouldAddEditAndRemoveADashboard', async () => {
    const onChange = vi.fn();
    render(<Harness onChange={onChange} />);
    await userEvent.click(screen.getByText('+ Dashboard'));
    await userEvent.type(screen.getByLabelText('Dashboard 1 name'), 'AKS');
    await userEvent.type(screen.getByLabelText('Dashboard 1 url'), 'https://d.example/x');
    await userEvent.selectOptions(screen.getByLabelText('Dashboard 1 tool'), '2');
    expect(onChange.mock.calls.at(-1)![0][0]).toMatchObject({ name: 'AKS', url: 'https://d.example/x', toolId: 2 });
    await userEvent.click(screen.getByLabelText('Remove dashboard 1'));
    expect(onChange).toHaveBeenLastCalledWith([]);
  });

  it('shouldDropIncompleteDashboardsWhenCleaning', () => {
    expect(cleanDashboards([{ name: 'a', url: '' }, { name: ' ok ', url: ' https://x ', toolId: 1, region: 'eu' }])).toEqual([
      { name: 'ok', url: 'https://x', toolId: 1, region: 'eu' },
    ]);
  });
});

describe('MetadataEditor', () => {
  function Harness({ initial, onChange }: { initial: Metadata; onChange: (v: Metadata) => void }) {
    const [v, setV] = useState(initial);
    return <MetadataEditor value={v} onChange={(n) => { setV(n); onChange(n); }} />;
  }

  it('shouldKeepNonTextValuesUnlessEdited', async () => {
    const onChange = vi.fn();
    render(<Harness initial={{ owner: 'sre', port: 5432, info: { a: 1 } }} onChange={onChange} />);
    await userEvent.type(screen.getByLabelText('Metadata 1 value'), '!');
    expect(onChange.mock.calls.at(-1)![0]).toEqual({ owner: 'sre!', port: 5432, info: { a: 1 } });
  });

  it('shouldAddAndRemoveKeys', async () => {
    const onChange = vi.fn();
    render(<Harness initial={{}} onChange={onChange} />);
    await userEvent.click(screen.getByText('+ Add'));
    await userEvent.type(screen.getByLabelText('Metadata 1 key'), 'language');
    await userEvent.type(screen.getByLabelText('Metadata 1 value'), 'Java');
    expect(onChange.mock.calls.at(-1)![0]).toEqual({ language: 'Java' });
    await userEvent.click(screen.getByLabelText('Remove Metadata 1'));
    expect(onChange).toHaveBeenLastCalledWith({});
  });
});
