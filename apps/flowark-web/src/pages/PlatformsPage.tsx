import { useState } from 'react';
import { useDeletePlatform, useEnvironments, usePlatforms, useSavePlatform, useSystems, useTools } from '../api/hooks';
import {
  CLOUD_PROVIDERS, DEPLOYMENT_MODELS, PLATFORM_TYPES,
  type AttributeEntry, type CloudProvider, type DeploymentModel, type Dashboard, type Location, type Metadata,
  type PlatformDto, type PlatformRequest, type PlatformType,
} from '../api/types';
import { AttributesEditor, cleanAttributes } from '../components/AttributesEditor';
import { DashboardsEditor, cleanDashboards } from '../components/DashboardsEditor';
import { MetadataEditor } from '../components/MetadataEditor';
import { ErrorAlert, Field, PageHead } from '../components/common';
import { DataTable, type Column } from '../components/DataTable';
import { RowActions } from '../components/ui';
import { StepActions } from '../components/StepActions';
import { useProduct } from '../product';

interface Draft {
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

const blank: Draft = {
  name: '', description: '', deploymentModel: 'cloud', provider: 'azure', type: '', locations: [],
  environmentIds: [], attributes: [], dashboards: [], metadata: {},
};

export function toDraft(p?: PlatformDto): Draft {
  if (!p) return { ...blank };
  return {
    name: p.name, description: p.description ?? '', deploymentModel: p.deploymentModel, provider: p.provider ?? '',
    type: p.type ?? '', locations: p.locations ?? [], environmentIds: p.environmentIds ?? [],
    attributes: p.attributes ?? [], dashboards: p.dashboards ?? [], metadata: p.metadata ?? {},
  };
}

export function toRequest(d: Draft): PlatformRequest {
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

function PlatformForm({ initial, onDone }: { initial?: PlatformDto; onDone: () => void }) {
  const { productId } = useProduct();
  const tools = useTools(productId).data ?? [];
  const environments = useEnvironments(productId).data ?? [];
  const save = useSavePlatform(productId);
  const [d, setD] = useState<Draft>(() => toDraft(initial));
  const [id, setId] = useState(initial?.id);
  const [saved, setSaved] = useState(false);
  const set = (patch: Partial<Draft>) => { setSaved(false); setD((prev) => ({ ...prev, ...patch })); };
  const submit = (close: boolean) =>
    save.mutate({ id, body: toRequest(d) }, { onSuccess: (r) => { setId(r.id); setSaved(true); if (close) onDone(); } });

  const setLocation = (i: number, patch: Partial<Location>) =>
    set({ locations: d.locations.map((l, x) => (x === i ? { ...l, ...patch } : patch.default ? { ...l, default: false } : l)) });

  return (
    <div className="card stack" aria-label={initial ? 'Edit platform' : 'Add platform'}>
      <h2>{initial ? `Edit ${initial.name}` : 'Add platform'}</h2>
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
            {PLATFORM_TYPES.map((m) => <option key={m} value={m}>{m}</option>)}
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

export function PlatformsPage() {
  const { productId } = useProduct();
  const platforms = usePlatforms(productId);
  const environments = useEnvironments(productId);
  const remove = useDeletePlatform(productId);
  const systems = useSystems(productId, {}).data?.content ?? [];
  const [editing, setEditing] = useState<PlatformDto | 'new' | null>(null);
  const envName = (id: number) => environments.data?.find((e) => e.id === id)?.name ?? String(id);
  const envsOf = (p: PlatformDto) => ((p.environmentIds ?? []).length === 0 ? 'all' : p.environmentIds!.map(envName).join(', '));
  const systemsOf = (p: PlatformDto) => systems.filter((x) => x.platformId === p.id).map((x) => x.name).join(', ');
  const columns: Array<Column<PlatformDto>> = [
    { id: 'name', header: 'Name', width: 190, value: (p) => p.name, cell: (p) => <strong>{p.name}</strong> },
    { id: 'model', header: 'Model', width: 120, value: (p) => `${p.deploymentModel}${p.provider ? ` ${p.provider}` : ''}`, cell: (p) => `${p.deploymentModel}${p.provider ? ` · ${p.provider}` : ''}` },
    { id: 'type', header: 'Type', width: 100, value: (p) => p.type ?? '', cell: (p) => p.type ?? '—' },
    {
      id: 'locations', header: 'Locations', width: 170, value: (p) => (p.locations ?? []).map((l) => l.name).join(' '),
      cell: (p) => (p.locations ?? []).map((l) => <span key={l.name} className={`badge${l.default ? ' info' : ''}`} style={{ marginRight: 4 }}>{l.name}{l.default ? ' ★' : ''}</span>),
    },
    { id: 'envs', header: 'Environments', width: 200, value: envsOf, cell: (p) => (envsOf(p) === 'all' ? <span className="muted">all</span> : envsOf(p)) },
    { id: 'systems', header: 'Systems', width: 320, value: systemsOf, cell: (p) => <span className="small">{systemsOf(p) || <span className="muted">none</span>}</span> },
    {
      id: 'actions', header: '', width: 96,
      cell: (p) => <RowActions name={p.name} onEdit={() => setEditing(p)} onRemove={() => { if (window.confirm(`Remove ${p.name}?`)) remove.mutate(p.id); }} />,
    },
  ];

  return (
    <div>
      <PageHead title="Platforms">
        <button className="primary" onClick={() => setEditing('new')}>+ Add platform</button>
      </PageHead>
      <p className="muted">Where systems run. A system is available in the environments of its platform.</p>
      {editing && (
        <PlatformForm key={editing === 'new' ? 'new' : editing.id} initial={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />
      )}
      <ErrorAlert error={remove.error} />
      <div className="card">
        <DataTable
          rows={platforms.data ?? []}
          columns={columns}
          rowKey={(p) => p.id}
          storageKey="platforms"
          placeholder="Search platforms, systems, environments…"
          empty={(platforms.data ?? []).length === 0 ? 'No platforms yet. A platform describes where systems run (a Kubernetes cluster, a VM group, a SaaS product). Add one before adding systems.' : undefined}
        />
      </div>
    </div>
  );
}
