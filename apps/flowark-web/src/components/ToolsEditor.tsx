import type { DialectInfo, EnvironmentDto } from '../api/types';
import {
  AddressMode, TOKENS, ToolRow, VENDORS, isProd, previewTemplate, purposeOf, purposesFor,
} from './toolsEditorModel';

/**
 * The tool table ("Connect your tools") and the "Configure a tool" card: purpose, address mode (same / split /
 * per-environment), link template with a live preview. Shared by the Setup wizard's Tools step and the
 * Organization's Tools tab; the caller owns the rows, saving and deleting.
 */
export function ToolsEditor({
  rows, selected, onSelect, onPatch, onAddRow, onDelete, envs, dialects, onCheck, lead, scopeNote,
}: {
  rows: ToolRow[];
  selected: number;
  onSelect: (i: number) => void;
  onPatch: (i: number, patch: Partial<ToolRow>) => void;
  onAddRow: () => void;
  /** When given, a delete icon appears per saved row (the organization's own Tools tab, not the Setup wizard). */
  onDelete?: (i: number) => void;
  envs: EnvironmentDto[];
  dialects: DialectInfo[] | undefined;
  /** When given, a "Check" button next to the default address calls back with the row index. */
  onCheck?: (i: number) => void;
  lead: string;
  /** Short note shown under the table, e.g. how many products use this tool. */
  scopeNote?: string;
}) {
  const row = rows[Math.min(selected, rows.length - 1)];
  const idx = rows.indexOf(row);
  const prodEnvs = envs.filter(isProd);
  const otherEnvs = envs.filter((e) => !isProd(e));
  const vendorKnown = dialects?.find((d) => d.vendor === row.vendor || (d.aliases ?? []).includes(row.vendor));

  return (
    <>
      <div className="card">
        <h2 className="big">Connect your tools</h2>
        <p className="lead">{lead}</p>
        <table>
          <thead><tr><th style={{ width: 36 }} /><th>Tool</th><th>What it is for</th><th>Default address</th><th>Environments</th><th>Status</th><th /></tr></thead>
          <tbody>
            {rows.map((r, i) => (
              <tr key={r.key}>
                <td><input type="checkbox" aria-label={`Use ${r.name}`} checked={r.enabled} onChange={(e) => { onPatch(i, { enabled: e.target.checked, status: e.target.checked ? 'Not saved' : 'Off' }); onSelect(i); }} /></td>
                <td style={{ fontWeight: 600, whiteSpace: 'nowrap' }}>
                  {r.id ? r.name : <input aria-label={`Name of ${r.vendor} tool`} value={r.name} onChange={(e) => onPatch(i, { name: e.target.value })} style={{ minWidth: 130 }} />}
                </td>
                <td>
                  <select aria-label={`${r.name} is for`} value={purposeOf(r.category, r.links).id}
                    onChange={(e) => { const x = purposesFor(r.vendor, dialects).find((p) => p.id === e.target.value) ?? purposeOf(r.category, r.links); onPatch(i, { category: x.category, links: x.links, status: 'Not saved' }); }}>
                    {purposeOf(r.category, r.links).id === 'custom' && <option value="custom">{purposeOf(r.category, r.links).label}</option>}
                    {purposesFor(r.vendor, dialects).map((x) => <option key={x.id} value={x.id}>{x.label}</option>)}
                  </select>
                </td>
                <td>
                  <div className="row" style={{ flexWrap: 'nowrap' }}>
                    <input className="mono" aria-label={`${r.name} default address`} placeholder="https://…" value={r.baseUrl} onChange={(e) => onPatch(i, { baseUrl: e.target.value, status: 'Not saved' })} style={{ minWidth: 170 }} />
                    {onCheck && <button className="small" disabled={!r.baseUrl.trim()} onClick={() => onCheck(i)}>Check</button>}
                  </div>
                </td>
                <td style={{ whiteSpace: 'nowrap' }}>
                  <button className="link-btn" onClick={() => onSelect(i)}>
                    {r.mode === 'same' ? 'Same address' : r.mode === 'split' ? 'Prod and non-prod' : 'Per environment'} ▸
                  </button>
                </td>
                <td><span className={`badge ${r.status === 'Saved' || r.status === 'Format OK' ? 'ok' : r.status === 'Off' || r.status === 'Not saved' ? '' : 'err'}`}>{r.status}</span></td>
                <td>{onDelete && r.id && <button className="icon-btn danger" title={`Delete ${r.name}`} onClick={() => onDelete(i)}>🗑</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {scopeNote && <p className="small muted" style={{ margin: '8px 0 0' }}>{scopeNote}</p>}
        <div style={{ marginTop: 12 }}>
          <button className="link-btn" onClick={onAddRow}>+ Add another tool (Loki, New Relic, Elastic APM, custom URL)</button>
        </div>
      </div>

      <div className="card" aria-label="Configure a tool">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Configure a tool</h2>
          <label className="inline-check">Tool
            <select aria-label="Tool to configure" value={idx} onChange={(e) => onSelect(Number(e.target.value))} style={{ width: 'auto' }}>
              {rows.map((r, i) => <option key={r.key} value={i}>{r.name || '(new tool)'}</option>)}
            </select>
          </label>
        </div>
        <p className="mon-sec-help" style={{ marginTop: 6 }}>Everything below applies to the selected tool only.</p>
        {row.vendor === 'custom' && !row.id && (
          <div className="grid-2" style={{ marginBottom: 12 }}>
            <label className="field">Vendor key<input list="vendors" aria-label="Vendor key" value={row.vendor} onChange={(e) => onPatch(idx, { vendor: e.target.value.toLowerCase() })} /></label>
          </div>
        )}
        <datalist id="vendors">{(dialects?.length ? dialects.map((d) => d.vendor) : VENDORS).map((v) => <option key={v} value={v} />)}</datalist>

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
                <input type="radio" name="address-mode" checked={row.mode === m} onChange={() => onPatch(idx, { mode: m, status: 'Not saved' })} />
                <span><strong>{title}</strong><small>{help}</small></span>
              </label>
            ))}
          </div>
          {row.mode === 'same' && <div className="mon-sec-help">Every environment uses {row.baseUrl || 'the default address'}.</div>}
          {row.mode === 'split' && (
            <div className="grid-2">
              <label className="field">Production{prodEnvs.length ? ` (${prodEnvs.map((e) => e.name).join(', ')})` : ' (no environment named prod)'}
                <input aria-label="Production address" className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls.prod ?? ''} onChange={(e) => onPatch(idx, { urls: { ...row.urls, prod: e.target.value } })} />
              </label>
              <label className="field">Non-production{otherEnvs.length ? ` (${otherEnvs.map((e) => e.name).join(', ')})` : ''}
                <input aria-label="Non-production address" className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls.nonprod ?? ''} onChange={(e) => onPatch(idx, { urls: { ...row.urls, nonprod: e.target.value } })} />
              </label>
            </div>
          )}
          {row.mode === 'per' && envs.map((e) => (
            <div className="row" key={e.id} style={{ marginBottom: 6 }}>
              <span style={{ width: 110 }}>{e.name}</span>
              <input aria-label={`Address for ${e.name}`} className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls[String(e.id)] ?? ''} onChange={(ev) => onPatch(idx, { urls: { ...row.urls, [String(e.id)]: ev.target.value } })} />
            </div>
          ))}
          <div className="mon-sec-help" style={{ marginTop: 6 }}>An environment with no address of its own uses the default address.</div>
        </div>

        <div className="mon-sec">
          <div className="mon-sec-title">2. Link template</div>
          <p className="mon-sec-help">
            {vendorKnown
              ? `${row.vendor} already has a built-in search link for its supported kinds (${vendorKnown.links.join(', ')}). Leave this empty to use it.`
              : `${row.vendor} is not a built-in vendor, so a template is needed for it to produce a link.`}
          </p>
          <input aria-label="Link template" className="mono" placeholder="{{base_url}}/search?{{filters}}q={{correlation_id}}" value={row.template} onChange={(e) => onPatch(idx, { template: e.target.value })} />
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
    </>
  );
}
