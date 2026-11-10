import { useEffect, useMemo, useState } from 'react';
import {
  useDetectAttributes, useEnvironments, usePlatforms, useProductAttributes, useSaveAttributeChanges, useSystemAttributes,
  useSystems, useTools, useWorkflows,
} from '../api/hooks';
import type {
  AttributeChange, AttributeRole, AttributeRow, DetectedField, EffectiveRow, SystemAttributeView, ToolQuery,
} from '../api/types';
import { ATTRIBUTE_ROLES, LINK_KIND_LABEL, ROLE_LABEL } from '../api/types';
import { ErrorAlert, Field, PageHead, Tabs } from '../components/common';
import { IconButton } from '../components/ui';
import { useProduct } from '../product';
import { LOG_TEMPLATES } from '../utils/templates';

type Tab = 'learn' | 'query';

interface Filters {
  systemId: string;
  workflowId: string;
  toolId: string;
  environmentId: string;
  region: string;
}

const EMPTY: Filters = { systemId: '', workflowId: '', toolId: '', environmentId: '', region: '' };
const num = (v: string) => (v ? Number(v) : undefined);
const LAYER_DOT: Record<string, string> = {
  tool: 'L-tool', environment: 'L-environment', platform: 'L-platform', product: 'L-product', system: 'L-system', workflow: 'L-workflow',
};

/** The Attributes & Tools screen: learn fields from samples, then see what reaches a system and the final query per tool. */
export function AttributesPage() {
  const [tab, setTab] = useState<Tab>('learn');
  const [filters, setFilters] = useState<Filters>(EMPTY);
  return (
    <div>
      <PageHead title="Attributes & Tools" />
      <p className="muted" style={{ marginTop: -8 }}>
        The fields each tool needs to find a system&apos;s logs, where they are stored, and the query Flowark builds from them.
        Flowark never connects to your tools.
      </p>
      <Tabs<Tab>
        active={tab}
        onChange={setTab}
        tabs={[{ id: 'learn', label: 'Learn from logs' }, { id: 'query', label: 'System attributes & query' }]}
      />
      {tab === 'learn' ? (
        <LearnTab filters={filters} setFilters={setFilters} onViewQuery={() => setTab('query')} />
      ) : (
        <QueryTab filters={filters} setFilters={setFilters} />
      )}
    </div>
  );
}

// ------------------------------------------------------------------------------------------------ shared filters

