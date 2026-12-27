import { Suspense, lazy, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { DESIGN, POST_MVP } from '../design/mode';
import { AskPanel as LiveAskPanel } from '../components/ask/AskPanel';
import { readsTools } from '../utils/investigationMode';
import { DEFAULT_TIMEFRAME, TIME_RANGES, resolveTimeframe, type Timeframe } from './investigate/timeRanges';
import { TimeframePicker } from './investigate/TimeframePicker';
import { useEnvironments, useInvestigate, usePlatforms, useSystems, useWorkflows } from '../api/hooks';
import type { AttributeRole, InvestigationRequest, InvestigationResult } from '../api/types';
import { ErrorAlert, Field, PageHead } from '../components/common';
import { useProduct } from '../product';
import { InvestigationResults, type RequestView } from './investigate/InvestigationResults';

// Post-MVP mock only (mock-post build): ask in plain words above the fields.
const AskPanel = lazy(() => import('../post/AskPanel').then((m) => ({ default: m.AskPanel })));

// App mock only: AI Assist with the prompt library, which is designed but not built.
const DesignAskPanel = lazy(() => import('../design/prompts/DesignAskPanel').then((m) => ({ default: m.DesignAskPanel })));

export { TIME_RANGES };

type IdentifierKind = 'none' | 'correlation_id' | 'object_id';

function contextNames(result: InvestigationResult): string[] {
  const names = new Set<string>();
  (result.links ?? []).forEach((l) => (l.context ?? []).forEach((c) => names.add(c.fieldName)));
  (result.aggregatedLink?.context ?? []).forEach((c) => names.add(c.fieldName));
  return [...names].sort();
}

export function InvestigatePage() {
  const { product, productId } = useProduct();
  const environments = useEnvironments(productId);
  const workflows = useWorkflows(productId);
  const systems = useSystems(productId);
  const platforms = usePlatforms(productId);
  const investigate = useInvestigate(productId);
  // Ask in plain words is the default screen against a real API; `?mode=fields` (or the post-MVP mock) shows the fields form.
  const [params, setParams] = useSearchParams();
  const mayAsk = readsTools(product.investigationModeDefault);
  const askMode = !POST_MVP && mayAsk && params.get('mode') !== 'fields';

  const [identifierKind, setIdentifierKind] = useState<IdentifierKind>('correlation_id');
  const [identifier, setIdentifier] = useState('');
  const [workflowId, setWorkflowId] = useState('');
  const [systemId, setSystemId] = useState('');
  const [environmentId, setEnvironmentId] = useState('');
  const [region, setRegion] = useState('');
  const [timeframe, setTimeframe] = useState<Timeframe>(DEFAULT_TIMEFRAME);
  const [excluded, setExcluded] = useState<string[]>([]);
  const [errorsOnly, setErrorsOnly] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);
  const [shown, setShown] = useState<RequestView | null>(null);

  const envId = Number(environmentId || product.defaultEnvironmentId || environments.data?.[0]?.id || 0);
  const env = environments.data?.find((e) => e.id === envId);
  const regions = useMemo(() => {
    const names = new Set<string>();
    (platforms.data ?? []).forEach((p) => (p.locations ?? []).forEach((l) => names.add(l.name)));
    return [...names].sort();
  }, [platforms.data]);

  const run = (opts: { exclude?: string[]; errors?: boolean; showUndeployed?: boolean; workflow?: string } = {}) => {
    const wf = opts.workflow ?? workflowId;
    const id = identifierKind === 'none' ? '' : identifier.trim();
    if (!id && !wf && !systemId) {
      setFormError('Provide an identifier, a workflow or a system.');
      return;
    }
    const range = resolveTimeframe(timeframe);
    if ('error' in range) {
      setFormError(range.error);
      return;
    }
    setFormError(null);
    const { from, to, minutes } = range;
    const exclude = opts.exclude ?? excluded;
    const errors = opts.errors ?? errorsOnly;
    const body: InvestigationRequest = {
      environmentId: envId,
      ...(id ? { identifier: id, identifierRole: identifierKind as AttributeRole } : {}),
      ...(wf ? { workflowId: Number(wf) } : {}),
      ...(systemId ? { systemId: Number(systemId) } : {}),
      ...(env?.multiRegion && region ? { region } : {}),
      ...(exclude.length ? { excludeFields: exclude } : {}),
      ...(errors ? { errorsOnly: true } : {}),
      ...(opts.showUndeployed ? { showUndeployed: true } : {}),
      timeFrom: from.toISOString(),
      timeTo: to.toISOString(),
    };
    setShown({
      identifier: id || undefined,
      role: id ? identifierKind : 'none',
      workflowId: wf ? Number(wf) : undefined,
      systemId: systemId ? Number(systemId) : undefined,
      environmentId: envId,
      environmentName: env?.label || env?.name,
      minutes,
      showUndeployed: opts.showUndeployed,
    });
    investigate.mutate(body);
  };

  const pickWorkflow = (id: number) => {
    setWorkflowId(String(id));
    run({ workflow: String(id) });
  };

  const result = investigate.data;
  const names = result ? contextNames(result) : [];

  if (askMode) {
    return (
      <div>
        <PageHead title="AI Assist" description="Ask in your own words. Flowark reads your tools read-only and shows the answer with the same results as Manual search." />
        {DESIGN
          ? <Suspense fallback={null}><DesignAskPanel key={productId} onUseFields={() => setParams({ mode: 'fields' })} /></Suspense>
          : <LiveAskPanel onUseFields={() => setParams({ mode: 'fields' })} />}
      </div>
    );
  }

  return (
    <div>
      <PageHead title={POST_MVP ? 'Investigate' : 'Manual search'} description={POST_MVP ? 'Ask in your own words, or choose an environment and any of identifier, workflow and system. Flowark builds links into your tools and, with read-only access, checks the systems for you.' : 'Choose an environment and any of identifier, workflow and system. Flowark builds links into your tools; it never reads your logs.'} />
      {!POST_MVP && !mayAsk && <p className="small muted">This product is in Links-Only mode. To also ask in plain words (AI Assist), switch it to AI Assisted in Setup, step 3.</p>}
      {POST_MVP && <Suspense fallback={null}><AskPanel /><h2 style={{ fontSize: 15, margin: '22px 0 8px' }}>Or use the fields</h2></Suspense>}
      <div className="card stack">
        <div className="grid query-grid">
          <Field label="Identifier">
            <span style={{ display: 'flex', gap: 6 }}>
              <select aria-label="Identifier type" value={identifierKind} style={{ width: 140, flex: 'none' }}
                onChange={(e) => { const k = e.target.value as IdentifierKind; setIdentifierKind(k); if (k === 'none') setIdentifier(''); }}>
                <option value="none">None</option>
                <option value="correlation_id">Correlation id</option>
                <option value="object_id">Object id</option>
              </select>
              <input aria-label="Identifier value" value={identifier} disabled={identifierKind === 'none'}
                onChange={(e) => setIdentifier(e.target.value)}
                placeholder={identifierKind === 'none' ? 'no identifier' : identifierKind === 'object_id' ? 'e.g. PAY-20261027-4829' : 'e.g. corr-abc-123'} />
            </span>
          </Field>
          <Field label="Workflow">
            <select value={workflowId} onChange={(e) => setWorkflowId(e.target.value)}>
              <option value="">— none —</option>
              {(workflows.data?.content ?? []).map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}
            </select>
          </Field>
          <Field label="System">
            <select value={systemId} onChange={(e) => setSystemId(e.target.value)}>
              <option value="">— none —</option>
              {(systems.data?.content ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
          </Field>
          <Field label="Environment">
            <select value={envId || ''} onChange={(e) => { setEnvironmentId(e.target.value); setRegion(''); }}>
              {(environments.data ?? []).map((e) => <option key={e.id} value={e.id}>{e.label || e.name}</option>)}
            </select>
          </Field>
          {env?.multiRegion && (
            <Field label="Region">
              <select value={region} onChange={(e) => setRegion(e.target.value)}>
                <option value="">platform default</option>
                {regions.map((r) => <option key={r} value={r}>{r}</option>)}
              </select>
            </Field>
          )}
          <Field label="Time range">
            <TimeframePicker value={timeframe} onChange={setTimeframe} />
          </Field>
        </div>
        {formError && <div className="alert err" role="alert">{formError}</div>}
        <ErrorAlert error={investigate.error} />
        <div className="row">
          <button className="primary" onClick={() => { setExcluded([]); run({ exclude: [] }); }} disabled={investigate.isPending}>
            {investigate.isPending ? 'Investigating…' : 'Investigate'}
          </button>
        </div>
      </div>

      {result && names.length > 0 && (
        <div className="card">
          <h2>Leave fields out of the query</h2>
          <div className="row">
            {names.map((n) => (
              <label key={n} className="inline-check">
                <input
                  type="checkbox"
                  checked={excluded.includes(n)}
                  onChange={(e) => setExcluded(e.target.checked ? [...excluded, n] : excluded.filter((x) => x !== n))}
                />
                {n}
              </label>
            ))}
            <button className="small" onClick={() => run({ exclude: excluded })}>Re-run</button>
          </div>
        </div>
      )}
      {result && shown && (
        <InvestigationResults
          productId={productId}
          result={result}
          request={shown}
          errorsOnly={errorsOnly}
          onErrorsOnly={(value) => { setErrorsOnly(value); run({ errors: value }); }}
          onShowUndeployed={() => run({ showUndeployed: true })}
          onPickWorkflow={pickWorkflow}
        />
      )}
    </div>
  );
}
