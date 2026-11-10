import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useDeleteWorkflow, useEnvironments, useSaveWorkflow, useSystems, useTopology, useWorkflow, useWorkflows } from '../api/hooks';
import { api } from '../api/client';
import { useQueryClient } from '@tanstack/react-query';
import {
  HTTP_METHODS, PROTOCOLS,
  type HttpMethod, type Protocol, type WorkflowDetailDto, type WorkflowRequest,
} from '../api/types';
import { AiPromptCard, ImportWorkflowCard } from '../components/WorkflowImport';
import { ConnectionDetails, HoverLink, TopologyGraph, detailOf, protocolLabel, type SystemInfos } from '../components/TopologyGraph';
import { Empty, ErrorAlert, Field, PageHead, Tabs } from '../components/common';
import { StepActions } from '../components/StepActions';
import { RowActions } from '../components/ui';
import { SystemIcon } from '../icons';
import { useProduct } from '../product';

interface ConnDraft {
  fromSystemId: number | '';
  toSystemId: number | '';
  protocol: Protocol;
  mode: 'sync' | 'async';
  label: string;
  /** Environments the call is limited to; empty means everywhere. */
  environmentIds: number[];
}

interface Draft {
  name: string;
  description: string;
  entrySystemId: number | '';
  method: HttpMethod;
  endpoint: string;
  systemIds: number[];
  connections: ConnDraft[];
}

export function draftFrom(w?: WorkflowDetailDto): Draft {
  if (!w) {
    return { name: '', description: '', entrySystemId: '', method: 'POST', endpoint: '/', systemIds: [], connections: [] };
  }
  return {
    name: w.name,
    description: w.description ?? '',
    entrySystemId: w.entryPoint.systemId,
    method: w.entryPoint.method,
    endpoint: w.entryPoint.endpoint,
    systemIds: w.systems.map((s) => s.systemId),
    connections: w.connections.map((c) => ({
      fromSystemId: c.fromSystemId, toSystemId: c.toSystemId, protocol: c.protocol, mode: c.mode ?? 'sync', label: c.label ?? '',
      environmentIds: c.environmentIds ?? [],
    })),
  };
}

export function workflowRequest(d: Draft): WorkflowRequest {
  return {
    name: d.name.trim(),
    ...(d.description.trim() ? { description: d.description.trim() } : {}),
    entryPoint: { systemId: Number(d.entrySystemId), method: d.method, endpoint: d.endpoint.trim() || '/' },
    systemIds: d.systemIds,
    connections: d.connections
      .filter((c) => c.fromSystemId !== '' && c.toSystemId !== '')
      .map((c) => ({
        fromSystemId: Number(c.fromSystemId), toSystemId: Number(c.toSystemId), protocol: c.protocol, mode: c.mode,
        ...(c.label.trim() ? { label: c.label.trim() } : {}),
        ...(c.environmentIds && c.environmentIds.length ? { environmentIds: c.environmentIds } : {}),
      })),
  };
}

function WorkflowForm({ id, onDone }: { id?: number; onDone: () => void }) {
  const { productId } = useProduct();
  const detail = useWorkflow(productId, id);
  const systems = useSystems(productId).data?.content ?? [];
  const save = useSaveWorkflow(productId);
  if (id !== undefined && !detail.data) return <div className="empty">Loading…</div>;
  return <WorkflowFormInner initial={detail.data} systems={systems} save={save} onDone={onDone} />;
}

