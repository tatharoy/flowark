import { useState } from 'react';
import {
  CLOUD_PROVIDERS, DEPLOYMENT_MODELS, PLATFORM_TYPE_GROUPS,
  type AttributeEntry, type CloudProvider, type DeploymentModel, type Dashboard, type EnvironmentDto, type Location,
  type Metadata, type PlatformDto, type PlatformRequest, type PlatformType, type ToolDto,
} from '../api/types';
import { AttributesEditor, cleanAttributes } from './AttributesEditor';
import { DashboardsEditor, cleanDashboards } from './DashboardsEditor';
import { MetadataEditor } from './MetadataEditor';
import { ErrorAlert, Field } from './common';
import { StepActions } from './StepActions';

export interface PlatformDraft {
  name: string;
  description: string;
  deploymentModel: DeploymentModel;
  provider: CloudProvider | '';
  type: PlatformType | '';
  locations: Location[];
  environmentIds: number[];
  attributes: AttributeEntry[];
  dashboards: Dashboard[];
  metadata: Metadata;
}

const blank: PlatformDraft = {
  name: '', description: '', deploymentModel: 'cloud', provider: 'azure', type: '', locations: [],
  environmentIds: [], attributes: [], dashboards: [], metadata: {},
};

export function toDraft(p?: PlatformDto): PlatformDraft {
  if (!p) return { ...blank };
  return {
    name: p.name, description: p.description ?? '', deploymentModel: p.deploymentModel, provider: p.provider ?? '',
    type: p.type ?? '', locations: p.locations ?? [], environmentIds: p.environmentIds ?? [],
    attributes: p.attributes ?? [], dashboards: p.dashboards ?? [], metadata: p.metadata ?? {},
  };
}

export function toRequest(d: PlatformDraft): PlatformRequest {
  return {
    name: d.name.trim(),
    ...(d.description.trim() ? { description: d.description.trim() } : {}),
    deploymentModel: d.deploymentModel,
    ...(d.deploymentModel === 'cloud' && d.provider ? { provider: d.provider } : {}),
    ...(d.type ? { type: d.type } : {}),
    locations: d.locations.filter((l) => l.name.trim()),
    environmentIds: d.environmentIds,
    attributes: cleanAttributes(d.attributes),
    dashboards: cleanDashboards(d.dashboards),
    metadata: d.metadata,
  };
}

interface SaveMutation {
  mutate: (v: { id?: number; body: PlatformRequest }, o: { onSuccess: (r: PlatformDto) => void }) => void;
  isPending: boolean;
  error: unknown;
}

/** Full platform editor, shared by the product's private platforms and the organization's platforms. */
export function PlatformForm({ initial, title, tools, environments, save, onDone }: {
  initial?: PlatformDto;
  title?: string;
  tools: ToolDto[];
  environments: EnvironmentDto[];
  save: SaveMutation;
  onDone: () => void;
}) {
  const [d, setD] = useState<PlatformDraft>(() => toDraft(initial));
  const [id, setId] = useState(initial?.id);
  const [saved, setSaved] = useState(false);
  const set = (patch: Partial<PlatformDraft>) => { setSaved(false); setD((prev) => ({ ...prev, ...patch })); };
  const submit = (close: boolean) =>
    save.mutate({ id, body: toRequest(d) }, { onSuccess: (r) => { setId(r.id); setSaved(true); if (close) onDone(); } });

  const setLocation = (i: number, patch: Partial<Location>) =>
    set({ locations: d.locations.map((l, x) => (x === i ? { ...l, ...patch } : patch.default ? { ...l, default: false } : l)) });

  return (
    <div className="card stack" aria-label={initial ? 'Edit platform' : 'Add platform'}>
      <h2>{title ?? (initial ? `Edit ${initial.name}` : 'Add platform')}</h2>
      <div className="grid">
        <Field label="Name"><input value={d.name} onChange={(e) => set({ name: e.target.value })} /></Field>
        <Field label="Deployment model">
          <select value={d.deploymentModel} onChange={(e) => set({ deploymentModel: e.target.value as DeploymentModel })}>
            {DEPLOYMENT_MODELS.map((m) => <option key={m} value={m}>{m}</option>)}
          </select>
        </Field>
        {d.deploymentModel === 'cloud' && (
          <Field label="Provider">
            <select value={d.provider} onChange={(e) => set({ provider: e.target.value as CloudProvider })}>
              {CLOUD_PROVIDERS.map((m) => <option key={m} value={m}>{m}</option>)}
            </select>
          </Field>
        )}
        <Field label="Type">
          <select value={d.type} onChange={(e) => set({ type: e.target.value as PlatformType | '' })}>
            <option value="">—</option>
            {PLATFORM_TYPE_GROUPS.map((g) => (
              <optgroup key={g.group} label={g.group}>
                {g.types.map((t) => <option key={t.value} value={t.value} title={t.examples}>{t.label}</option>)}
              </optgroup>
            ))}
          </select>
        </Field>
      </div>
      <Field label="Description"><input value={d.description} onChange={(e) => set({ description: e.target.value })} /></Field>

      <div className="editor">
        <div className="editor-title">Locations (regions or data centres)</div>
        {d.locations.map((l, i) => (
          <div className="row" key={i} style={{ marginBottom: 6 }}>
            <input aria-label={`Location ${i + 1} name`} placeholder="name, e.g. eastus" value={l.name} onChange={(e) => setLocation(i, { name: e.target.value })} />
            <input aria-label={`Location ${i + 1} label`} placeholder="label" value={l.label ?? ''} onChange={(e) => setLocation(i, { label: e.target.value })} />
            <label className="inline-check">
              <input type="checkbox" aria-label={`Location ${i + 1} default`} checked={!!l.default} onChange={(e) => setLocation(i, { default: e.target.checked })} />
              default
            </label>
            <button className="danger small" aria-label={`Remove location ${i + 1}`} onClick={() => set({ locations: d.locations.filter((_, x) => x !== i) })}>×</button>
          </div>
        ))}
        <button className="small" onClick={() => set({ locations: [...d.locations, { name: '', default: d.locations.length === 0 }] })}>+ Location</button>
      </div>

      <div className="editor">
        <div className="editor-title">Environments (none selected = all)</div>
        <div className="row">
          {environments.map((e) => (
            <label key={e.id} className="inline-check">
              <input
                type="checkbox"
                checked={d.environmentIds.includes(e.id)}
                onChange={(ev) => set({ environmentIds: ev.target.checked ? [...d.environmentIds, e.id] : d.environmentIds.filter((x) => x !== e.id) })}
              />
              {e.name}
            </label>
          ))}
        </div>
      </div>

      <AttributesEditor value={d.attributes} onChange={(attributes) => set({ attributes })} tools={tools} environments={environments} />
      <DashboardsEditor value={d.dashboards} onChange={(dashboards) => set({ dashboards })} tools={tools} environments={environments} />
      <MetadataEditor value={d.metadata} onChange={(metadata) => set({ metadata })} />
      <ErrorAlert error={save.error} />
      <StepActions onBack={onDone} onSave={() => submit(false)} onContinue={() => submit(true)} saving={save.isPending} saved={saved} disabled={!d.name.trim()} />
    </div>
  );
}
