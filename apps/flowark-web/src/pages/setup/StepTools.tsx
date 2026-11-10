import { useEffect, useState } from 'react';
import { useDialects, useEnvironments, useSaveTool, useTools, useValidateTool } from '../../api/hooks';
import type { DialectInfo, EnvironmentDto, LinkKind, ToolCategory, ToolDto, ToolSelection } from '../../api/types';
import { ErrorAlert } from '../../components/common';
import { StepActions } from '../../components/StepActions';
import { useProduct } from '../../product';

/** Used only while the vendor list from the dialects is not loaded. */
export const VENDORS = ['splunk', 'datadog', 'elk', 'dynatrace', 'grafana', 'cloudwatch'];

/** What a tool entry is for: its category and the links it produces. A vendor offers a purpose when its dialect has those links. */
export interface Purpose { id: string; label: string; category: ToolCategory; links: LinkKind[] }
export const PURPOSES: Purpose[] = [
  { id: 'logs', label: 'Log aggregator', category: 'logging', links: ['log_search'] },
  { id: 'apm', label: 'Monitoring (APM) only', category: 'apm', links: ['service', 'problems'] },
  { id: 'apm-traces', label: 'APM and traces', category: 'apm', links: ['service', 'trace', 'problems'] },
  { id: 'traces', label: 'Traces only', category: 'tracing', links: ['trace'] },
  { id: 'metrics', label: 'Metrics / dashboards', category: 'metrics', links: [] },
  { id: 'other', label: 'Other', category: 'other', links: [] },
];

/** The purpose a saved tool stands for (its links, or the default of its category when it has none). */
export function purposeOf(category: ToolCategory, links: LinkKind[] = []): Purpose {
  const same = (a: LinkKind[], b: LinkKind[]) => a.length === b.length && a.every((x) => b.includes(x));
  const exact = PURPOSES.find((x) => x.category === category && links.length > 0 && same(x.links, links));
  if (exact) return exact;
  if (links.length > 0) {
    // a combination the choices do not name, for example an APM entry that is also used for logs: keep it as it is
    return { id: 'custom', label: `Custom: ${links.join(', ').replace('log_search', 'logs')}`, category, links };
  }
  return PURPOSES.find((x) => x.category === category && x.id !== 'apm-traces') ?? PURPOSES.find((x) => x.category === category) ?? PURPOSES[0];
}

/** The purposes a vendor can offer: log search always (an unknown vendor opens the tool), the others when its dialect has the links. */
export function purposesFor(vendor: string, dialects: DialectInfo[] | undefined): Purpose[] {
  const known = dialects?.find((d) => d.vendor === vendor || (d.aliases ?? []).includes(vendor));
  return PURPOSES.filter((x) => x.links.length === 0 || x.id === 'logs' || (known && x.links.every((k) => known.links.includes(k))));
}

export const CATEGORY_LABELS: Record<ToolCategory, string> = {
  logging: 'Log aggregator',
  apm: 'Monitoring (APM)',
  metrics: 'Metrics',
  tracing: 'Tracing',
  other: 'Dashboards / Other',
};

const PRESETS: Array<{ name: string; vendor: string; category: ToolCategory }> = [
  { name: 'Splunk', vendor: 'splunk', category: 'logging' },
  { name: 'Datadog', vendor: 'datadog', category: 'apm' },
  { name: 'Grafana', vendor: 'grafana', category: 'other' },
  { name: 'Dynatrace', vendor: 'dynatrace', category: 'apm' },
  { name: 'Kibana (ELK)', vendor: 'elk', category: 'logging' },
  { name: 'AWS CloudWatch', vendor: 'cloudwatch', category: 'logging' },
];

export type AddressMode = 'same' | 'split' | 'per';

export interface ToolRow {
  key: string;
  id?: number;
  enabled: boolean;
  name: string;
  vendor: string;
  category: ToolCategory;
  /** The link kinds the tool produces; empty means the default of its category. */
  links?: LinkKind[];
  baseUrl: string;
  mode: AddressMode;
  /** Address per environment id ('per' mode); for 'split' the keys are 'prod' and 'nonprod'. */
  urls: Record<string, string>;
  template: string;
  status: string;
  /** The tool's metadata, kept so saving a row does not drop keys other parts of Flowark wrote. */
  metadata?: Record<string, unknown> | null;
}

