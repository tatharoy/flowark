import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useEnvironments, useUpdateProduct } from '../../api/hooks';
import type { AttributeEntry, AttributeField } from '../../api/types';
import { ErrorAlert } from '../../components/common';
import { StepActions } from '../../components/StepActions';
import { useProduct } from '../../product';
import { LOG_TEMPLATES } from '../../utils/templates';
import { suggestAttributes, type Layer, type Suggestion } from '../../utils/suggest';

const LAYERS: Layer[] = ['product', 'environment', 'platform', 'system', 'workflow'];
const LAYER_TITLES: Record<Layer, string> = {
  product: 'Layer 1: Product-wide fields (the same in every environment)',
  environment: 'Layer 2: Environment-specific fields (values differ by environment)',
  platform: 'Layer 3: Platform fields (set on each platform)',
  system: 'Layer 4: Application fields (set on each system)',
  workflow: 'Layer 5: Workflow fields (set on a workflow)',
};

/** One row of the environment-specific table: a field name with a value for all environments and per environment. */
export interface FieldRow {
  name: string;
  all: string;
  byEnv: Record<string, string>;
}

/** Reads the product layer's unscoped and environment-scoped fields (region-scoped ones are left alone). */
export function rowsFromAttributes(entries: AttributeEntry[] | null | undefined): FieldRow[] {
  const rows = new Map<string, FieldRow>();
  for (const entry of entries ?? []) {
    if (entry.toolId || entry.tool || entry.type) continue;
    for (const f of entry.fields ?? []) {
      if (f.region) continue;
      const row = rows.get(f.name) ?? { name: f.name, all: '', byEnv: {} };
      if (f.environmentId) row.byEnv[String(f.environmentId)] = f.value;
      else row.all = f.value;
      rows.set(f.name, row);
    }
  }
  return [...rows.values()];
}

/**
 * Product attributes after saving the table: fields the table manages are replaced, everything else (tool-bound entries,
 * region-scoped fields) stays as it was.
 */
export function mergeAttributes(existing: AttributeEntry[] | null | undefined, rows: FieldRow[]): AttributeEntry[] {
  const names = new Set(rows.map((r) => r.name.trim()).filter(Boolean));
  const kept: AttributeEntry[] = [];
  for (const entry of existing ?? []) {
    const plain = !entry.toolId && !entry.tool && !entry.type;
    const fields = plain ? (entry.fields ?? []).filter((f) => f.region || !names.has(f.name)) : entry.fields;
    if (plain && (fields ?? []).length === 0) continue;
    kept.push({ ...entry, fields });
  }
  const fields: AttributeField[] = [];
  for (const r of rows) {
    const name = r.name.trim();
    if (!name) continue;
    if (r.all.trim()) fields.push({ name, value: r.all.trim() });
    for (const [env, value] of Object.entries(r.byEnv)) {
      if (value.trim()) fields.push({ name, value: value.trim(), environmentId: Number(env) });
    }
  }
  return fields.length ? [...kept, { fields }] : kept;
}