function FilterBar({ filters, setFilters, required, children }: {
  filters: Filters; setFilters: (f: Filters) => void; required?: boolean; children?: React.ReactNode;
}) {
  const { productId } = useProduct();
  const systems = useSystems(productId).data?.content ?? [];
  const workflows = useWorkflows(productId).data?.content ?? [];
  const tools = useTools(productId).data ?? [];
  const environments = useEnvironments(productId).data ?? [];
  const platforms = usePlatforms(productId).data ?? [];
  const env = environments.find((e) => String(e.id) === filters.environmentId);
  const regions = useMemo(() => {
    const names = new Set<string>();
    platforms.forEach((p) => (p.locations ?? []).forEach((l) => names.add(l.name)));
    return [...names].sort();
  }, [platforms]);
  const set = (patch: Partial<Filters>) => setFilters({ ...filters, ...patch });
  const none = required ? 'choose' : 'any';
  return (
    <div className="card">
      <div className="grid">
        <Field label="System">
          <select value={filters.systemId} onChange={(e) => set({ systemId: e.target.value })}>
            <option value="">{required ? '— choose —' : '— none —'}</option>
            {systems.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
          </select>
        </Field>
        <Field label="Workflow">
          <select value={filters.workflowId} onChange={(e) => set({ workflowId: e.target.value })}>
            <option value="">— none —</option>
            {workflows.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}
          </select>
        </Field>
        <Field label="Tool">
          <select value={filters.toolId} onChange={(e) => set({ toolId: e.target.value })}>
            <option value="">{none === 'choose' ? 'All tools that apply' : '— none —'}</option>
            {tools.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
          </select>
        </Field>
        <Field label="Environment">
          <select value={filters.environmentId} onChange={(e) => set({ environmentId: e.target.value, region: '' })}>
            <option value="">{required ? '— choose —' : '— none —'}</option>
            {environments.map((e) => <option key={e.id} value={e.id}>{e.label || e.name}</option>)}
          </select>
        </Field>
        {env?.multiRegion && (
          <Field label="Region">
            <select value={filters.region} onChange={(e) => set({ region: e.target.value })}>
              <option value="">platform default</option>
              {regions.map((r) => <option key={r} value={r}>{r}</option>)}
            </select>
          </Field>
        )}
        {children}
      </div>
    </div>
  );
}

// ------------------------------------------------------------------------------------------------ tab 2

function QueryTab({ filters, setFilters }: { filters: Filters; setFilters: (f: Filters) => void }) {
  const { productId } = useProduct();
  const [identifierRole, setIdentifierRole] = useState<AttributeRole>('correlation_id');
  const [identifier, setIdentifier] = useState('');
  const [layerFilter, setLayerFilter] = useState('');
  const [search, setSearch] = useState('');
  const save = useSaveAttributeChanges(productId);
  const q = {
    environmentId: num(filters.environmentId), region: filters.region || undefined, toolId: num(filters.toolId),
    workflowId: num(filters.workflowId), identifierRole: identifier ? identifierRole : undefined, identifier: identifier || undefined,
  };
  const withSystem = !!filters.systemId;
  const systemView = useSystemAttributes(productId, { ...q, systemId: num(filters.systemId) });
  const productView = useProductAttributes(productId, { environmentId: q.environmentId, region: q.region, toolId: q.toolId });
  const view = withSystem ? systemView : productView;

  return (
    <div>
      <FilterBar filters={filters} setFilters={setFilters} required>
        <Field label="Search by">
          <span style={{ display: 'flex', gap: 6 }}>
            <select aria-label="Identifier type" value={identifierRole} style={{ width: 140, flex: 'none' }}
              onChange={(e) => setIdentifierRole(e.target.value as AttributeRole)}>
              <option value="correlation_id">Correlation id</option>
              <option value="object_id">Object id</option>
            </select>
            <input aria-label="Identifier value" value={identifier} onChange={(e) => setIdentifier(e.target.value)} placeholder="e.g. corr-abc-123" />
          </span>
        </Field>
      </FilterBar>
      {!filters.environmentId && <div className="empty">Choose an environment and a system to see what reaches it. Without a system you see what is common to every system.</div>}
      <ErrorAlert error={view.error} />
      {view.data && (
        <ViewDetails
          view={view.data}
          filters={filters}
          layerFilter={layerFilter}
          setLayerFilter={setLayerFilter}
          search={search}
          setSearch={setSearch}
          onSave={(changes) => save.mutate({ changes })}
          saving={save.isPending}
          saveError={save.error}
        />
      )}
    </div>
  );
}

function ViewDetails({ view, filters, layerFilter, setLayerFilter, search, setSearch, onSave, saving, saveError }: {
  view: SystemAttributeView;
  filters: Filters;
  layerFilter: string;
  setLayerFilter: (v: string) => void;
  search: string;
  setSearch: (v: string) => void;
  onSave: (changes: AttributeChange[]) => void;
  saving: boolean;
  saveError: unknown;
}) {
  const needle = search.trim().toLowerCase();
  const rows = view.rows.filter((r) => (!layerFilter || r.layer === layerFilter)
    && (!needle || `${r.name} ${r.value} ${r.ownerName}`.toLowerCase().includes(needle)));
  return (
    <>
      <div className="card">
        <h2>{view.systemName ? `Attributes for ${view.systemName}` : 'Attributes common to every system'}</h2>
        <div className="layer-chips" role="group" aria-label="Layers">
          <button className={layerFilter === '' ? 'on' : ''} onClick={() => setLayerFilter('')}>All layers</button>
          {view.layers.map((l) => (
            <button key={l.layer} className={layerFilter === l.layer ? 'on' : ''} onClick={() => setLayerFilter(layerFilter === l.layer ? '' : l.layer)} title={l.ownerName}>
              <span className={`dr-ld ${LAYER_DOT[l.layer]}`} /> {l.layer}<small>{l.ownerName}</small>
            </button>
          ))}
        </div>
        <div className="row" style={{ marginBottom: 8 }}>
          <input aria-label="Search attributes" placeholder="Search field, value or owner" value={search} onChange={(e) => setSearch(e.target.value)} style={{ maxWidth: 320 }} />
          <span className="muted small">{rows.length} of {view.rows.length} values</span>
        </div>
        <ErrorAlert error={saveError} />
        <AttributeTable view={view} rows={rows} onSave={onSave} saving={saving} filters={filters} />
      </div>
      <EffectiveCard rows={view.effective} />
      <QueriesCard queries={view.queries} hidden={view.hiddenTools ?? []} warnings={view.warnings ?? []} />
    </>
  );
}

const bindingText = (r: AttributeRow) => (r.binding === 'tool' ? 'One tool' : r.binding === 'type' ? `Any ${r.type} tool` : 'Any tool');

function AttributeTable({ view, rows, onSave, saving, filters }: {
  view: SystemAttributeView; rows: AttributeRow[]; onSave: (c: AttributeChange[]) => void; saving: boolean; filters: Filters;
}) {
  const [editing, setEditing] = useState<AttributeRow | null>(null);
  const [value, setValue] = useState('');
  const [role, setRole] = useState<AttributeRole | ''>('');
  const [adding, setAdding] = useState(false);
  const [draft, setDraft] = useState({ owner: '', name: '', value: '', role: '' as AttributeRole | '', toolId: '' });
  const tools = useTools(useProduct().productId).data ?? [];
  useEffect(() => { if (view.layers.length && !draft.owner) setDraft((d) => ({ ...d, owner: `${view.layers[view.layers.length - 1].layer}:${view.layers[view.layers.length - 1].ownerId}` })); }, [view.layers, draft.owner]);

  const change = (r: AttributeRow, action: 'set' | 'remove', nextValue?: string, nextRole?: AttributeRole | ''): AttributeChange => ({
    action, ownerType: r.ownerType, ownerId: r.ownerId, binding: r.binding, toolId: r.toolId, type: r.type, name: r.name,
    value: nextValue, role: nextRole || undefined, environmentId: r.environmentId, region: r.region,
  });
  const startEdit = (r: AttributeRow) => { setEditing(r); setValue(r.value); setRole(r.role ?? ''); };

  return (
    <>
      <div className="table-scroll">
        <table className="data-table" data-testid="attribute-rows">
          <thead><tr><th>Saved on</th><th>Field</th><th>Value</th><th>What it means</th><th>Applies to</th><th>Scope</th><th>Status</th><th /></tr></thead>
          <tbody>
            {rows.map((r, i) => {
              const isEditing = editing === r;
              return (
                <tr key={`${r.ownerType}-${r.ownerId}-${r.name}-${r.environmentId}-${r.region}-${r.toolId}-${i}`} className={r.status === 'overridden' || r.status === 'other_environment' ? 'muted' : ''}>
                  <td><span className={`dr-ld ${LAYER_DOT[r.layer]}`} /> {r.layer} <span className="muted small">{r.ownerName}</span></td>
                  <td className="mono">{r.name}</td>
                  <td>{isEditing ? <input aria-label="New value" value={value} onChange={(e) => setValue(e.target.value)} /> : <span className="mono">{r.value}</span>}</td>
                  <td>{isEditing ? (
                    <select aria-label="Role" value={role} onChange={(e) => setRole(e.target.value as AttributeRole)}>
                      <option value="">other</option>
                      {ATTRIBUTE_ROLES.map((x) => <option key={x} value={x}>{ROLE_LABEL[x]}</option>)}
                    </select>
                  ) : (r.role ? <span className="badge info">{ROLE_LABEL[r.role]}</span> : <span className="muted small">other</span>)}</td>
                  <td>{r.binding === 'tool' ? <span className="badge info">{tools.find((t) => t.id === r.toolId)?.name ?? 'One tool'} only</span> : <span className="badge">{bindingText(r)}</span>}</td>
                  <td>{r.environmentId || r.region ? <span className="badge warn">{[r.environmentId ? 'environment' : '', r.region].filter(Boolean).join(' · ')}</span> : <span className="muted small">all envs</span>}</td>
                  <td><span className={`badge${r.status === 'used' ? ' ok' : ''}`}>{r.status.replace('_', ' ')}</span></td>
                  <td>
                    <span className="row-actions">
                      {isEditing ? (
                        <>
                          <IconButton icon="check" label="Save" primary onClick={() => { onSave([change(r, 'set', value, role)]); setEditing(null); }} />
                          <IconButton icon="back" label="Cancel" onClick={() => setEditing(null)} />
                        </>
                      ) : (
                        <>
                          <IconButton icon="edit" label="Edit" title={`Edit ${r.name}`} onClick={() => startEdit(r)} />
                          <IconButton icon="trash" label="Remove" title={`Remove ${r.name}`} danger onClick={() => onSave([change(r, 'remove')])} />
                        </>
                      )}
                    </span>
                  </td>
                </tr>
              );
            })}
            {rows.length === 0 && <tr><td colSpan={8} className="empty">No attributes reach this view yet. Use Learn from logs, or add one.</td></tr>}
          </tbody>
        </table>
      </div>
      {adding ? (
        <div className="grid" style={{ marginTop: 12 }}>
          <Field label="Save on">
            <select aria-label="Save on" value={draft.owner} onChange={(e) => setDraft({ ...draft, owner: e.target.value })}>
              {view.layers.map((l) => <option key={l.layer} value={`${l.layer}:${l.ownerId}`}>{l.layer}: {l.ownerName}</option>)}
            </select>
          </Field>
          <Field label="Field"><input aria-label="Field name" value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} placeholder="e.g. kubernetes.cluster" /></Field>
          <Field label="Value"><input aria-label="Field value" value={draft.value} onChange={(e) => setDraft({ ...draft, value: e.target.value })} /></Field>
          <Field label="What it means">
            <select aria-label="Field role" value={draft.role} onChange={(e) => setDraft({ ...draft, role: e.target.value as AttributeRole })}>
              <option value="">other</option>
              {ATTRIBUTE_ROLES.map((x) => <option key={x} value={x}>{ROLE_LABEL[x]}</option>)}
            </select>
          </Field>
          <Field label="Applies to">
            <select aria-label="Applies to" value={draft.toolId} onChange={(e) => setDraft({ ...draft, toolId: e.target.value })}>
              <option value="">Any tool</option>
              {tools.map((t) => <option key={t.id} value={t.id}>{t.name} only</option>)}
            </select>
          </Field>
          <div className="row" style={{ alignItems: 'flex-end' }}>
            <button className="primary" disabled={saving || !draft.name || !draft.owner} onClick={() => {
              const [ownerType, ownerId] = draft.owner.split(':');
              onSave([{
                action: 'set', ownerType, ownerId: Number(ownerId), binding: draft.toolId ? 'tool' : 'any', toolId: draft.toolId ? Number(draft.toolId) : undefined,
                name: draft.name, value: draft.value, role: draft.role || undefined, environmentId: ownerType === 'environment' ? undefined : undefined,
              }]);
              setAdding(false);
              setDraft({ ...draft, name: '', value: '', role: '' });
            }}>Add attribute</button>
            <button onClick={() => setAdding(false)}>Cancel</button>
          </div>
        </div>
      ) : (
        <div style={{ marginTop: 12 }}><button onClick={() => setAdding(true)} disabled={!filters.environmentId}>Add attribute</button></div>
      )}
    </>
  );
}

function EffectiveCard({ rows }: { rows: EffectiveRow[] }) {
  return (
    <div className="card">
      <h2>Effective fields</h2>
      <p className="muted small" style={{ marginTop: 0 }}>The value that wins for each field. Values from lower layers that it replaced are listed, and whether the field goes into the query.</p>
      <div className="table-scroll">
        <table className="data-table" data-testid="effective-rows">
          <thead><tr><th>Field</th><th>Value</th><th>What it means</th><th>Won by</th><th>Replaced</th><th>In the query</th></tr></thead>
          <tbody>
            {rows.map((r) => (
              <tr key={`${r.name}-${r.value}`}>
                <td className="mono">{r.name}</td>
                <td className="mono">{r.value}</td>
                <td>{r.role ? <span className="badge info">{ROLE_LABEL[r.role]}</span> : <span className="muted small">other</span>}</td>
                <td><span className={`dr-ld ${LAYER_DOT[r.layer]}`} /> {r.layer} <span className="muted small">{r.owner}</span></td>
                <td>{(r.overridden ?? []).length ? <span className="muted small">{r.overridden!.join(', ')}</span> : <span className="muted small">—</span>}</td>
                <td>{r.usedInQuery ? <span className="badge ok">used</span> : <span className="badge">not used</span>}</td>
              </tr>
            ))}
            {rows.length === 0 && <tr><td colSpan={6} className="empty">No fields.</td></tr>}
          </tbody>
        </table>
      </div>
    </div>
  );
}

function QueriesCard({ queries, hidden, warnings }: { queries: ToolQuery[]; hidden: string[]; warnings: string[] }) {
  const copy = (text?: string) => { void navigator.clipboard?.writeText(text ?? '').catch(() => undefined); };
  return (
    <div className="card">
      <h2>Final query per tool</h2>
      {warnings.map((w, i) => <div key={i} className="alert warn small">{w}</div>)}
      <div data-testid="queries">
        {queries.map((q, i) => (
          <div key={i} style={{ marginBottom: 12 }}>
            <div className="row" style={{ marginBottom: 4 }}>
              <strong>{q.toolName}</strong><span className="badge info">{LINK_KIND_LABEL[q.kind]}</span>
              {q.missing && <span className="badge warn">{q.missing.replace(/_/g, ' ')}</span>}
              <span style={{ flex: 1 }} />
              {q.url && <button className="small" onClick={() => copy(q.query ?? q.url)}>Copy</button>}
              {q.url && <a className="small" href={q.url} target="_blank" rel="noreferrer">Open</a>}
            </div>
            {q.missing ? <div className="muted small">{q.detail}</div> : <div className="code" data-testid={`query-${q.kind}`}>{q.query || '(no query text for this link)'}</div>}
          </div>
        ))}
        {queries.length === 0 && <div className="empty">No tool entry applies to this system here.</div>}
      </div>
      {hidden.length > 0 && <p className="muted small" style={{ marginBottom: 0 }}>Not shown for this environment (no address): {hidden.join(', ')}.</p>}
    </div>
  );
}

// ------------------------------------------------------------------------------------------------ tab 1

interface Row extends DetectedField {
  key: number;
  status: 'auto' | 'confirm' | 'ignored' | 'changed' | 'dropped' | 'saved';
  saveName: string;
  saveValue: string;
  owner: string;
  toolId: string;
  envId: string;
}

function LearnTab({ filters, setFilters, onViewQuery }: { filters: Filters; setFilters: (f: Filters) => void; onViewQuery: () => void }) {
  const { productId, product } = useProduct();
  const detect = useDetectAttributes(productId);
  const save = useSaveAttributeChanges(productId);
  const environments = useEnvironments(productId).data ?? [];
  const platforms = usePlatforms(productId).data ?? [];
  const systems = useSystems(productId).data?.content ?? [];
  const workflows = useWorkflows(productId).data?.content ?? [];
  const tools = useTools(productId).data ?? [];
  const [sample, setSample] = useState('');
  const [rows, setRows] = useState<Row[]>([]);
  const [format, setFormat] = useState('');
  const [message, setMessage] = useState<string | null>(null);
  const [source, setSource] = useState<'product' | 'paste' | 'template'>('paste');
  const q = {
    environmentId: num(filters.environmentId), region: filters.region || undefined, toolId: num(filters.toolId),
    workflowId: num(filters.workflowId),
  };
  const pullSystem = useSystemAttributes(productId, { ...q, systemId: num(filters.systemId) });
  const pullProduct = useProductAttributes(productId, { environmentId: q.environmentId, region: q.region, toolId: q.toolId });

  const owners = useMemo(() => [
    { id: `product:${product.id}`, label: `Product: ${product.name}` },
    ...environments.map((e) => ({ id: `environment:${e.id}`, label: `Environment: ${e.label || e.name}` })),
    ...platforms.map((p) => ({ id: `platform:${p.id}`, label: `Platform: ${p.name}` })),
    ...systems.map((s) => ({ id: `system:${s.id}`, label: `System: ${s.name}` })),
    ...workflows.map((w) => ({ id: `workflow:${w.id}`, label: `Workflow: ${w.name}` })),
    ...tools.map((t) => ({ id: `tool:${t.id}`, label: `Tool: ${t.name}` })),
  ], [product, environments, platforms, systems, workflows, tools]);

  const fromDetected = (fields: DetectedField[]): Row[] => fields.map((f, i) => ({
    ...f,
    key: i,
    status: f.confidence,
    saveName: f.name,
    saveValue: f.valueToSave ?? f.value,
    owner: f.targetType && f.targetId ? `${f.targetType}:${f.targetId}` : `product:${product.id}`,
    toolId: f.binding === 'tool' && filters.toolId ? filters.toolId : '',
    envId: f.environmentId ? String(f.environmentId) : '',
  }));

  const runDetect = (text: string) => {
    setMessage(null);
    detect.mutate({
      sample: text, systemId: num(filters.systemId), workflowId: num(filters.workflowId), toolId: num(filters.toolId),
      environmentId: num(filters.environmentId), region: filters.region || undefined,
    }, {
      onSuccess: (r) => { setRows(fromDetected(r.fields)); setFormat(r.format); },
    });
  };

  const pull = (view?: SystemAttributeView) => {
    if (!view) return;
    setFormat('stored');
    setRows(view.rows.filter((r) => r.status !== 'other_environment').map((r, i) => ({
      name: r.name, value: r.value, role: r.role, confidence: 'auto', reason: `Saved on ${r.ownerType} ${r.ownerName}`, key: i,
      status: 'saved', saveName: r.name, saveValue: r.value, owner: `${r.ownerType}:${r.ownerId}`, toolId: r.toolId ? String(r.toolId) : '',
      envId: r.environmentId ? String(r.environmentId) : '', targetType: r.ownerType, targetId: r.ownerId, targetName: r.ownerName,
      binding: r.binding,
    })));
  };

  const patch = (key: number, p: Partial<Row>) => setRows((all) => all.map((r) => {
    if (r.key !== key) return r;
    const edited = p.saveName !== undefined || p.saveValue !== undefined || p.owner !== undefined || p.role !== undefined;
    const status = p.status ?? (edited && r.status !== 'ignored' && r.status !== 'dropped' ? 'changed' : r.status);
    return { ...r, ...p, status };
  }));
  const active = rows.filter((r) => r.status !== 'dropped' && r.status !== 'ignored' && r.status !== 'saved');

  const changes: AttributeChange[] = active.map((r) => {
    const [ownerType, ownerId] = r.owner.split(':');
    return {
      action: 'set', ownerType, ownerId: Number(ownerId), binding: r.toolId ? 'tool' : 'any', toolId: r.toolId ? Number(r.toolId) : undefined,
      name: r.saveName, value: r.saveValue, role: r.role ?? undefined, environmentId: r.envId ? Number(r.envId) : undefined,
    };
  });

  const doSave = (thenView: boolean) => {
    setMessage(null);
    save.mutate({ changes }, {
      onSuccess: (plan) => {
        if (plan.applied) {
          setMessage(`Saved ${plan.items.filter((i) => i.outcome !== 'unchanged').length} field(s).`);
          setRows((all) => all.map((r) => (active.includes(r) ? { ...r, status: 'saved' } : r)));
          if (thenView) onViewQuery();
        } else {
          setMessage(plan.errors.map((e) => `${e.path}: ${e.message}`).join('; '));
        }
      },
    });
  };

  return (
    <div>
      <FilterBar filters={filters} setFilters={setFilters} />
      <div className="card">
        <h2>Where do the fields come from?</h2>
        <div className="src-cards">
          {([['product', 'Pull from product', 'Show what is stored for the chosen system, or common to every system.'],
            ['paste', 'Paste tool samples', 'An app log line, JSON, an access log, a Kubernetes prefix or a search query.'],
            ['template', 'Template library', 'Starter samples for common stacks.']] as const).map(([id, title, text]) => (
            <button key={id} className={`mode-card${source === id ? ' selected' : ''}`} onClick={() => setSource(id)} aria-pressed={source === id}>
              <strong>{title}</strong><div className="muted small">{text}</div>
            </button>
          ))}
        </div>
        {source === 'paste' && (
          <div className="stack">
            <textarea aria-label="Sample" rows={5} value={sample} onChange={(e) => setSample(e.target.value)} placeholder={'level=INFO service=payment-api correlationId=abc-123 kubernetes.cluster=aks-prod-weu'} />
            <div className="row">
              <button className="primary" disabled={!sample.trim() || detect.isPending} onClick={() => runDetect(sample)}>Find the fields</button>
              <label className="btn" style={{ cursor: 'pointer' }}>Upload a file
                <input type="file" accept=".log,.json,.txt" hidden onChange={async (e) => { const f = e.target.files?.[0]; if (f) setSample(await f.text()); }} />
              </label>
            </div>
          </div>
        )}
        {source === 'template' && (
          <div className="row">
            {LOG_TEMPLATES.map((t) => <button key={t.id} className="small" title={t.description} onClick={() => { setSample(t.sample); setSource('paste'); }}>{t.name}</button>)}
          </div>
        )}
        {source === 'product' && (
          <div className="row">
            <button className="primary" disabled={!filters.environmentId} onClick={() => pull(filters.systemId ? pullSystem.data : pullProduct.data)}>Pull from product</button>
            {!filters.environmentId && <span className="muted small">Choose an environment first.</span>}
          </div>
        )}
        <ErrorAlert error={detect.error ?? save.error} />
      </div>

      {rows.length > 0 && (
        <div className="card">
          <h2>Fields <span className="badge">{format}</span></h2>
          {message && <div className="alert ok" role="status">{message}</div>}
          <div className="table-scroll">
            <table className="data-table" data-testid="learn-rows">
              <thead><tr><th>In the sample</th><th>Save as</th><th>Value to save</th><th>What it means</th><th>Saved on</th><th>Applies to</th><th>Status</th><th /></tr></thead>
              <tbody>
                {rows.map((r) => {
                  const dim = r.status === 'dropped' || r.status === 'ignored';
                  return (
                    <tr key={r.key} className={dim ? 'muted' : ''} data-status={r.status}>
                      <td className="mono">{r.name}={r.value}</td>
                      <td><input aria-label={`Save ${r.name} as`} value={r.saveName} disabled={dim} onChange={(e) => patch(r.key, { saveName: e.target.value })} /></td>
                      <td><input aria-label={`Value of ${r.name}`} value={r.saveValue} disabled={dim} onChange={(e) => patch(r.key, { saveValue: e.target.value })} /></td>
                      <td>
                        <select aria-label={`Meaning of ${r.name}`} value={r.role ?? 'other'} disabled={dim} onChange={(e) => patch(r.key, { role: e.target.value as AttributeRole })}>
                          {ATTRIBUTE_ROLES.map((x) => <option key={x} value={x}>{ROLE_LABEL[x]}</option>)}
                        </select>
                      </td>
                      <td>
                        <select aria-label={`Saved on for ${r.name}`} value={r.owner} disabled={dim} onChange={(e) => patch(r.key, { owner: e.target.value })}>
                          {owners.map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
                        </select>
                      </td>
                      <td>
                        <select aria-label={`Applies to for ${r.name}`} value={r.toolId} disabled={dim} onChange={(e) => patch(r.key, { toolId: e.target.value })}>
                          <option value="">Any tool</option>
                          {tools.map((t) => <option key={t.id} value={t.id}>{t.name} only</option>)}
                        </select>
                      </td>
                      <td title={r.reason}><span className={`badge ${r.status === 'saved' ? 'ok' : r.status === 'confirm' ? 'warn' : ''}`}>{r.status}</span>
                        {r.reason && <div className="muted small">{r.reason}</div>}</td>
                      <td><IconButton icon="trash" label="Drop" title={`Drop ${r.name}`} danger onClick={() => patch(r.key, { status: 'dropped' })} /></td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <div className="row" style={{ marginTop: 12 }}>
            <button onClick={() => { setRows([]); setMessage(null); }}>Reset</button>
            <button onClick={() => setRows((all) => [...all, {
              key: all.length + 100, name: '', value: '', confidence: 'confirm', status: 'confirm', saveName: '', saveValue: '', owner: `product:${product.id}`,
              toolId: '', envId: '', role: 'other',
            }])}>Add a field</button>
            <span style={{ flex: 1 }} />
            <button className="primary" disabled={save.isPending || active.length === 0 || active.some((r) => !r.saveName)} onClick={() => doSave(false)}>Save</button>
            <button className="primary" disabled={save.isPending || active.length === 0 || active.some((r) => !r.saveName)} onClick={() => doSave(true)}>Save and view query</button>
          </div>
        </div>
      )}
    </div>
  );
}