const isProd = (e: EnvironmentDto) => /prod/i.test(e.name) || /prod/i.test(e.label ?? '');

/** Rows for the wizard: the known tools first, then any other registered tool. */
export function buildRows(tools: ToolDto[], envs: EnvironmentDto[] = []): ToolRow[] {
  const used = new Set<number>();
  const rows: ToolRow[] = PRESETS.map((p) => {
    const found = tools.find((t) => t.name.toLowerCase() === p.name.toLowerCase() || t.vendor === p.vendor && !used.has(t.id));
    if (found) used.add(found.id);
    return toRow(p, found, envs);
  });
  tools.filter((t) => !used.has(t.id)).forEach((t) => rows.push(toRow({ name: t.name, vendor: t.vendor, category: t.category }, t, envs)));
  return rows;
}

/** Works out how a saved tool's addresses were entered, so reopening shows the same choice. */
export function modeOf(t: ToolDto | undefined, envs: EnvironmentDto[]): { mode: AddressMode; urls: Record<string, string> } {
  const own = Object.fromEntries((t?.environments ?? []).map((e) => [String(e.environmentId), e.baseUrl]));
  // The choice made on screen is stored with the tool; the addresses alone cannot tell "per environment" from
  // "production and non-production" when a product has only one production and one other environment.
  const chosen = t?.metadata?.addressMode;
  if (chosen === 'per') return { mode: 'per', urls: own };
  if (chosen === 'same') return { mode: 'same', urls: {} };
  const base = t?.baseUrl ?? t?.environments?.[0]?.baseUrl ?? '';
  const effective = (e: EnvironmentDto) => own[String(e.id)] ?? base;
  const differing = envs.filter((e) => own[String(e.id)] !== undefined && own[String(e.id)] !== base);
  if (Object.keys(own).length === 0 || differing.length === 0) return { mode: 'same', urls: {} };
  const prod = envs.filter(isProd);
  const other = envs.filter((e) => !isProd(e));
  const prodSet = new Set(prod.map(effective));
  const otherSet = new Set(other.map(effective));
  if (chosen !== 'split' && Object.keys(own).length === 0) return { mode: 'same', urls: {} };
  if (prod.length > 0 && other.length > 0 && prodSet.size === 1 && otherSet.size === 1) {
    return { mode: 'split', urls: { prod: [...prodSet][0], nonprod: [...otherSet][0] } };
  }
  return { mode: 'per', urls: own };
}

function toRow(p: { name: string; vendor: string; category: ToolCategory }, t: ToolDto | undefined, envs: EnvironmentDto[]): ToolRow {
  const { mode, urls } = modeOf(t, envs);
  return {
    key: t ? `t${t.id}` : `p-${p.vendor}-${p.name}`,
    id: t?.id,
    enabled: !!t,
    name: t?.name ?? p.name,
    vendor: t?.vendor ?? p.vendor,
    category: t?.category ?? p.category,
    links: t?.links ?? [],
    baseUrl: t?.baseUrl ?? t?.environments?.[0]?.baseUrl ?? '',
    mode,
    urls,
    template: t?.searchUrlTemplate ?? '',
    status: t ? 'Saved' : 'Off',
    metadata: t?.metadata ?? null,
  };
}

/** Per-environment addresses a row stands for; empty entries are left out so the default address applies. */
export function environmentUrls(row: ToolRow, envs: EnvironmentDto[]): Array<{ environmentId: number; baseUrl: string }> {
  if (row.mode === 'same') return [];
  const out: Array<{ environmentId: number; baseUrl: string }> = [];
  for (const e of envs) {
    const url = row.mode === 'split' ? (isProd(e) ? row.urls.prod : row.urls.nonprod) : row.urls[String(e.id)];
    if (url && url.trim()) out.push({ environmentId: e.id, baseUrl: url.trim() });
  }
  return out;
}

const TOKENS = ['{{base_url}}', '{{correlation_id}}', '{{identifier_field}}', '{{index}}', '{{filters}}', '{{time_from}}', '{{time_to}}', '{{environment}}', '{{system_name}}'];

