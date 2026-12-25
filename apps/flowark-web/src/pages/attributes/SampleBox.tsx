import { useMemo, useState } from 'react';
import {
  useDetectAttributes, useEnvironments, usePlatforms, useSaveAttributeChanges, useSystems, useTools, useWorkflows,
} from '../../api/hooks';
import type { AttributeChange, AttributeRole, DetectedField } from '../../api/types';
import { ATTRIBUTE_ROLES, ROLE_LABEL } from '../../api/types';
import { ErrorAlert } from '../../components/common';
import { IconButton } from '../../components/ui';
import { useProduct } from '../../product';
import { LOG_TEMPLATES } from '../../utils/templates';

/** Systems with no logs of their own: never offered the application field of another system. */
const NO_LOGS = new Set(['database', 'cache', 'messaging', 'storage']);
const slug = (name: string) => name.trim().toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

/** A field of the sample applied to another system on the same platform, with that system's own value. */
interface Other { systemId: number; systemName: string; field: string; value: string; role?: AttributeRole | null; toolId: string; keep: boolean }

/**
 * The fields of the sample that name the open system (their value is its name, as written or as a slug) are the
 * application fields: every system on the same platform has the same field with its own name. Rules only, no AI.
 */
export function othersFor(rows: Array<{ saveName: string; saveValue: string; role?: AttributeRole | null; toolId: string; owner: string; status: string }>,
  open: { id: number; name: string; platformId?: number } | undefined,
  systems: Array<{ id: number; name: string; type: string; platformId: number }>): Other[] {
  if (!open) return [];
  const own = rows.filter((r) => r.owner === `system:${open.id}` && r.status !== 'dropped' && r.status !== 'ignored'
    && (r.saveValue === open.name || r.saveValue.toLowerCase() === slug(open.name)));
  const peers = systems.filter((x) => x.id !== open.id && x.platformId === open.platformId && !NO_LOGS.has(x.type));
  return own.flatMap((r) => peers.map((x) => ({
    systemId: x.id, systemName: x.name, field: r.saveName, value: r.saveValue === open.name ? x.name : slug(x.name), role: r.role,
    toolId: r.toolId, keep: true,
  })));
}

interface Row extends DetectedField {
  key: number;
  status: 'auto' | 'confirm' | 'ignored' | 'changed' | 'dropped' | 'saved';
  saveName: string;
  saveValue: string;
  owner: string;
  toolId: string;
  envId: string;
}

/**
 * Learn the fields from one pasted tool sample: Flowark reads the fields and proposes where each belongs (the product, the
 * platform, this system...), the user confirms, and the values are saved. Used when the check found nothing for a system, or
 * when it has no attributes yet; nothing is saved without the user pressing Save.
 */