function WorkflowFormInner({
  initial, systems, save, onDone,
}: {
  initial?: WorkflowDetailDto;
  systems: Array<{ id: number; name: string; type: string; platformName?: string }>;
  save: ReturnType<typeof useSaveWorkflow>;
  onDone: () => void;
}) {
  const { productId } = useProduct();
  const environments = useEnvironments(productId).data ?? [];
  const [d, setD] = useState<Draft>(() => draftFrom(initial));
  const [id, setId] = useState(initial?.id);
  const [saved, setSaved] = useState(false);
  const set = (patch: Partial<Draft>) => { setSaved(false); setD((prev) => ({ ...prev, ...patch })); };
  const submit = (close: boolean) =>
    save.mutate({ id, body: workflowRequest(d) }, { onSuccess: (r) => { setId(r.id); setSaved(true); if (close) onDone(); } });
  const inWorkflow = systems.filter((s) => d.systemIds.includes(s.id));
  const setConn = (i: number, patch: Partial<ConnDraft>) =>
    set({ connections: d.connections.map((c, x) => (x === i ? { ...c, ...patch } : c)) });
  const entryInList = d.entrySystemId !== '' && d.systemIds.includes(Number(d.entrySystemId));

  return (
    <div className="card stack" aria-label={initial ? 'Edit workflow' : 'New workflow'}>
      <h2>{initial ? `Edit ${initial.name}` : 'New workflow'}</h2>
      <div className="grid">
        <Field label="Name"><input value={d.name} onChange={(e) => set({ name: e.target.value })} /></Field>
        <Field label="Description"><input value={d.description} onChange={(e) => set({ description: e.target.value })} /></Field>
      </div>
      <div className="editor">
        <div className="editor-title">Systems in this workflow</div>
        <div className="row">
          {systems.map((s) => (
            <label key={s.id} className="inline-check">
              <input
                type="checkbox"
                checked={d.systemIds.includes(s.id)}
                onChange={(e) => set({ systemIds: e.target.checked ? [...d.systemIds, s.id] : d.systemIds.filter((x) => x !== s.id) })}
              />
              {s.name} <span className="muted small">({s.type})</span>
            </label>
          ))}
        </div>
      </div>
      <div className="editor">
        <div className="editor-title">Entry point</div>
        <div className="row">
          <select aria-label="Entry system" value={d.entrySystemId} onChange={(e) => set({ entrySystemId: e.target.value ? Number(e.target.value) : '' })}>
            <option value="">— system —</option>
            {inWorkflow.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
          </select>
          <select aria-label="Entry method" value={d.method} onChange={(e) => set({ method: e.target.value as HttpMethod })} style={{ maxWidth: 110 }}>
            {HTTP_METHODS.map((m) => <option key={m}>{m}</option>)}
          </select>
          <input aria-label="Entry endpoint" value={d.endpoint} onChange={(e) => set({ endpoint: e.target.value })} placeholder="/api/payments" />
        </div>
      </div>
      <div className="editor">
        <div className="editor-title">Connections — how a message moves between systems</div>
        {d.connections.map((c, i) => (
          <div className="row" key={i} style={{ marginBottom: 6 }}>
            <select aria-label={`Connection ${i + 1} from`} value={c.fromSystemId} onChange={(e) => setConn(i, { fromSystemId: e.target.value ? Number(e.target.value) : '' })}>
              <option value="">from…</option>
              {inWorkflow.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
            <select aria-label={`Connection ${i + 1} to`} value={c.toSystemId} onChange={(e) => setConn(i, { toSystemId: e.target.value ? Number(e.target.value) : '' })}>
              <option value="">to…</option>
              {inWorkflow.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
            <select aria-label={`Connection ${i + 1} protocol`} value={c.protocol} onChange={(e) => setConn(i, { protocol: e.target.value as Protocol })}>
              {PROTOCOLS.map((p) => <option key={p}>{p}</option>)}
            </select>
            <select aria-label={`Connection ${i + 1} mode`} value={c.mode} onChange={(e) => setConn(i, { mode: e.target.value as 'sync' | 'async' })} style={{ maxWidth: 90 }}>
              <option>sync</option><option>async</option>
            </select>
            <input aria-label={`Connection ${i + 1} label`} placeholder="label, e.g. POST /ledger/entries" value={c.label} onChange={(e) => setConn(i, { label: e.target.value })} />
            <details className="small" style={{ minWidth: 90 }}>
              <summary>{(c.environmentIds ?? []).length ? `Only in ${(c.environmentIds ?? []).length}` : 'All envs'}</summary>
              <div className="stack" style={{ position: 'absolute', background: 'var(--surface)', border: '1px solid var(--border)', padding: 8, borderRadius: 6, zIndex: 5 }}>
                {environments.map((e) => (
                  <label key={e.id} className="inline-check">
                    <input type="checkbox" aria-label={`Connection ${i + 1} only in ${e.label || e.name}`} checked={(c.environmentIds ?? []).includes(e.id)}
                      onChange={(ev) => setConn(i, { environmentIds: ev.target.checked ? [...(c.environmentIds ?? []), e.id] : (c.environmentIds ?? []).filter((x) => x !== e.id) })} />
                    {e.label || e.name}
                  </label>
                ))}
              </div>
            </details>
            <button className="danger small" aria-label={`Remove connection ${i + 1}`} onClick={() => set({ connections: d.connections.filter((_, x) => x !== i) })}>×</button>
          </div>
        ))}
        <button
          className="small"
          disabled={inWorkflow.length < 2}
          onClick={() => set({ connections: [...d.connections, { fromSystemId: '', toSystemId: '', protocol: 'http', mode: 'sync', label: '', environmentIds: [] }] })}
        >
          + Connection
        </button>
      </div>
      {d.entrySystemId !== '' && !entryInList && <div className="alert warn">The entry system must be one of the workflow's systems.</div>}
      <ErrorAlert error={save.error} />
      <StepActions
        onBack={onDone}
        onSave={() => submit(false)}
        onContinue={() => submit(true)}
        saving={save.isPending}
        saved={saved}
        disabled={!d.name.trim() || d.systemIds.length === 0 || d.entrySystemId === '' || !entryInList}
      />
    </div>
  );
}

function TopologyTab({ initialId }: { initialId?: number }) {
  const { productId } = useProduct();
  const workflows = useWorkflows(productId).data?.content ?? [];
  const [id, setId] = useState<number | undefined>(initialId);
  const [environmentId, setEnvironmentId] = useState('');
  const environmentList = useEnvironments(productId).data ?? [];
  const selected = id ?? workflows[0]?.id;
  const topology = useTopology(productId, selected, environmentId ? Number(environmentId) : undefined);
  const detail = useWorkflow(productId, selected).data;
  const systems = useSystems(productId).data?.content ?? [];
  const infos: SystemInfos = Object.fromEntries(systems.map((x) => [x.id, x]));
  const connections = detail?.connections ?? [];
  const chips = (items?: Array<string | null | undefined> | null) => (items ?? []).filter(Boolean) as string[];
  return (
    <div className="stack">
      <div className="row">
        <Field label="Workflow">
          <select value={selected ?? ''} onChange={(e) => setId(Number(e.target.value))} style={{ maxWidth: 320 }}>
            {workflows.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}
          </select>
        </Field>
        <Field label="Environment">
          <select aria-label="Topology environment" value={environmentId} onChange={(e) => setEnvironmentId(e.target.value)} style={{ maxWidth: 240 }}>
            <option value="">All environments</option>
            {environmentList.map((e) => <option key={e.id} value={e.id}>{e.label || e.name}</option>)}
          </select>
        </Field>
      </div>
      {topology.data ? <TopologyGraph view={topology.data} systems={infos} connections={connections} /> : <Empty>No workflow selected.</Empty>}
      {topology.data && (
        <div className="card">
          <h2>Connections</h2>
          <table>
            <thead><tr><th>Message moves</th><th>Protocol</th><th>Mode</th><th>Details</th><th>Request</th><th>Response</th></tr></thead>
            <tbody>
              {topology.data.edges.map((e, i) => {
                const name = (sid: number) => topology.data!.nodes.find((n) => n.systemId === sid)?.name ?? sid;
                const c = connections.find((x) => x.id === e.connectionId);
                const reqFields = chips(c?.request?.fields);
                const params = chips((c?.logHints?.request?.params ?? []).map((p) => p.name));
                const headers = chips((c?.logHints?.request?.headers ?? []).map((h) => h.name));
                const resFields = chips(c?.response?.responseFields);
                const codes = [...(c?.response?.successCodes ?? []), ...(c?.response?.errorCodes ?? [])];
                const requestCount = reqFields.length + params.length + headers.length;
                return (
                  <tr key={i}>
                    <td style={{ fontWeight: 600 }}>{name(e.fromSystemId)} <span className="muted">→</span> {name(e.toSystemId)}</td>
                    <td className="small">{protocolLabel(e.protocol)}</td>
                    <td><span className={`badge ${e.mode === 'async' ? 'warn' : 'info'}`}>{e.mode ?? 'sync'}</span></td>
                    <td className="mono">{detailOf(c, e)}{e.hasCorrelationMapping === false && <span className="badge warn" style={{ marginLeft: 6 }}>no correlation mapping</span>}</td>
                    <td className="small">
                      {requestCount === 0 ? <span className="muted">none</span> : requestCount <= 2 ? [...reqFields, ...params, ...headers].map((x) => <span className="chip" key={x}>{x}</span>) : (
                        <HoverLink label={`${requestCount} items`}><ConnectionDetails c={c} /></HoverLink>
                      )}
                    </td>
                    <td className="small">
                      {codes.length + resFields.length === 0 ? <span className="muted">none</span> : codes.length + resFields.length <= 2 ? [...codes.map(String), ...resFields].map((x) => <span className="chip" key={x}>{x}</span>) : (
                        <HoverLink label={`${codes.length} codes, ${resFields.length} fields`}><ConnectionDetails c={c} /></HoverLink>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

export function WorkflowsPage() {
  const { productId } = useProduct();
  const workflows = useWorkflows(productId);
  const remove = useDeleteWorkflow(productId);
  const client = useQueryClient();
  const [tab, setTab] = useState<'definitions' | 'topology'>('definitions');
  const [editing, setEditing] = useState<number | 'new' | null>(null);
  const [topologyId, setTopologyId] = useState<number | undefined>(undefined);
  const allSystems = useSystems(productId).data?.content ?? [];
  const systemsByWorkflow: Record<number, Array<{ id: number; name: string; type: string; platformName?: string; metadata?: Record<string, unknown> | null }>> = {};
  allSystems.forEach((x) => (x.workflows ?? []).forEach((w) => { (systemsByWorkflow[w.id] ??= []).push({ id: x.id, name: x.name, type: x.type, platformName: x.platformName, metadata: x.metadata }); }));

  const toggleFavorite = async (id: number, favorite: boolean) => {
    await api.patch(`/products/${productId}/workflows/${id}/favorite`, { favorite });
    await client.invalidateQueries({ queryKey: ['product', productId, 'workflows'] });
  };

  return (
    <div>
      <PageHead title="Workflows">
        <button className="primary" onClick={() => { setTab('definitions'); setEditing('new'); }}>+ New workflow</button>
      </PageHead>
      <Tabs tabs={[{ id: 'definitions', label: 'Definitions' }, { id: 'topology', label: 'Topology' }]} active={tab} onChange={setTab} />
      {tab === 'topology' ? (
        <TopologyTab key={topologyId ?? 'first'} initialId={topologyId} />
      ) : (
        <>
          {editing !== null && <WorkflowForm key={String(editing)} id={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />}
          <ErrorAlert error={remove.error} />
          <div className="card accent">
            <strong>What is a workflow?</strong>
            <div className="muted" style={{ fontSize: 13, lineHeight: 1.6 }}>
              A workflow is a named path through your systems, such as <em>Payment Processing</em>: which systems take part, and how a
              message moves from one to the next. Flowark uses it to know which links to show when you investigate.
            </div>
          </div>
          <div className="card">
            <div className="row" style={{ justifyContent: 'space-between', marginBottom: 12 }}>
              <h2 style={{ margin: 0 }}>Defined workflows</h2>
              <span className="muted small">{workflows.data?.totalElements ?? 0} workflows · systems come from <Link to="/systems">Systems</Link></span>
            </div>
            {(workflows.data?.content ?? []).length === 0 ? (
              <Empty>No workflows yet.</Empty>
            ) : (
              workflows.data!.content.map((w) => (
                <div className="wf-card" key={w.id}>
                  <div className="wf-card-head">
                    <div className="row">
                      <button className="link" aria-label={`${w.favorite ? 'Unfavorite' : 'Favorite'} ${w.name}`} onClick={() => toggleFavorite(w.id, !w.favorite)}>
                        {w.favorite ? '★' : '☆'}
                      </button>
                      <strong>{w.name}</strong>
                      <span className="badge info">{w.systemCount} systems</span>
                      <span className="badge">{w.connectionCount} connections</span>
                      {(w.tags ?? []).map((t) => <span key={t} className="badge">{t}</span>)}
                    </div>
                    <div className="row">
                      <button className="link-btn" onClick={() => { setTopologyId(w.id); setTab('topology'); }}>View topology</button>
                      <RowActions name={w.name} onEdit={() => setEditing(w.id)} onRemove={() => { if (window.confirm(`Remove ${w.name}?`)) remove.mutate(w.id); }} />
                    </div>
                  </div>
                  <div className="wf-card-body">
                    <span className="muted small" style={{ width: '100%' }}>
                      {w.description} <span className="mono">{w.entryPoint?.method} {w.entryPoint?.endpoint}</span> on {w.entrySystemName}
                    </span>
                    {(systemsByWorkflow[w.id] ?? []).map((x) => (
                      <span className="tag" key={x.id}><SystemIcon system={x} size={14} />{x.name} <span className="muted small">{x.type}</span></span>
                    ))}
                  </div>
                </div>
              ))
            )}
          </div>
          <AiPromptCard productId={productId} />
          <ImportWorkflowCard productId={productId} />
        </>
      )}
    </div>
  );
}

export { TopologyGraph };
