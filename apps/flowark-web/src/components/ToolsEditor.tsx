import type { DialectInfo, EnvironmentDto, HostingInfo } from '../api/types';
import { IconButton } from './ui';
import {
  AddressMode, KIND_LABELS, PURPOSES, Purpose, TOKENS, ToolRow, VENDORS, defaultTemplate, detectHosting, dialectOf, exampleUrl, examplesFor,
  isEditable, isGeneratedTemplate, isProd, previewTemplate, purposeOf, purposesFor,
} from './toolsEditorModel';

const CUSTOM_VENDOR = 'custom';

/**
 * How the tool at an address is hosted, in the user's words (Dynatrace SaaS, Dynatrace Managed...). Flowark picks the
 * matching links itself; nobody chooses a dialect version.
 */
function HostingLabel({ hosting, address, testId }: { hosting: HostingInfo; address: string; testId?: string }) {
  const text = address.trim();
  const detected = !!text && hosting.addressPatterns.some((p) => { try { return new RegExp(p, 'i').test(text); } catch { return false; } });
  return (
    <span data-testid={testId} className="row" style={{ gap: 6, flexWrap: 'wrap', alignItems: 'baseline' }}>
      <span className={`badge ${hosting.kind === 'saas' ? 'info' : ''}`}>{hosting.label}</span>
      <small className="muted">{detected ? 'detected from the address' : text ? 'the address matches no other hosting' : 'until an address is entered'}</small>
      {hosting.note && <small className="badge err" data-testid="hosting-note">{hosting.note}</small>}
    </span>
  );
}
const titleCase = (vendor: string) => (vendor === CUSTOM_VENDOR ? '' : vendor.charAt(0).toUpperCase() + vendor.slice(1));

/**
 * The tool table ("Connect your tools") and the "Configure a tool" card: purpose, address mode (same / split /
 * per-environment), link template with a live preview. The radio button in front of a row picks the tool the card
 * below configures. Shared by the Setup wizard's Tools step and the
 * Organization's Tools tab; the caller owns the rows, saving and deleting.
 */