export function SampleBox({ systemId, systemName, environmentId, toolId, toolName, problem, canCheck, onSaved }: {
  systemId?: number;
  systemName?: string;
  environmentId: number;
  /** The log tool the sample is for, when one is known (the tool whose check found nothing). */
  toolId?: number;
  toolName?: string;
  /** True when the check found nothing or failed: the box then says so and asks for a sample. */
  problem: boolean;
  canCheck: boolean;
  /** Called after a save: checkAgain when the user asked for it, others when other systems were changed too. */
  onSaved: (checkAgain: boolean, others: boolean) => void;
}) {
  const { productId, product } = useProduct();
  const detect = useDetectAttributes(productId);
  const save = useSaveAttributeChanges(productId);
  const environments = useEnvironments(productId).data ?? [];
  const platforms = usePlatforms(productId).data ?? [];
  const systems = useSystems(productId, { size: 200 }).data?.content ?? [];
  const workflows = useWorkflows(productId).data?.content ?? [];
  const tools = useTools(productId).data ?? [];
  const [sample, setSample] = useState('');
  const [rows, setRows] = useState<Row[]>([]);
  const [format, setFormat] = useState('');
  const [message, setMessage] = useState<string | null>(null);
  const [others, setOthers] = useState<Other[]>([]);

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
    toolId: f.binding === 'tool' && toolId ? String(toolId) : '',
    envId: f.environmentId ? String(f.environmentId) : '',
  }));

  const runDetect = () => {
    setMessage(null);
    detect.mutate({ sample, systemId, toolId, environmentId }, {
      onSuccess: (r) => {
        const detected = fromDetected(r.fields);
        setRows(detected);
        setFormat(r.format);
        const open = systems.find((x) => x.id === systemId);
        setOthers(othersFor(detected, open, systems));
      },
    });
  };

  const patch = (key: number, p: Partial<Row>) => setRows((all) => all.map((r) => {
    if (r.key !== key) return r;
    const edited = p.saveName !== undefined || p.saveValue !== undefined || p.owner !== undefined || p.role !== undefined;
    const status = p.status ?? (edited && r.status !== 'ignored' && r.status !== 'dropped' ? 'changed' : r.status);
    return { ...r, ...p, status };
  }));
  const active = rows.filter((r) => r.status !== 'dropped' && r.status !== 'ignored' && r.status !== 'saved');

  const kept = others.filter((o) => o.keep && o.value.trim());
  const changes: AttributeChange[] = [...active.map((r) => {
    const [ownerType, ownerId] = r.owner.split(':');
    return {
      action: 'set', ownerType, ownerId: Number(ownerId), binding: r.toolId ? 'tool' : 'any', toolId: r.toolId ? Number(r.toolId) : undefined,
      name: r.saveName, value: r.saveValue, role: r.role ?? undefined, environmentId: r.envId ? Number(r.envId) : undefined,
    } as AttributeChange;
  }), ...kept.map((o): AttributeChange => ({
    action: 'set', ownerType: 'system', ownerId: o.systemId, binding: o.toolId ? 'tool' : 'any', toolId: o.toolId ? Number(o.toolId) : undefined,
    name: o.field, value: o.value.trim(), role: o.role ?? undefined,
  }))];

  const doSave = (checkAgain: boolean) => {
    setMessage(null);
    save.mutate({ changes }, {
      onSuccess: (plan) => {
        if (plan.applied) {
          setMessage(`Saved ${plan.items.filter((i) => i.outcome !== 'unchanged').length} field(s).`);
          setRows((all) => all.map((r) => (active.includes(r) ? { ...r, status: 'saved' } : r)));
          setOthers([]);
          onSaved(checkAgain, kept.length > 0);
        } else {
          setMessage(plan.errors.map((e) => `${e.path}: ${e.message}`).join('; '));
        }
      },
    });
  };
  const cannotSave = save.isPending || active.length === 0 || active.some((r) => !r.saveName);
  const tool = toolName ?? 'your log tool';

  return (
    <div className={`card stack${problem ? ' attention' : ''}`} data-testid="sample-box">
      <h2 style={{ margin: 0 }}>
        {problem ? `Nothing found. Paste one log line${systemName ? ` of ${systemName}` : ''} as ${tool} shows it` : 'Learn the fields from a sample log'}
      </h2>
      <p className="muted small" style={{ margin: 0 }}>
        One line is enough: an app log line, JSON, an access log, a Kubernetes prefix or a search query. Flowark reads the fields from it and
        works out which belong to the product, the platform or {systemName ? 'this system' : 'a system'}. You confirm before anything is saved.
      </p>
      <textarea aria-label="Sample" rows={4} value={sample} onChange={(e) => setSample(e.target.value)} placeholder={'level=INFO service=payment-api correlationId=abc-123 kubernetes.cluster=aks-prod-weu'} />
      <div className="row">
        <button className="primary" disabled={!sample.trim() || detect.isPending} onClick={runDetect}>Find the fields</button>
        <label className="btn" style={{ cursor: 'pointer' }}>Upload a file
          <input type="file" accept=".log,.json,.txt" hidden onChange={async (e) => { const f = e.target.files?.[0]; if (f) setSample(await f.text()); }} />
        </label>
        <span className="muted small">or start from a sample of:</span>
        {LOG_TEMPLATES.map((t) => <button key={t.id} className="small" title={t.description} onClick={() => setSample(t.sample)}>{t.name}</button>)}
      </div>
      <ErrorAlert error={detect.error ?? save.error} />

      {rows.length > 0 && (
        <>
          <h3 style={{ margin: '4px 0 0', fontSize: 14 }}>Fields found <span className="badge">{format}</span></h3>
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
          {others.length > 0 && (
            <div className="card stack" style={{ borderColor: 'var(--accent)' }} data-testid="same-fields">
              <h3 style={{ margin: 0, fontSize: 14 }}>Use the same fields for your other systems</h3>
              <p className="small muted" style={{ margin: 0 }}>
                In your sample, <span className="mono">{others[0].field}</span> is the name of {systemName ?? 'this system'}. The other systems on the same
                platform get the same field with their own name. Untick a system or correct its value; no other log is needed.
              </p>
              <div className="table-scroll">
                <table className="data-table">
                  <thead><tr><th style={{ width: 32 }} /><th>System</th><th>Field</th><th>Value</th></tr></thead>
                  <tbody>
                    {others.map((o, i) => (
                      <tr key={`${o.systemId}-${o.field}`} className={o.keep ? '' : 'muted'}>
                        <td><input type="checkbox" aria-label={`Use ${o.field} for ${o.systemName}`} checked={o.keep}
                          onChange={() => setOthers((all) => all.map((x, k) => (k === i ? { ...x, keep: !x.keep } : x)))} /></td>
                        <td>{o.systemName}</td>
                        <td className="mono">{o.field}</td>
                        <td><input aria-label={`Value of ${o.field} for ${o.systemName}`} value={o.value} disabled={!o.keep}
                          onChange={(e) => setOthers((all) => all.map((x, k) => (k === i ? { ...x, value: e.target.value } : x)))} /></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}
          <div className="row">
            <button onClick={() => { setRows([]); setMessage(null); setOthers([]); }}>Reset</button>
            <button onClick={() => setRows((all) => [...all, {
              key: all.length + 100, name: '', value: '', confidence: 'confirm', status: 'confirm', saveName: '', saveValue: '',
              owner: systemId ? `system:${systemId}` : `product:${product.id}`, toolId: '', envId: '', role: 'other',
            }])}>Add a field</button>
            <span style={{ flex: 1 }} />
            <button className={canCheck ? '' : 'primary'} disabled={cannotSave} onClick={() => doSave(false)}>Save</button>
            {canCheck && (
              <button className="primary" disabled={cannotSave} onClick={() => doSave(true)}>
                {kept.length ? `Save for ${new Set(kept.map((o) => o.systemId)).size + 1} systems and check again` : 'Save and check again'}
              </button>
            )}
          </div>
        </>
      )}
    </div>
  );
}