/** Sample values used for the live preview of a link template. */
export function previewTemplate(template: string, base: string): string {
  const sample: Record<string, string> = {
    base_url: base, correlation_id: 'PAY-20261027-4829', identifier_field: 'correlationId', index: 'payments',
    filters: 'index=payments ', time_from: '2026-10-27T14:00:00Z', time_to: '2026-10-27T14:30:00Z',
    environment: 'prod', system_name: 'payment-svc',
  };
  return template.replace(/\{\{([a-z_.]+)\}\}/g, (_, k: string) =>
    k === 'base_url' ? base : encodeURIComponent(sample[k] ?? `{{${k}}}`).replace(/%20/g, '+'));
}

/** Step 3: the tool table plus the per-tool configuration card. Saves tools through the tool API. */
export function StepTools({ onSaved, onBack, saving }: {
  /** Called with the saved tools; `advance` is true for Save and continue. */
  onSaved: (selections: ToolSelection[], advance: boolean) => void;
  onBack: () => void;
  saving: boolean;
}) {
  const { productId } = useProduct();
  const tools = useTools(productId);
  const envQuery = useEnvironments(productId);
  const envs = envQuery.data ?? [];
  const saveTool = useSaveTool(productId);
  const validate = useValidateTool(productId);
  const dialects = useDialects();
  const [rows, setRows] = useState<ToolRow[] | null>(null);
  const [selected, setSelected] = useState(0);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const [savedAt, setSavedAt] = useState(0);

  useEffect(() => {
    // Build the rows only from fresh data: right after a save the cache still holds the old tools until the refetch ends,
    // and rows built from it would show the previous addresses and modes.
    if (tools.data && envQuery.data && !tools.isFetching && !envQuery.isFetching && !rows) {
      setRows(buildRows(tools.data, envQuery.data));
    }
  }, [tools.data, envQuery.data, tools.isFetching, envQuery.isFetching, rows]);
  if (!rows) return <div className="empty">Loading…</div>;

  const patch = (i: number, p: Partial<ToolRow>) => { setSavedAt(0); setRows(rows.map((r, x) => (x === i ? { ...r, ...p } : r))); };
  const row = rows[Math.min(selected, rows.length - 1)];
  const idx = rows.indexOf(row);
  const prodEnvs = envs.filter(isProd);
  const otherEnvs = envs.filter((e) => !isProd(e));

  const check = (i: number) =>
    validate.mutate(rows[i].baseUrl, { onSuccess: (r) => patch(i, { status: r.valid ? 'Format OK' : r.message }) });

  const save = async (advance: boolean) => {
    setError(null);
    const enabled = rows.filter((r) => r.enabled);
    if (enabled.length === 0) { setError(new Error('Switch on at least one tool.')); return; }
    const missing = enabled.find((r) => !r.name.trim() || !r.baseUrl.trim());
    if (missing) { setError(new Error(`${missing.name || 'A tool'} needs a name and a default address.`)); return; }
    setBusy(true);
    try {
      const next = [...rows];
      for (const r of enabled) {
        const saved = await saveTool.mutateAsync({
          id: r.id,
          body: {
            name: r.name.trim(), vendor: r.vendor, category: r.category, links: purposeOf(r.category, r.links).links, baseUrl: r.baseUrl.trim(),
            ...(r.template.trim() ? { searchUrlTemplate: r.template.trim() } : {}),
            environments: environmentUrls(r, envs),
            metadata: { ...(r.metadata ?? {}), addressMode: r.mode },
          },
        });
        next[rows.indexOf(r)] = { ...r, id: saved.id, status: 'Saved' };
      }
      setRows(next);
      onSaved(enabled.map((r) => ({ name: r.name.trim(), vendor: r.vendor, baseUrl: r.baseUrl.trim(), category: r.category })), advance);
      setSavedAt(Date.now());
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="stack">
      <div className="card">
        <h2 className="big">Connect your tools</h2>
        <p className="lead">
          Pick the tools your support teams already use and say what each one is for. Flowark only needs addresses: no
          passwords or API keys in Links-Only mode. Environments are optional: if a tool uses one address everywhere,
          there is nothing more to set.
        </p>
        <table>
          <thead><tr><th style={{ width: 36 }} /><th>Tool</th><th>What it is for</th><th>Default address</th><th>Environments</th><th>Status</th></tr></thead>
          <tbody>
            {rows.map((r, i) => (
              <tr key={r.key}>
                <td><input type="checkbox" aria-label={`Use ${r.name}`} checked={r.enabled} onChange={(e) => { patch(i, { enabled: e.target.checked, status: e.target.checked ? 'Not saved' : 'Off' }); setSelected(i); }} /></td>
                <td style={{ fontWeight: 600, whiteSpace: 'nowrap' }}>
                  {r.id ? r.name : <input aria-label={`Name of ${r.vendor} tool`} value={r.name} onChange={(e) => patch(i, { name: e.target.value })} style={{ minWidth: 130 }} />}
                </td>
                <td>
                  <select aria-label={`${r.name} is for`} value={purposeOf(r.category, r.links).id}
                    onChange={(e) => { const x = PURPOSES.find((p) => p.id === e.target.value); if (x) patch(i, { category: x.category, links: x.links, status: 'Not saved' }); }}>
                    {purposeOf(r.category, r.links).id === 'custom' && <option value="custom">{purposeOf(r.category, r.links).label}</option>}
                    {purposesFor(r.vendor, dialects.data).map((x) => <option key={x.id} value={x.id}>{x.label}</option>)}
                  </select>
                </td>
                <td>
                  <div className="row" style={{ flexWrap: 'nowrap' }}>
                    <input className="mono" aria-label={`${r.name} default address`} placeholder="https://…" value={r.baseUrl} onChange={(e) => patch(i, { baseUrl: e.target.value, status: 'Not saved' })} style={{ minWidth: 170 }} />
                    <button className="small" disabled={!r.baseUrl.trim()} onClick={() => check(i)}>Check</button>
                  </div>
                </td>
                <td style={{ whiteSpace: 'nowrap' }}>
                  <button className="link-btn" onClick={() => setSelected(i)}>
                    {r.mode === 'same' ? 'Same address' : r.mode === 'split' ? 'Prod and non-prod' : 'Per environment'} ▸
                  </button>
                </td>
                <td><span className={`badge ${r.status === 'Saved' || r.status === 'Format OK' ? 'ok' : r.status === 'Off' || r.status === 'Not saved' ? '' : 'err'}`}>{r.status}</span></td>
              </tr>
            ))}
          </tbody>
        </table>
        <div style={{ marginTop: 12 }}>
          <button
            className="link-btn"
            onClick={() => { setRows([...rows, { key: `custom-${rows.length}`, enabled: true, name: '', vendor: 'custom', category: 'logging', links: [], baseUrl: '', mode: 'same', urls: {}, template: '', status: 'Not saved' }]); setSelected(rows.length); }}
          >
            + Add another tool (Loki, New Relic, Elastic APM, custom URL)
          </button>
        </div>
      </div>

      <div className="card" aria-label="Configure a tool">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Configure a tool</h2>
          <label className="inline-check">Tool
            <select aria-label="Tool to configure" value={idx} onChange={(e) => setSelected(Number(e.target.value))} style={{ width: 'auto' }}>
              {rows.map((r, i) => <option key={r.key} value={i}>{r.name || '(new tool)'}</option>)}
            </select>
          </label>
        </div>
        <p className="mon-sec-help" style={{ marginTop: 6 }}>Everything below applies to the selected tool only.</p>
        {row.vendor === 'custom' && !row.id && (
          <div className="grid-2" style={{ marginBottom: 12 }}>
            <label className="field">Vendor key<input list="vendors" aria-label="Vendor key" value={row.vendor} onChange={(e) => patch(idx, { vendor: e.target.value.toLowerCase() })} /></label>
          </div>
        )}
        <datalist id="vendors">{(dialects.data?.length ? dialects.data.map((d) => d.vendor) : VENDORS).map((v) => <option key={v} value={v} />)}</datalist>

        <div className="mon-sec" style={{ borderTop: 'none', paddingTop: 0, marginTop: 0 }}>
          <div className="mon-sec-title">1. Where each environment lives <span className="muted" style={{ fontWeight: 400 }}>(optional)</span></div>
          <p className="mon-sec-help">Some enterprises use one address for every environment and tell them apart with a field in the link. Others host production and non-production on different clusters.</p>
          <div className="radio-cards">
            {([
              ['same', 'Same address everywhere', 'Environments are told apart by a field in the link, such as an index or tag.'],
              ['split', 'Production and non-production', 'Production has one address. UAT, DEV and the rest share another.'],
              ['per', 'A separate address per environment', 'Every environment has its own address.'],
            ] as Array<[AddressMode, string, string]>).map(([m, title, help]) => (
              <label key={m} className={`radio-card${row.mode === m ? ' selected' : ''}`}>
                <input type="radio" name="address-mode" checked={row.mode === m} onChange={() => patch(idx, { mode: m, status: 'Not saved' })} />
                <span><strong>{title}</strong><small>{help}</small></span>
              </label>
            ))}
          </div>
          {row.mode === 'same' && <div className="mon-sec-help">Every environment uses {row.baseUrl || 'the default address'}.</div>}
          {row.mode === 'split' && (
            <div className="grid-2">
              <label className="field">Production{prodEnvs.length ? ` (${prodEnvs.map((e) => e.name).join(', ')})` : ' (no environment named prod)'}
                <input aria-label="Production address" className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls.prod ?? ''} onChange={(e) => patch(idx, { urls: { ...row.urls, prod: e.target.value } })} />
              </label>
              <label className="field">Non-production{otherEnvs.length ? ` (${otherEnvs.map((e) => e.name).join(', ')})` : ''}
                <input aria-label="Non-production address" className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls.nonprod ?? ''} onChange={(e) => patch(idx, { urls: { ...row.urls, nonprod: e.target.value } })} />
              </label>
            </div>
          )}
          {row.mode === 'per' && envs.map((e) => (
            <div className="row" key={e.id} style={{ marginBottom: 6 }}>
              <span style={{ width: 110 }}>{e.name}</span>
              <input aria-label={`Address for ${e.name}`} className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls[String(e.id)] ?? ''} onChange={(ev) => patch(idx, { urls: { ...row.urls, [String(e.id)]: ev.target.value } })} />
            </div>
          ))}
          <div className="mon-sec-help" style={{ marginTop: 6 }}>An environment with no address of its own uses the default address.</div>
        </div>

        <div className="mon-sec">
          <div className="mon-sec-title">2. Link template</div>
          <p className="mon-sec-help">The address Flowark builds for each system. Leave it empty to use the built-in template of {row.vendor}; a custom vendor needs one.</p>
          <input aria-label="Link template" className="mono" placeholder="{{base_url}}/search?{{filters}}q={{correlation_id}}" value={row.template} onChange={(e) => patch(idx, { template: e.target.value })} />
          <div style={{ margin: '8px 0' }}>{TOKENS.map((t) => <span className="chip" key={t}>{t}</span>)}</div>
          {row.template.trim() && (
            <>
              <span className="wiz-label">Preview: identifier PAY-20261027-4829, system payment-svc, last 30 min</span>
              <div className="sample" data-testid="template-preview">{previewTemplate(row.template.trim(), row.baseUrl.trim() || 'https://tool.example.com')}</div>
            </>
          )}
        </div>

        <div className="mon-sec">
          <div className="mon-sec-title">3. How time ranges are passed to this tool</div>
          <p className="mon-sec-help">The presets on Investigate (last 15 minutes to custom) are turned into this tool&apos;s own format by Flowark, so each link opens on the right window. This is built in per vendor and cannot be edited yet.</p>
        </div>
        <div style={{ marginTop: 12 }}>
          <button className="small" disabled={!row.baseUrl.trim()} onClick={() => window.open(row.baseUrl.trim(), '_blank', 'noopener')}>Open test link</button>
        </div>
      </div>

      <div className="card soft">
        <div className="lead" style={{ margin: 0 }}>
          Each system picks its tools and sets its own fields, such as its index or app name, on the Systems page. Fields that
          differ by environment are set in the next step.
        </div>
        <ErrorAlert error={error} />
        <StepActions onBack={onBack} onSave={() => save(false)} onContinue={() => save(true)} saving={busy || saving} saved={savedAt > 0 && !error} />
      </div>
    </div>
  );
}
