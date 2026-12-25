import { useMemo, useState } from 'react';
import {
  useEnvironments, usePlatforms, useProductAttributes, useSaveAttributeChanges, useSystemAttributes, useTools, useWorkflows,
} from '../../api/hooks';
import type { AttributeRole } from '../../api/types';
import { ErrorAlert, Field } from '../../components/common';
import { useProduct } from '../../product';
import { AttributeTable, EffectiveCard, LAYER_DOT, QueriesCard } from './AttributeTable';
import { CHECK_BADGE, checkText, isProblem, problemTool, type CheckRow } from './checks';
import { AssistantPanel } from './AssistantPanel';
import { SampleBox } from './SampleBox';

const num = (v: string) => (v ? Number(v) : undefined);

/**
 * The system that is open: the attributes Flowark uses for it, the search it runs in each log tool with the check result,
 * a paste box that opens by itself when the check found nothing, and the detailed view (every layer, the effective fields,
 * the other link kinds, a search with an identifier) folded under "More".
 */
export function SystemDetail({ systemId, systemName, environmentId, region, row, reads, checking, onCheck, onCheckAll, onChanged }: {
  /** The system, or 'common' for the values that apply to every system. */
  systemId: number | 'common';
  systemName?: string;
  environmentId: number;
  region?: string;
  row?: CheckRow;
  reads: boolean;
  checking: boolean;
  /** Checks this one system again. */
  onCheck: () => void;
  /** Checks every system again (after changes that touch several). */
  onCheckAll: () => void;
  /** Something was saved: the check result of this system is stale. */
  onChanged: () => void;
}) {
  const { productId } = useProduct();
  const environments = useEnvironments(productId).data ?? [];
  const platforms = usePlatforms(productId).data ?? [];
  const tools = useTools(productId).data ?? [];
  const workflows = useWorkflows(productId).data?.content ?? [];
  const save = useSaveAttributeChanges(productId);
  const common = systemId === 'common';
  const [toolId, setToolId] = useState('');
  const [workflowId, setWorkflowId] = useState('');
  const [regionChoice, setRegionChoice] = useState('');
  const [identifierRole, setIdentifierRole] = useState<AttributeRole>('correlation_id');
  const [identifier, setIdentifier] = useState('');
  const [layerFilter, setLayerFilter] = useState('');
  const [search, setSearch] = useState('');
  const [unfolded, setUnfolded] = useState(false);
  // the assistant (AI) when the product may use it, the rule-based paste box otherwise or on request
  const [withoutAi, setWithoutAi] = useState(!reads);
  const env = environments.find((e) => e.id === environmentId);
  const regions = useMemo(() => [...new Set(platforms.flatMap((p) => (p.locations ?? []).map((l) => l.name)))].sort(), [platforms]);
  const effectiveRegion = regionChoice || region || undefined;

  const q = { environmentId, region: effectiveRegion, toolId: num(toolId), workflowId: num(workflowId), identifierRole: identifier ? identifierRole : undefined, identifier: identifier || undefined };
  const systemView = useSystemAttributes(productId, { ...q, systemId: common ? undefined : systemId });
  const productView = useProductAttributes(productId, { environmentId, region: effectiveRegion, toolId: q.toolId });
  const view = (common ? productView : systemView).data;
  const error = (common ? productView : systemView).error;

  const problem = isProblem(row);
  const failing = problemTool(row);
  const noValues = !!view && view.rows.filter((r) => r.status === 'used').length === 0;
  const askForSample = !common ? problem || noValues : noValues;
  const sampleOpen = askForSample || unfolded;
  const needle = search.trim().toLowerCase();
  const detailedRows = view ? view.rows.filter((r) => (!layerFilter || r.layer === layerFilter) && (!needle || `${r.name} ${r.value} ${r.ownerName}`.toLowerCase().includes(needle))) : [];
  const checkOf = (id: number) => row?.result?.checks.find((c) => c.toolId === id);
  const logSearches = (view?.queries ?? []).filter((x) => x.kind === 'log_search');

  const sample = (
    <SampleBox
      key={`${String(systemId)}-${environmentId}`}
      systemId={common ? undefined : systemId}
      systemName={systemName}
      environmentId={environmentId}
      toolId={failing?.toolId}
      toolName={failing?.toolName}
      problem={!common && problem}
      canCheck={reads && !common}
      onSaved={(again, others) => { onChanged(); if (again) { if (others) onCheckAll(); else onCheck(); } }}
    />
  );
  const helper = withoutAi ? (
    <>
      {reads && <div className="row small" style={{ marginBottom: 6 }}><button className="link-btn" onClick={() => setWithoutAi(false)}>Ask the attributes assistant instead</button></div>}
      {sample}
    </>
  ) : (
    <AssistantPanel
      key={`assistant-${String(systemId)}-${environmentId}`}
      systemId={common ? undefined : systemId}
      systemName={systemName}
      environmentId={environmentId}
      toolId={failing?.toolId}
      onSaved={() => { onChanged(); onCheckAll(); }}
      onWithoutAi={() => setWithoutAi(true)}
    />
  );

  return (
    <div className="stack" data-testid="system-detail">
      <div className="card stack">
        <h2 style={{ margin: 0 }}>{common ? 'Attributes common to every system' : `${systemName ?? 'System'} in ${env?.label || env?.name || 'the environment'}`}</h2>
        <p className="muted small" style={{ margin: 0 }}>
          {common
            ? 'Values every system inherits: set on the product, its environments, platforms and tools.'
            : 'These are the attributes Flowark uses to find this system’s logs. A value set on the platform or the product is shared with the systems that use it.'}
        </p>
        <ErrorAlert error={error ?? save.error} />
        {view && (
          <AttributeTable
            view={view}
            rows={view.rows.filter((r) => r.status === 'used' || r.status === 'from_metadata')}
            onSave={(changes) => save.mutate({ changes }, { onSuccess: onChanged })}
            saving={save.isPending}
            detailed={false}
          />
        )}
        {!common && view && (
          <div className="stack" style={{ gap: 10 }} data-testid="searches">
            <h3 style={{ margin: '8px 0 0', fontSize: 14 }}>The search Flowark runs for this system</h3>
            {logSearches.length === 0 && <div className="muted small">No log tool applies to this system in this environment.</div>}
            {logSearches.map((s) => {
              const c = checkOf(s.toolId);
              return (
                <div key={s.toolId} className="stack" style={{ gap: 4 }} data-testid={`search-${s.toolName}`}>
                  <div className="row">
                    <strong>{s.toolName}</strong>
                    {c && <span className={`badge ${CHECK_BADGE[c.status]}`}>{checkText(c)}</span>}
                    {s.missing && <span className="badge warn">{s.missing.replace(/_/g, ' ')}</span>}
                  </div>
                  {s.missing ? <div className="muted small">{s.detail}</div> : <div className="code">{s.query || '(no query text)'}</div>}
                  {c && c.status !== 'found' && <div className="small muted">{c.message}</div>}
                </div>
              );
            })}
            {reads && logSearches.length > 0 && (
              <div className="row">
                <button onClick={onCheck} disabled={checking}>{checking ? 'Checking…' : row ? 'Check again' : 'Check this system'}</button>
              </div>
            )}
          </div>
        )}
      </div>

      {/* always mounted in the same place, so what was typed is kept when the check changes whether it is open */}
      <div>
        {!sampleOpen && (
          <button className="link-btn" onClick={() => setUnfolded(true)}>Learn from a sample log instead</button>
        )}
        <div hidden={!sampleOpen} data-testid="sample-fold">{helper}</div>
      </div>

      <details className="card" data-testid="more">
        <summary><strong>More</strong> <span className="muted small">every layer, effective fields, other searches, search with an identifier</span></summary>
        <div className="stack" style={{ marginTop: 12 }}>
          <div className="grid">
            <Field label="Tool">
              <select aria-label="Tool" value={toolId} onChange={(e) => setToolId(e.target.value)}>
                <option value="">All tools that apply</option>
                {tools.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
              </select>
            </Field>
            {!common && (
              <Field label="Workflow">
                <select aria-label="Workflow" value={workflowId} onChange={(e) => setWorkflowId(e.target.value)}>
                  <option value="">— none —</option>
                  {workflows.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}
                </select>
              </Field>
            )}
            {env?.multiRegion && (
              <Field label="Region">
                <select aria-label="Region" value={regionChoice} onChange={(e) => setRegionChoice(e.target.value)}>
                  <option value="">platform default</option>
                  {regions.map((r) => <option key={r} value={r}>{r}</option>)}
                </select>
              </Field>
            )}
            {!common && (
              <Field label="Search by">
                <span style={{ display: 'flex', gap: 6 }}>
                  <select aria-label="Identifier type" value={identifierRole} style={{ width: 140, flex: 'none' }} onChange={(e) => setIdentifierRole(e.target.value as AttributeRole)}>
                    <option value="correlation_id">Correlation id</option>
                    <option value="object_id">Object id</option>
                  </select>
                  <input aria-label="Identifier value" value={identifier} onChange={(e) => setIdentifier(e.target.value)} placeholder="e.g. corr-abc-123" />
                </span>
              </Field>
            )}
          </div>
          {view && (
            <>
              <div className="card">
                <h2>Every stored value</h2>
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
                  <span className="muted small">{detailedRows.length} of {view.rows.length} values</span>
                </div>
                <AttributeTable view={view} rows={detailedRows} onSave={(changes) => save.mutate({ changes }, { onSuccess: onChanged })} saving={save.isPending} detailed />
              </div>
              <EffectiveCard rows={view.effective} />
              {!common && <QueriesCard queries={view.queries} hidden={view.hiddenTools ?? []} warnings={view.warnings ?? []} />}
            </>
          )}
        </div>
      </details>
    </div>
  );
}