/** Step 4: teach Flowark the log fields from samples or templates, and set values that differ by environment. */
export function StepAttributes({ onBack, onNext }: { onBack: () => void; onNext: () => void }) {
  const { product, productId } = useProduct();
  const envs = useEnvironments(productId).data ?? [];
  const update = useUpdateProduct(productId);
  const [tab, setTab] = useState<'paste' | 'templates'>('paste');
  const [text, setText] = useState('');
  const [items, setItems] = useState<Suggestion[]>([]);
  const [rows, setRows] = useState<FieldRow[] | null>(null);
  const [saved, setSaved] = useState<string | null>(null);

  useEffect(() => {
    if (!rows) setRows(rowsFromAttributes(product.attributes));
  }, [rows, product.attributes]);

  const current = rows ?? [];
  const analyze = (sample = text) => {
    const found = suggestAttributes(sample);
    setItems(found);
    setSaved(null);
  };
  const setLayer = (name: string, layer: Layer) => setItems(items.map((i) => (i.name === name ? { ...i, layer } : i)));

  /** Detected product- and environment-layer fields flow into the table; the rest is explained by layer. */
  const confirm = () => {
    const next = [...current];
    for (const i of items) {
      if (i.layer !== 'product' && i.layer !== 'environment') continue;
      if (next.some((r) => r.name === i.name)) continue;
      const row: FieldRow = { name: i.name, all: '', byEnv: {} };
      if (i.layer === 'product') row.all = i.value;
      else {
        const match = envs.find((e) => e.name.toLowerCase() === i.value.toLowerCase() || (e.label ?? '').toLowerCase() === i.value.toLowerCase());
        if (match) row.byEnv[String(match.id)] = i.value;
      }
      next.push(row);
    }
    setRows(next);
  };

  const byLayer = useMemo(() => LAYERS.map((l) => [l, items.filter((i) => i.layer === l)] as const).filter(([, list]) => list.length), [items]);
  const patchRow = (i: number, p: Partial<FieldRow>) => setRows(current.map((r, x) => (x === i ? { ...r, ...p } : r)));

  const save = (then?: () => void) =>
    update.mutate({
      name: product.name,
      description: product.description ?? undefined,
      defaultEnvironmentId: product.defaultEnvironmentId,
      defaultToolId: product.defaultToolId,
      investigationModeDefault: product.investigationModeDefault,
      attributes: mergeAttributes(product.attributes, current),
      dashboards: product.dashboards ?? undefined,
      metadata: product.metadata ?? undefined,
    }, { onSuccess: () => { setSaved('Attributes saved.'); then?.(); } });

  return (
    <div className="stack">
      <div className="card">
        <h2 className="big">Teach Flowark how your enterprise logs</h2>
        <p className="lead">
          Set the log fields that belong to the whole product and the ones whose values change by environment. Fields that
          belong to a single application, such as its index or app name, are set per system. Flowark never reads your logs:
          it only analyses the sample you paste here to propose which layer each field belongs to.
        </p>
        <div className="grid-2" style={{ marginBottom: 16 }}>
          <button className={`mode-card${tab === 'paste' ? ' selected' : ''}`} style={{ textAlign: 'left' }} onClick={() => setTab('paste')}>
            <h3>Paste samples</h3><p>Paste 3 to 5 log lines or a search query</p>
          </button>
          <button className={`mode-card${tab === 'templates' ? ' selected' : ''}`} style={{ textAlign: 'left' }} onClick={() => setTab('templates')}>
            <h3>Template library</h3><p>Spring Boot, Log4j, Winston, Kubernetes…</p>
          </button>
        </div>
        {tab === 'templates' && (
          <div className="row" style={{ marginBottom: 12 }}>
            {LOG_TEMPLATES.map((t) => (
              <button key={t.id} title={t.description} onClick={() => { setText(t.sample); setTab('paste'); analyze(t.sample); }}>{t.name}</button>
            ))}
          </div>
        )}
        {tab === 'paste' && (
          <>
            <textarea aria-label="Log sample" value={text} onChange={(e) => setText(e.target.value)} placeholder='index=abc kubernetes.cluster="abcvd" env="prod" correlationId=corr-1' />
            <div style={{ marginTop: 8 }}><button disabled={!text.trim()} onClick={() => analyze()}>Suggest</button></div>
          </>
        )}
      </div>

      {items.length > 0 && (
        <div className="card">
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <div>
              <h2 style={{ margin: 0 }}>Detected schema</h2>
              <div className="muted small">Review the layer for each field. Nothing is saved until you confirm.</div>
            </div>
            <span className="badge ok">{items.length} fields found</span>
          </div>
          {byLayer.map(([layer, list]) => (
            <div key={layer}>
              <div className="layer-title">{LAYER_TITLES[layer]}</div>
              {list.map((i) => (
                <div className="field-row" key={i.name}>
                  <div className="mono">{i.name}</div>
                  <div className="muted">{i.value}</div>
                  <select aria-label={`Layer for ${i.name}`} value={i.layer} onChange={(e) => setLayer(i.name, e.target.value as Layer)}>
                    {LAYERS.map((l) => <option key={l}>{l}</option>)}
                  </select>
                  <span className="muted small">{i.reason}</span>
                </div>
              ))}
            </div>
          ))}
          <div className="note" style={{ marginTop: 12 }}>
            Product and environment fields go into the table below. Platform fields are set on the <Link to="/platforms">Platforms</Link> page,
            application fields on <Link to="/systems">Systems</Link>, workflow fields on <Link to="/workflows">Workflows</Link>.
          </div>
          <div className="actions"><button className="primary" onClick={confirm}>Confirm schema</button></div>
        </div>
      )}

      <div className="card">
        <h2>Environment-specific fields</h2>
        <p className="lead" style={{ marginBottom: 12 }}>
          Values that change from one environment to the next, such as the Kubernetes cluster or namespace. Flowark fills them
          into each link for the environment being investigated. Use <strong>All</strong> for a value that is the same everywhere,
          and leave a cell empty if it does not apply.
        </p>
        <table>
          <thead><tr><th>Field</th><th>All</th>{envs.map((e) => <th key={e.id}>{e.label || e.name}</th>)}<th /></tr></thead>
          <tbody>
            {current.map((r, i) => (
              <tr key={i}>
                <td><input className="mono" aria-label={`Field ${i + 1} name`} value={r.name} onChange={(e) => patchRow(i, { name: e.target.value })} /></td>
                <td><input className="mono" aria-label={`Field ${i + 1} all environments`} value={r.all} onChange={(e) => patchRow(i, { all: e.target.value })} /></td>
                {envs.map((e) => (
                  <td key={e.id}>
                    <input className="mono" aria-label={`Field ${i + 1} ${e.name}`} value={r.byEnv[String(e.id)] ?? ''} onChange={(ev) => patchRow(i, { byEnv: { ...r.byEnv, [String(e.id)]: ev.target.value } })} />
                  </td>
                ))}
                <td><button className="small danger" aria-label={`Remove field ${i + 1}`} onClick={() => setRows(current.filter((_, x) => x !== i))}>×</button></td>
              </tr>
            ))}
          </tbody>
        </table>
        <div style={{ marginTop: 12 }}><button className="small" onClick={() => setRows([...current, { name: '', all: '', byEnv: {} }])}>+ Add environment field</button></div>
        <ErrorAlert error={update.error} />
        {saved && <div className="alert ok">{saved}</div>}
      </div>

      <div className="card soft">
        <strong>Application-level fields live in Systems</strong>
        <div className="muted small" style={{ lineHeight: 1.6 }}>
          Anything that belongs to one application is set on that system, not here: its log index or app name, its logger or
          source name, and an identifier field that differs from the product&apos;s. <Link to="/systems">Open Systems</Link>
        </div>
      </div>
      <StepActions onBack={onBack} onSave={() => save()} onContinue={() => save(onNext)} saving={update.isPending} saved={update.isSuccess} />
    </div>
  );
}