export function ToolsEditor({
  rows, selected, onSelect, onPatch, onAddRow, onDelete, onEdit, envs, dialects, onCheck, lead, scopeNote,
}: {
  rows: ToolRow[];
  selected: number;
  onSelect: (i: number) => void;
  onPatch: (i: number, patch: Partial<ToolRow>) => void;
  onAddRow: () => void;
  /** When given, a delete icon appears per saved row (the organization's own Tools tab, not the Setup wizard). */
  onDelete?: (i: number) => void;
  /** When given, a saved row is read only and an Edit icon (next to delete) makes it editable. */
  onEdit?: (i: number) => void;
  envs: EnvironmentDto[];
  dialects: DialectInfo[] | undefined;
  /** When given, a "Check" button next to the default address calls back with the row index. */
  onCheck?: (i: number) => void;
  lead: string;
  /** Short note shown under the table, e.g. how many products use this tool. */
  scopeNote?: string;
}) {
  // A new organization has no tools yet: show the empty table and the add button, and no "Configure a tool" card.
  const row: ToolRow | undefined = rows[Math.min(selected, rows.length - 1)];
  const idx = row ? rows.indexOf(row) : -1;
  const prodEnvs = envs.filter(isProd);
  const otherEnvs = envs.filter((e) => !isProd(e));
  const vendorKnown = row && dialectOf(row.vendor, dialects);
  const canEdit = !row || isEditable(row);
  const purpose = row ? purposeOf(row.category, row.links) : PURPOSES[0];
  // the address tells how the tool is hosted (SaaS or self-hosted), and so which links Flowark builds for it
  const hosting = row ? detectHosting(row.vendor, row.baseUrl, dialects) : undefined;
  const examples = (row ? examplesFor(row.vendor, row.baseUrl, dialects) : []).filter((e) => purpose.links.includes(e.kind));
  const notOffered = hosting ? purpose.links.filter((k) => !hosting.links.includes(k)) : [];
  /** An environment's own address can be hosted differently from the default one (SaaS production, Managed test). */
  const EnvHosting = ({ address }: { address?: string }) => {
    const own = row && address?.trim() ? detectHosting(row.vendor, address, dialects) : undefined;
    return own && own.id !== hosting?.id ? <HostingLabel hosting={own} address={address ?? ''} testId="env-hosting" /> : null;
  };
  // A built-in vendor shows its dialect's example links; with none to show the section is left out. A custom vendor needs its template.
  const showLink = vendorKnown ? examples.length > 0 : true;
  const vendorKeys = dialects?.length ? dialects.map((d) => ({ key: d.vendor, label: d.label })) : VENDORS.map((v) => ({ key: v, label: titleCase(v) }));
  if (row && row.vendor !== CUSTOM_VENDOR && !vendorKeys.some((v) => v.key === row.vendor)) vendorKeys.push({ key: row.vendor, label: titleCase(row.vendor) });

  /** The purposes offered for a row: what its vendor supports, plus the one it already has so the select never shows a blank. */
  const offered = (r: ToolRow): Purpose[] => {
    const list = purposesFor(r.vendor, dialects);
    const current = purposeOf(r.category, r.links);
    return list.some((x) => x.id === current.id) ? list : [...list, current];
  };

  const changePurpose = (i: number, r: ToolRow, x: Purpose) => {
    // A vendor Flowark has no dialect for needs a template to make a link: start from one that fits the purpose
    // (never over one the user typed).
    const template = !dialectOf(r.vendor, dialects) && isGeneratedTemplate(r.template) ? defaultTemplate(x.id) : r.template;
    onPatch(i, { category: x.category, links: x.links, template, status: 'Not saved' });
  };

  const changeVendor = (i: number, r: ToolRow, vendor: string) => {
    const choices = purposesFor(vendor, dialects);
    const current = purposeOf(r.category, r.links);
    const next = choices.find((x) => x.id === current.id) ?? choices[0] ?? PURPOSES[0];
    const known = dialectOf(vendor, dialects);
    onPatch(i, {
      vendor,
      category: next.category,
      links: next.links,
      template: isGeneratedTemplate(r.template) ? (known ? '' : defaultTemplate(next.id)) : r.template,
      // the name follows the vendor until the user types their own
      name: !r.name.trim() || r.name === titleCase(r.vendor) ? titleCase(vendor) : r.name,
      status: 'Not saved',
    });
  };

  return (
    <>
      <div className="card">
        <h2 className="big">Connect your tools</h2>
        <p className="lead">{lead}</p>
        <table>
          <thead><tr><th style={{ width: 36 }}><span className="sr-only">Configure</span></th><th>Tool</th><th>What it is for</th><th>Default address</th><th>Environments</th><th>Status</th><th /></tr></thead>
          <tbody>
            {rows.length === 0 && (
              <tr><td colSpan={7} className="muted">No tools yet. Add the logging, APM or metrics tools your teams use.</td></tr>
            )}
            {rows.map((r, i) => (
              <tr key={r.key} className={i === idx ? 'selected' : undefined}>
                <td><input type="radio" name="tool-to-configure" aria-label={`Configure ${r.name || 'new tool'}`} checked={i === idx} onChange={() => onSelect(i)} /></td>
                <td style={{ fontWeight: 600, whiteSpace: 'nowrap' }}>
                  {isEditable(r) ? <input aria-label={`Name of ${r.vendor} tool`} placeholder="Tool name" value={r.name} onChange={(e) => onPatch(i, { name: e.target.value, status: 'Not saved' })} style={{ minWidth: 130 }} /> : r.name}
                </td>
                <td>
                  <select aria-label={`${r.name || 'New tool'} is for`} value={purposeOf(r.category, r.links).id} disabled={!isEditable(r)}
                    onChange={(e) => changePurpose(i, r, offered(r).find((p) => p.id === e.target.value) ?? purposeOf(r.category, r.links))}>
                    {offered(r).map((x) => <option key={x.id} value={x.id}>{x.label}</option>)}
                  </select>
                </td>
                <td>
                  <div className="row" style={{ flexWrap: 'nowrap' }}>
                    <input className="mono" aria-label={`${r.name} default address`} placeholder="https://…" value={r.baseUrl} readOnly={!isEditable(r)} onChange={(e) => onPatch(i, { baseUrl: e.target.value, status: 'Not saved' })} style={{ minWidth: 170 }} />
                    {onCheck && <button className="small" disabled={!r.baseUrl.trim()} onClick={() => onCheck(i)}>Check</button>}
                  </div>
                </td>
                <td style={{ whiteSpace: 'nowrap' }}>
                  <button className="link-btn" onClick={() => onSelect(i)}>
                    {r.mode === 'same' ? 'Same address' : r.mode === 'split' ? 'Prod and non-prod' : 'Per environment'} ▸
                  </button>
                </td>
                <td><span className={`badge ${r.status === 'Saved' || r.status === 'Format OK' ? 'ok' : r.status === 'Off' || r.status === 'Not saved' ? '' : 'err'}`}>{r.status}</span></td>
                <td>
                  <span className="row-actions">
                    {onEdit && r.id && !r.editing && <IconButton icon="edit" label={`Edit ${r.name}`} onClick={() => onEdit(i)} />}
                    {onDelete && <IconButton icon="trash" label={`Delete ${r.name || 'new tool'}`} danger onClick={() => onDelete(i)} />}
                  </span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {scopeNote && <p className="small muted" style={{ margin: '8px 0 0' }}>{scopeNote}</p>}
        <div style={{ marginTop: 12 }}>
          <button className="link-btn" onClick={onAddRow}>+ Add another tool (Loki, New Relic, Elastic APM, custom URL)</button>
        </div>
      </div>

      {row && (
      <div className="card" aria-label="Configure a tool">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Configure a tool</h2>
          <span className="badge info" data-testid="configured-tool">{row.name || '(new tool)'}</span>
        </div>
        <p className="mon-sec-help" style={{ marginTop: 6 }}>
          Everything below applies to the selected tool only.
          {!canEdit && ' It is read only: press Edit on the tool\u2019s row to change it.'}
        </p>
        <fieldset disabled={!canEdit} style={{ border: 0, padding: 0, margin: 0, minWidth: 0 }}>
        <div className="grid-2" style={{ marginBottom: 12 }}>
          <label className="field">Vendor
            {!canEdit ? (
              <input aria-label="Vendor" value={vendorKnown?.label ?? row.vendor} readOnly />
            ) : (
              <select aria-label="Vendor" value={row.vendor} onChange={(e) => changeVendor(idx, row, e.target.value)}>
                {vendorKeys.map((v) => <option key={v.key} value={v.key}>{v.label}</option>)}
                <option value={CUSTOM_VENDOR}>Other (custom link template)</option>
              </select>
            )}
          </label>
          {hosting && (
            <div className="field" aria-label="Hosting">Hosting
              <HostingLabel hosting={hosting} address={row.baseUrl} testId="detected-hosting" />
              {notOffered.length > 0 && (
                <small className="muted" data-testid="hosting-not-offered">
                  {hosting.label} has no {notOffered.map((k) => KIND_LABELS[k].toLowerCase()).join(', ')} links in Flowark.
                </small>
              )}
            </div>
          )}
        </div>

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
                <EnvHosting address={row.urls.prod} />
              </label>
              <label className="field">Non-production{otherEnvs.length ? ` (${otherEnvs.map((e) => e.name).join(', ')})` : ''}
                <input aria-label="Non-production address" className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls.nonprod ?? ''} onChange={(e) => onPatch(idx, { urls: { ...row.urls, nonprod: e.target.value } })} />
                <EnvHosting address={row.urls.nonprod} />
              </label>
            </div>
          )}
          {row.mode === 'per' && envs.map((e) => (
            <div className="row" key={e.id} style={{ marginBottom: 6 }}>
              <span style={{ width: 110 }}>{e.name}</span>
              <input aria-label={`Address for ${e.name}`} className="mono" placeholder={row.baseUrl || 'https://…'} value={row.urls[String(e.id)] ?? ''} onChange={(ev) => onPatch(idx, { urls: { ...row.urls, [String(e.id)]: ev.target.value } })} />
              <EnvHosting address={row.urls[String(e.id)]} />
            </div>
          ))}
          <div className="mon-sec-help" style={{ marginTop: 6 }}>An environment with no address of its own uses the default address.</div>
        </div>

        {showLink && (
        <div className="mon-sec">
          <div className="mon-sec-title">{vendorKnown ? '2. Example link' : '2. Link template'}</div>
          {vendorKnown ? (
            <div data-testid="builtin-link">
              <p className="mon-sec-help">Examples of the links Flowark builds for this tool, shown on {row.baseUrl.trim() || 'its default address'}.</p>
              {examples.map((e) => (
                <div key={e.kind} data-testid="dialect-example" style={{ marginBottom: 10 }}>
                  <span className="wiz-label">{KIND_LABELS[e.kind]}: {e.name}</span>
                  {e.query && <div className="sample mono" data-testid="dialect-example-query">{e.query}</div>}
                  <div className="sample mono" data-testid="dialect-example-url">{exampleUrl(e, row.baseUrl)}</div>
                </div>
              ))}
            </div>
          ) : (
            <>
              <p className="mon-sec-help">{row.vendor} is not a built-in vendor, so a template is needed for it to produce a link. It starts from a template that fits &ldquo;{purpose.label}&rdquo;; change it to match your tool.</p>
              <input aria-label="Link template" className="mono" placeholder="{{base_url}}/search?q={{correlation_id}}" value={row.template} onChange={(e) => onPatch(idx, { template: e.target.value })} />
              <div style={{ margin: '8px 0' }}>{TOKENS.map((t) => <span className="chip" key={t}>{t}</span>)}</div>
              {row.template.trim() && (
                <>
                  <span className="wiz-label">Preview: identifier PAY-20261027-4829, system payment-svc, last 30 min</span>
                  <div className="sample" data-testid="template-preview">{previewTemplate(row.template.trim(), row.baseUrl.trim() || 'https://tool.example.com')}</div>
                </>
              )}
            </>
          )}
        </div>
        )}

        <div className="mon-sec">
          <div className="mon-sec-title">{showLink ? '3.' : '2.'} How time ranges are passed to this tool</div>
          <p className="mon-sec-help">The presets on Investigate (last 15 minutes to custom) are turned into this tool&apos;s own format by Flowark, so each link opens on the right window. This is built in per vendor and cannot be edited yet.</p>
        </div>
        </fieldset>
        <div style={{ marginTop: 12 }}>
          <button className="small" disabled={!row.baseUrl.trim()} onClick={() => window.open(row.baseUrl.trim(), '_blank', 'noopener')}>Open test link</button>
        </div>
      </div>
      )}
    </>
  );
}
