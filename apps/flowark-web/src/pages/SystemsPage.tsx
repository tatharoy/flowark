import { Fragment, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { SystemIcon } from '../icons';
import { useDeleteSystem, useEnvironments, useEssentialSettings, usePlatforms, useSaveSystem, useSystems, useTools } from '../api/hooks';
import type { AttributeEntry, Dashboard, Metadata, SystemDto, SystemRequest } from '../api/types';
import { AttributesEditor, cleanAttributes } from '../components/AttributesEditor';
import { DashboardsEditor, cleanDashboards } from '../components/DashboardsEditor';
import { MetadataEditor, SYSTEM_METADATA_KEYS } from '../components/MetadataEditor';
import { DiscoverWithAi } from '../components/DiscoverWithAi';
import { Empty, ErrorAlert, Field, PageHead } from '../components/common';
import { StepActions } from '../components/StepActions';
import { useConfirm } from '../components/ConfirmDialog';
import { AddChoice, Ico, RowMenu } from '../components/ui';
import { JsonItemEditor, JsonUploadCard } from '../components/JsonDefinition';
import { useProduct } from '../product';

export const SYSTEM_TYPES = ['application', 'database', 'messaging', 'integration', 'cache', 'gateway', 'external', 'other'];

interface Draft {
  name: string;
  description: string;
  platformId: number | '';
  type: string;
  attributes: AttributeEntry[];
  dashboards: Dashboard[];
  metadata: Metadata;
  /** Environments the system is limited to; empty means the same as its platform. */
  environmentIds: number[];
  /** Tools that never apply to this system. */
  excludedToolIds: number[];
}

export function systemRequest(d: Draft): SystemRequest {
  return {
    name: d.name.trim(),
    ...(d.description.trim() ? { description: d.description.trim() } : {}),
    platformId: Number(d.platformId),
    type: d.type.trim().toLowerCase(),
    attributes: cleanAttributes(d.attributes),
    dashboards: cleanDashboards(d.dashboards),
    metadata: d.metadata,
    ...(d.environmentIds.length ? { environmentIds: d.environmentIds } : {}),
    ...(d.excludedToolIds.length ? { excludedToolIds: d.excludedToolIds } : {}),
  };
}

/** Sets or removes one metadata key, leaving the others (including non-text values) untouched. */
export function withKey(metadata: Metadata, key: string, value: string): Metadata {
  const next = { ...metadata };
  if (value.trim()) next[key] = value;
  else delete next[key];
  return next;
}

function SystemForm({ initial, onDone }: { initial?: SystemDto; onDone: () => void }) {
  const { productId } = useProduct();
  const platforms = usePlatforms(productId).data ?? [];
  const environments = useEnvironments(productId).data ?? [];
  const tools = useTools(productId).data ?? [];
  const save = useSaveSystem(productId);
  const [id, setId] = useState(initial?.id);
  const [saved, setSaved] = useState(false);
  const teams = useEssentialSettings(productId).data?.teams ?? [];
  const [d, setD] = useState<Draft>(() => ({
    name: initial?.name ?? '',
    description: initial?.description ?? '',
    platformId: initial?.platformId ?? '',
    type: initial?.type ?? 'application',
    attributes: initial?.attributes ?? [],
    dashboards: initial?.dashboards ?? [],
    metadata: initial?.metadata ?? {},
    environmentIds: initial?.ownEnvironmentIds ?? [],
    excludedToolIds: initial?.excludedToolIds ?? [],
  }));
  const set = (patch: Partial<Draft>) => { setSaved(false); setD((prev) => ({ ...prev, ...patch })); };
  const submit = (close: boolean) =>
    save.mutate({ id, body: systemRequest(d) }, { onSuccess: (r) => { setId(r.id); setSaved(true); if (close) onDone(); } });
  const platform = platforms.find((p) => p.id === d.platformId);
  const envNames = platform
    ? (platform.environmentIds?.length ? platform.environmentIds : environments.map((e) => e.id))
        .map((id) => environments.find((e) => e.id === id)?.name ?? id).join(', ')
    : '';

  return (
    <div className="card stack" aria-label={initial ? 'Edit system' : 'Add system'}>
      <h2>{initial ? `Edit ${initial.name}` : 'Add system'}</h2>
      <div className="grid">
        <Field label="Name"><input value={d.name} onChange={(e) => set({ name: e.target.value })} placeholder="e.g. refund-svc" /></Field>
        <Field label="Platform">
          <select value={d.platformId} onChange={(e) => set({ platformId: e.target.value ? Number(e.target.value) : '' })}>
            <option value="">— select —</option>
            {platforms.some((p) => p.ownerProductId != null) ? (
              <>
                <optgroup label="Organization">
                  {platforms.filter((p) => p.ownerProductId == null).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
                </optgroup>
                <optgroup label="This product only">
                  {platforms.filter((p) => p.ownerProductId != null).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
                </optgroup>
              </>
            ) : platforms.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select>
        </Field>
        <Field label="Type">
          <input list="system-types" value={d.type} onChange={(e) => set({ type: e.target.value })} />
          <datalist id="system-types">{SYSTEM_TYPES.map((t) => <option key={t} value={t} />)}</datalist>
        </Field>
      </div>
      {platform && <div className="muted small">Available in: {envNames} (from the platform)</div>}
      <div className="grid-2">
        <fieldset className="card soft" style={{ margin: 0 }}>
          <legend className="small"><strong>Deployed in</strong></legend>
          <p className="muted small" style={{ margin: '0 0 6px' }}>
            All means wherever its platform is. Untick it and tick environments only to narrow it, for
            example a new service that is not in production yet.
          </p>
          <div className="row">
            <label className="inline-check">
              <input type="checkbox" checked={d.environmentIds.length === 0} aria-label="Deployed in all"
                onChange={(ev) => { if (ev.target.checked) set({ environmentIds: [] }); }} />
              <strong>All</strong>
            </label>
            {(platform?.environmentIds?.length ? environments.filter((e) => platform.environmentIds!.includes(e.id)) : environments).map((e) => (
              <label key={e.id} className="inline-check">
                <input type="checkbox" checked={d.environmentIds.includes(e.id)} aria-label={`Deployed in ${e.label || e.name}`}
                  onChange={(ev) => set({ environmentIds: ev.target.checked ? [...d.environmentIds, e.id] : d.environmentIds.filter((x) => x !== e.id) })} />
                {e.label || e.name}
              </label>
            ))}
          </div>
        </fieldset>
        <fieldset className="card soft" style={{ margin: 0 }}>
          <legend className="small"><strong>Tools that do not apply</strong></legend>
          <p className="muted small" style={{ margin: '0 0 6px' }}>
            Tick a tool that never applies to this system, for example a log tool for a database. It gets no link from it,
            and dashboards of that tool are left out.
          </p>
          <div className="row">
            {tools.map((t) => (
              <label key={t.id} className="inline-check">
                <input type="checkbox" checked={d.excludedToolIds.includes(t.id)} aria-label={`${t.name} does not apply`}
                  onChange={(ev) => set({ excludedToolIds: ev.target.checked ? [...d.excludedToolIds, t.id] : d.excludedToolIds.filter((x) => x !== t.id) })} />
                {t.name}
              </label>
            ))}
          </div>
        </fieldset>
      </div>
      <div className="grid">
        <Field label="Team (owner)">
          <select value={String(d.metadata.owner ?? '')} onChange={(e) => set({ metadata: withKey(d.metadata, 'owner', e.target.value) })}>
            <option value="">— none —</option>
            {[...new Set([...teams, ...(d.metadata.owner ? [String(d.metadata.owner)] : [])])].map((t) => <option key={t}>{t}</option>)}
          </select>
        </Field>
        <Field label="Framework / technology">
          <input value={String(d.metadata.framework ?? '')} onChange={(e) => set({ metadata: withKey(d.metadata, 'framework', e.target.value) })} placeholder="e.g. Spring Boot 3, PostgreSQL 15" />
        </Field>
        <Field label="Language">
          <input value={String(d.metadata.language ?? '')} onChange={(e) => set({ metadata: withKey(d.metadata, 'language', e.target.value) })} placeholder="e.g. Java" />
        </Field>
      </div>
      <Field label="Description"><input value={d.description} onChange={(e) => set({ description: e.target.value })} /></Field>
      <AttributesEditor value={d.attributes} onChange={(attributes) => set({ attributes })} tools={tools} environments={environments} />
      <DashboardsEditor value={d.dashboards} onChange={(dashboards) => set({ dashboards })} tools={tools} environments={environments} />
      <MetadataEditor value={d.metadata} onChange={(metadata) => set({ metadata })} suggestions={SYSTEM_METADATA_KEYS} />
      <ErrorAlert error={save.error} />
      <StepActions
        onBack={onDone}
        onSave={() => submit(false)}
        onContinue={() => submit(true)}
        saving={save.isPending}
        saved={saved}
        disabled={!d.name.trim() || d.platformId === '' || !d.type.trim()}
      />
    </div>
  );
}

export function SystemsPage() {
  const { productId, product } = useProduct();
  const [q, setQ] = useState('');
  const [platformId, setPlatformId] = useState('');
  const [type, setType] = useState('');
  const [team, setTeam] = useState('');
  const filter = useMemo(
    () => ({ q: q || undefined, platformId: platformId ? Number(platformId) : undefined, type: type || undefined, team: team || undefined }),
    [q, platformId, type, team],
  );
  const systems = useSystems(productId, filter);
  const platforms = usePlatforms(productId);
  const environments = useEnvironments(productId);
  const remove = useDeleteSystem(productId);
  const confirm = useConfirm();
  const [editing, setEditing] = useState<SystemDto | 'new' | null>(null);
  const [jsonOf, setJsonOf] = useState<{ id: number; name: string } | 'upload' | null>(null);
  const tools = useTools(productId).data ?? [];
  const known = useSystems(productId, {}).data?.content ?? [];
  const typeOptions = [...new Set([...SYSTEM_TYPES, ...known.map((k) => k.type)])];
  const teamOptions = [...new Set(known.map((k) => String(k.metadata?.owner ?? '')).filter(Boolean))].sort((a, b) => a.localeCompare(b));
  const [openMeta, setOpenMeta] = useState<number | null>(null);
  const toolNames = (s: SystemDto) => {
    const ids = [...new Set((s.attributes ?? []).map((a) => a.toolId).filter((x): x is number => !!x))];
    return ids.map((id) => tools.find((t) => t.id === id)?.name ?? String(id));
  };
  const envNames = (ids?: number[]) => (ids ?? []).map((id) => environments.data?.find((e) => e.id === id)?.name ?? id).join(', ');

  return (
    <div>
      <PageHead title="Systems">
        <AddChoice onManual={() => { setJsonOf(null); setEditing('new'); }} onJson={() => { setEditing(null); setJsonOf('upload'); }} />
      </PageHead>
      <DiscoverWithAi productId={productId} productName={product.name} only="systems-discovery" collapsed />
      {editing && <SystemForm key={editing === 'new' ? 'new' : editing.id} initial={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />}
      {jsonOf === 'upload' && (
        <JsonUploadCard kind="system" schemaDef="system" scopeNote="All of this product's systems" base={`/products/${productId}/systems`} scope={['product', productId]}
          onDone={() => setJsonOf(null)} />
      )}
      {jsonOf && jsonOf !== 'upload' && (
        <JsonItemEditor key={jsonOf.id} kind="system" schemaDef="system" name={jsonOf.name} id={jsonOf.id} base={`/products/${productId}/systems`} scope={['product', productId]} onDone={() => setJsonOf(null)} />
      )}
      <div className="card">
        <div className="row" style={{ marginBottom: 12 }}>
          <input aria-label="Search systems" placeholder="Search systems…" value={q} onChange={(e) => setQ(e.target.value)} style={{ maxWidth: 280 }} />
          <select aria-label="Filter by platform" value={platformId} onChange={(e) => setPlatformId(e.target.value)} style={{ maxWidth: 240 }}>
            <option value="">All platforms</option>
            {(platforms.data ?? []).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select>
          <select aria-label="Filter by type" value={type} onChange={(e) => setType(e.target.value)} style={{ maxWidth: 180 }}>
            <option value="">All types</option>
            {typeOptions.map((t) => <option key={t} value={t}>{t}</option>)}
          </select>
          <select aria-label="Filter by team" value={team} onChange={(e) => setTeam(e.target.value)} style={{ maxWidth: 180 }}>
            <option value="">All teams</option>
            {[...new Set([...teamOptions, ...(team ? [team] : [])])].map((t) => <option key={t} value={t}>{t}</option>)}
          </select>
          <span className="muted small">{systems.data?.totalElements ?? 0} systems</span>
        </div>
        <ErrorAlert error={remove.error} />
        {(systems.data?.content ?? []).length === 0 ? (
          q || platformId || type || team
            ? <Empty hint="Clear the search or a filter to see more." action={<button onClick={() => { setQ(''); setPlatformId(''); setType(''); setTeam(''); }}>Clear filters</button>}>No systems match.</Empty>
            : <Empty
                hint="A system is a service, database or queue that a workflow passes through. Add one by hand, or load several from JSON."
                action={<button className="primary" onClick={() => { setJsonOf(null); setEditing('new'); }}><Ico name="plus" /> Add system</button>}
              >No systems yet.</Empty>
        ) : (
          <table>
            <thead>
              <tr><th>System</th><th>Type</th><th>Technology</th><th>Platform</th><th>Environments</th><th>Team</th><th>Log tool</th><th>Workflows</th><th>Metadata</th><th /></tr>
            </thead>
            <tbody>
              {systems.data!.content.map((s) => {
                const meta = Object.entries(s.metadata ?? {});
                return (
                  <Fragment key={s.id}>
                    <tr>
                      <td style={{ fontWeight: 600, whiteSpace: 'nowrap' }}><SystemIcon system={s} size={18} />{s.name}</td>
                      <td><span className={`sys-badge ${s.type}`}>{s.type}</span></td>
                      <td className="small">{[s.metadata?.framework, s.metadata?.language].filter(Boolean).map(String).join(', ')}</td>
                      <td className="small">{s.platformName}</td>
                      <td className="small">{envNames(s.environmentIds)}</td>
                      <td className="small">{String(s.metadata?.owner ?? '')}</td>
                      <td className="small">
                        {toolNames(s).join(', ') || <span className="muted">default</span>}
                        {s.metadata?.logIndex ? <span className="mono muted"> {String(s.metadata.logIndex)}</span> : null}
                      </td>
                      <td className="small" data-testid={`workflows-${s.name}`}>
                        {(s.workflows ?? []).length === 0
                          ? <span className="muted">none</span>
                          : (s.workflows ?? []).map((w, i) => <Fragment key={w.id}>{i > 0 && ', '}<Link to="/workflows">{w.name}</Link></Fragment>)}
                      </td>
                      <td className="small">
                        {meta.length === 0 ? <span className="muted">none</span> : (
                          <button className="link-btn" onClick={() => setOpenMeta(openMeta === s.id ? null : s.id)}>{meta.length} {meta.length === 1 ? 'entry' : 'entries'} {openMeta === s.id ? '▾' : '▸'}</button>
                        )}
                      </td>
                      <td style={{ whiteSpace: 'nowrap' }}>
                        <RowMenu name={s.name} items={[
                          { label: 'Edit', icon: 'edit', onClick: () => { setJsonOf(null); setEditing(s); } },
                          { label: 'Edit as JSON', icon: 'code', title: `Edit ${s.name} as JSON`, onClick: () => { setEditing(null); setJsonOf({ id: s.id, name: s.name }); } },
                          { label: 'Delete', icon: 'trash', danger: true, onClick: async () => { if (await confirm({ title: `Delete ${s.name}?`, body: 'The system is removed from the inventory. A system that is in a workflow cannot be deleted.', confirmLabel: 'Delete system', danger: true })) remove.mutate(s.id); } },
                        ]} />
                      </td>
                    </tr>
                    {openMeta === s.id && (
                      <tr><td colSpan={10}><div className="note">{meta.map(([k, v]) => <span key={k} className="chip">{k}: {typeof v === 'string' ? v : JSON.stringify(v)}</span>)}</div></td></tr>
                    )}
                  </Fragment>
                );
              })}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
