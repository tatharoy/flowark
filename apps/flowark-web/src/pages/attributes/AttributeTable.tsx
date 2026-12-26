import { useEffect, useState } from 'react';
import { useTools } from '../../api/hooks';
import type { AttributeChange, AttributeRole, AttributeRow, EffectiveRow, SystemAttributeView, ToolQuery } from '../../api/types';
import { ATTRIBUTE_ROLES, LINK_KIND_LABEL, ROLE_LABEL } from '../../api/types';
import { Field } from '../../components/common';
import { IconButton } from '../../components/ui';
import { useProduct } from '../../product';

export const LAYER_DOT: Record<string, string> = {
  tool: 'L-tool', environment: 'L-environment', platform: 'L-platform', product: 'L-product', system: 'L-system', workflow: 'L-workflow',
};

/** Where a value is stored, in the words of the simple view: "This system", "Platform: AKS", "Product". */
export const setOn = (r: AttributeRow, hasSystem: boolean): string => {
  if (r.layer === 'system' && hasSystem) return 'This system';
  if (r.layer === 'product') return 'Product';
  return `${r.layer.charAt(0).toUpperCase()}${r.layer.slice(1)}: ${r.ownerName}`;
};

const bindingText = (r: AttributeRow) => (r.binding === 'tool' ? 'One tool' : r.binding === 'type' ? `Any ${r.type} tool` : 'Any tool');

/**
 * The values that reach a system (or every system). Simple: the values that win, with where each is set. Detailed: every
 * stored value with its layer, what it applies to, its scope and whether it is used, overridden or of another environment.
 */
export function AttributeTable({ view, rows, onSave, saving, detailed }: {
  view: SystemAttributeView; rows: AttributeRow[]; onSave: (c: AttributeChange[]) => void; saving: boolean; detailed: boolean;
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
        <table className="data-table" data-testid={detailed ? 'attribute-rows-detailed' : 'attribute-rows'}>
          <thead>{detailed
            ? <tr><th>Saved on</th><th>Field</th><th>Value</th><th>What it means</th><th>Applies to</th><th>Scope</th><th>Status</th><th /></tr>
            : <tr><th>Field</th><th>Value</th><th>What it means</th><th>Set on</th><th /></tr>}</thead>
          <tbody>
            {rows.map((r, i) => {
              const isEditing = editing === r;
              return (
                <tr key={`${r.ownerType}-${r.ownerId}-${r.name}-${r.environmentId}-${r.region}-${r.toolId}-${i}`} className={r.status === 'overridden' || r.status === 'other_environment' ? 'muted' : ''}>
                  {detailed && <td><span className={`dr-ld ${LAYER_DOT[r.layer]}`} /> {r.layer} <span className="muted small">{r.ownerName}</span></td>}
                  <td className="mono">{r.name}</td>
                  <td>{isEditing ? <input aria-label="New value" value={value} onChange={(e) => setValue(e.target.value)} /> : <span className="mono">{r.value}</span>}</td>
                  <td>{isEditing ? (
                    <select aria-label="Role" value={role} onChange={(e) => setRole(e.target.value as AttributeRole)}>
                      <option value="">other</option>
                      {ATTRIBUTE_ROLES.map((x) => <option key={x} value={x}>{ROLE_LABEL[x]}</option>)}
                    </select>
                  ) : (r.role ? <span className="badge info">{ROLE_LABEL[r.role]}</span> : <span className="muted small">other</span>)}</td>
                  {detailed ? (
                    <>
                      <td>{r.binding === 'tool' ? <span className="badge info">{tools.find((t) => t.id === r.toolId)?.name ?? 'One tool'} only</span> : <span className="badge">{bindingText(r)}</span>}</td>
                      <td>{r.environmentId || r.region ? <span className="badge warn">{[r.environmentId ? 'environment' : '', r.region].filter(Boolean).join(', ')}</span> : <span className="muted small">all envs</span>}</td>
                      <td><span className={`badge${r.status === 'used' ? ' ok' : ''}`}>{r.status.replace('_', ' ')}</span></td>
                    </>
                  ) : (
                    <td><span className={`dr-ld ${LAYER_DOT[r.layer]}`} /> {setOn(r, view.systemId != null)}
                      {r.binding === 'tool' && <span className="muted small"> ({tools.find((t) => t.id === r.toolId)?.name ?? 'one tool'} only)</span>}</td>
                  )}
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
            {rows.length === 0 && <tr><td colSpan={detailed ? 8 : 5} className="empty">No attributes reach this view yet. Paste a sample log below, or add one.</td></tr>}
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
        <div style={{ marginTop: 12 }}><button onClick={() => setAdding(true)}>Add attribute</button></div>
      )}
    </>
  );
}

export function EffectiveCard({ rows }: { rows: EffectiveRow[] }) {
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

export function QueriesCard({ queries, hidden, warnings }: { queries: ToolQuery[]; hidden: string[]; warnings: string[] }) {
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
