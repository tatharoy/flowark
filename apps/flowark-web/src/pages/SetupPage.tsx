import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  useCompleteSetup, useEnvironments, useEssentialSettings, usePlatforms, useSaveSetupStep, useSetupState, useSystems, useTools,
  useUpdateProduct, useWorkflows,
} from '../api/hooks';
import type { InvestigationMode, SetupData, ToolDto } from '../api/types';
import { MODES, modeLabel, readsTools, withMode } from '../utils/investigationMode';
import { ErrorAlert, PageHead } from '../components/common';
import { StepActions } from '../components/StepActions';
import { useProduct } from '../product';
import { rowsFromAttributes } from './setup/StepAttributes';
import { StepLoad } from './setup/StepLoad';
import { StepProduct } from './setup/StepProduct';
import { StepTools } from './setup/StepTools';

export { VENDORS } from './setup/StepTools';

// Attribute entries are set from the separate Attributes & Tools page, not in the wizard.
const STEPS = ['Set up with AI', 'Product', 'Mode', 'Tools', 'Summary'];
const LAST_STEP = STEPS.length;

function StepMode({ onBack, onSave, onNext, saved, saving }: { onBack: () => void; onSave: () => void; onNext: () => void; saved: boolean; saving: boolean }) {
  const { product, productId } = useProduct();
  const update = useUpdateProduct(productId);
  const [mode, setMode] = useState<InvestigationMode>(product.investigationModeDefault ?? 'links_only');
  // Choosing a mode saves it at once, so Investigate and Settings follow without a separate Save.
  const pick = (m: InvestigationMode) => {
    if (!MODES.find((x) => x.id === m)?.available) return;
    setMode(m);
    if (m !== (product.investigationModeDefault ?? 'links_only')) update.mutate(withMode(product, m));
  };
  const persist = (then: () => void) => {
    if (mode === (product.investigationModeDefault ?? 'links_only')) { then(); return; }
    update.mutate(withMode(product, mode), { onSuccess: then });
  };
  const card = (id: InvestigationMode, tag: string, name: string, text: string, extraTag?: string) => {
    const available = MODES.find((m) => m.id === id)?.available;
    return (
      <button type="button" className={`mode-card${mode === id ? ' selected' : ''}${available ? '' : ' disabled'}`} aria-label={`${name} mode`} aria-pressed={mode === id}
        disabled={!available} onClick={() => pick(id)} style={{ textAlign: 'left' }}>
        <span className={`mode-tag${available ? (tag === 'MVP' ? '' : ' plain') : ' post'}`}>{tag}</span>
        {extraTag && <span className="mode-tag plain" style={{ marginLeft: 6 }}>{extraTag}</span>}
        <h3>{name}</h3>
        <p>{text}</p>
      </button>
    );
  };
  return (
    <div className="card">
      <h2 className="big">Choose how Flowark works</h2>
      <p className="lead">
        The mode decides whether Flowark reads any of your data. A new product starts in AI Assisted. You can change the
        mode at any time without redoing setup: systems, workflows and monitoring links carry over.
      </p>
      <div className="grid-3" style={{ marginBottom: 16 }}>
        {card('ai_assisted', 'MVP', 'AI Assisted', 'Flowark queries your log and APM tools itself, shows success or failure per system, and colors health. Ask in plain words in Investigate.', 'Default')}
        {card('links_only', 'No data read', 'Links-Only', 'Flowark reads nothing. It builds links into your own tools with the identifier and time range already filled in.')}
        {card('ai_assisted_rca', 'Post-MVP', 'AI Assisted RCA', 'Adds root-cause suggestions from any AI model you choose, with PII masking and ServiceNow history.')}
      </div>
      {mode === 'links_only' ? (
        <div className="note">
          <strong>Links-Only means</strong> no log data, credentials or PII pass through Flowark. Teams that are not ready to
          share data with an AI model can stay here for as long as they like.
        </div>
      ) : (
        <div className="note">
          <strong>AI Assisted needs</strong> read-only access to your log and APM tools (the vendor CLI, such as <code>dtctl</code> or <code>pup</code>,
          or an MCP server, set per tool by a Flowark Admin in Settings → Connectors) and an AI model. Flowark never writes to your
          tools. Log text is masked before it reaches the model.
        </div>
      )}
      <ErrorAlert error={update.error} />
      <StepActions onBack={onBack} onSave={() => persist(onSave)} onContinue={() => persist(onNext)} saved={saved && !update.isPending} saving={saving || update.isPending} />
    </div>
  );
}

function Row({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="row" style={{ justifyContent: 'space-between', padding: '5px 0', borderBottom: '1px solid var(--border)', flexWrap: 'nowrap', alignItems: 'flex-start' }}>
      <span className="muted">{label}</span>
      <span style={{ fontWeight: 500, textAlign: 'right' }}>{children}</span>
    </div>
  );
}

function StepSummary({ data, onEdit, onBack }: { data: SetupData; onEdit: (n: number) => void; onBack: () => void }) {
  const { product, productId } = useProduct();
  const state = useSetupState(productId);
  const complete = useCompleteSetup(productId);
  const envs = useEnvironments(productId).data ?? [];
  const tools = useTools(productId).data ?? [];
  const platforms = usePlatforms(productId).data ?? [];
  const systems = useSystems(productId, { size: 1 }).data;
  const workflows = useWorkflows(productId).data?.totalElements ?? 0;
  const teams = useEssentialSettings(productId).data?.teams ?? [];
  const fieldCount = rowsFromAttributes(product.attributes).length;

  const checks: Array<{ ok: boolean; text: string; to?: string; step?: number }> = [
    { ok: envs.length > 0, text: `Product named, with ${envs.length} environment(s) and ${teams.length} team(s)`, step: 2 },
    { ok: tools.length > 0, text: `${tools.length} tool(s) connected`, step: 4 },
    ...tools.flatMap((t) => {
      const missing = envs.filter((e) => !t.baseUrl && !(t.environments ?? []).some((u) => u.environmentId === e.id));
      return missing.length ? [{ ok: false, text: `${t.name} has no address for ${missing.map((e) => e.name).join(', ')}`, step: 4 }] : [];
    }),
    { ok: fieldCount > 0, text: fieldCount > 0 ? `${fieldCount} log field(s) confirmed` : 'No log fields yet. Links will search free text instead of the identifier field.', to: '/attributes' },
    ...(readsTools(product.investigationModeDefault)
      ? [{ ok: false, text: 'Check that Flowark finds each system\'s logs in your tools (Attributes & Tools, Check all systems)', to: '/attributes' }]
      : []),
    { ok: platforms.length > 0, text: `${platforms.length} platform(s) in use`, to: '/platforms' },
    { ok: (systems?.totalElements ?? 0) > 0, text: `${systems?.totalElements ?? 0} system(s) in the inventory`, to: '/systems' },
    { ok: true, text: workflows > 0 ? `${workflows} workflow(s) defined` : 'No workflows yet (optional). Investigations by identifier or system still work.', to: '/workflows' },
  ];

  return (
    <div className="stack">
      <div className="card">
        <h2 className="big">Review your setup</h2>
        <p className="lead" style={{ margin: 0 }}>
          Setup covers the product, its environments and its tools. Next, add your <Link to="/platforms">platforms</Link>,
          then <Link to="/systems">systems</Link>, then (optional) <Link to="/workflows">workflows</Link>: each page takes a
          form or JSON. A whole product, all of these included, can also be loaded as one JSON in step 1.
        </p>
      </div>
      <div className="card sheet">
        <div className="sheet-sec">
          <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Product</h2><button className="link-btn" onClick={() => onEdit(2)}>Edit</button></div>
          <Row label="Name">{data.productName}</Row>
                    <Row label="Environments">{envs.map((e) => e.label || e.name).join(', ') || 'None'}</Row>
          <Row label="Teams">{teams.join(', ') || 'None'}</Row>
        </div>
        <div className="sheet-sec">
          <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Mode</h2><button className="link-btn" onClick={() => onEdit(3)}>Edit</button></div>
          <Row label="Mode"><span className="badge ok">{modeLabel(product.investigationModeDefault)}</span></Row>
          <Row label="Data read by Flowark">{readsTools(product.investigationModeDefault) ? 'Logs and APM, read-only, through the connectors' : 'None'}</Row>
          <Row label="AI model">{readsTools(product.investigationModeDefault) ? 'Used to plan and summarise' : 'Not used'}</Row>
        </div>
        <div className="sheet-sec">
          <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Tools</h2><button className="link-btn" onClick={() => onEdit(4)}>Edit</button></div>
          {tools.length === 0 && <div className="muted">No tools yet.</div>}
          {tools.map((t) => <Row key={t.id} label={t.name}><span className="mono">{t.baseUrl ?? (t.environments ?? [])[0]?.baseUrl ?? ''}</span></Row>)}
        </div>
        <div className="sheet-sec">
          <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Attributes</h2><Link className="link-btn" to="/attributes">Open</Link></div>
          <Row label="Product fields">{fieldCount}</Row>
        </div>
        <div className="sheet-sec">
          <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Next: platforms and systems</h2><Link className="link-btn" to="/platforms">Open</Link></div>
          <Row label="Platforms">{platforms.length} ({platforms.filter((x) => x.ownerProductId != null).length} private)</Row>
          <Row label="Systems">{systems?.totalElements ?? 0}</Row>
        </div>
        <div className="sheet-sec">
          <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Next: workflows <span className="badge">optional</span></h2><Link className="link-btn" to="/workflows">Open</Link></div>
          <Row label="Workflows">{workflows}</Row>
        </div>
      </div>
      <div className="card">
        <h2>Readiness</h2>
        {checks.map((c, i) => (
          <div className="row" key={i} style={{ padding: '4px 0', flexWrap: 'nowrap' }}>
            <span className={`badge ${c.ok ? 'ok' : 'warn'}`}>{c.ok ? 'OK' : 'Check'}</span>
            <span style={{ flex: 1 }}>{c.text}</span>
            {!c.ok && c.step && <button className="link-btn" onClick={() => onEdit(c.step!)}>Fix</button>}
            {!c.ok && c.to && <Link to={c.to}>Open</Link>}
          </div>
        ))}
      </div>
      {state.data?.completed && <div className="alert ok">Setup is complete. Finishing again re-applies the tools above.</div>}
      {complete.isSuccess && <div className="alert ok">Setup applied.</div>}
      <ErrorAlert error={complete.error} />
      <div className="actions">
        <button onClick={onBack}>Back</button>
        <button className="primary" onClick={() => complete.mutate()} disabled={complete.isPending}>Finish setup</button>
      </div>
    </div>
  );
}

/** The wizard's own copy of the tools: name, vendor, category and an address (the default, or the first environment's). */
function toolSelections(list: ToolDto[]): SetupData['tools'] {
  return list
    .map((t) => ({ name: t.name, vendor: t.vendor, category: t.category, baseUrl: t.baseUrl ?? t.environments?.[0]?.baseUrl ?? '' }))
    .filter((t) => t.baseUrl);
}

export function SetupPage() {
  const { productId, product } = useProduct();
  const state = useSetupState(productId);
  const tools = useTools(productId);
  const save = useSaveSetupStep(productId);
  const [step, setStep] = useState(1);
  const [data, setData] = useState<SetupData | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [applied, setApplied] = useState(false);
  const [saved, setSaved] = useState(false);

  useEffect(() => {
    if (state.data && !data) {
      setData({ ...state.data.data, tools: state.data.data.tools ?? [] });
      // a wizard that was never started opens on the Load step; otherwise on the step reached
      setStep(state.data.completed ? LAST_STEP : Math.min(Math.max(state.data.currentStep, 1), LAST_STEP));
    }
  }, [state.data, data]);

  // After a product definition was applied, the wizard shows what it contains.
  useEffect(() => {
    if (loaded && data && tools.data && !tools.isFetching) {
      setData({ ...data, productName: product.name, tools: toolSelections(tools.data) });
      setLoaded(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [loaded, tools.data, tools.isFetching, product.name]);

  if (!data) return <div className="empty">Loading…</div>;

  // Progress is the furthest step reached: going back and forward again must not lower it. The attributes and summary
  // steps collect nothing for the wizard itself, so moving into the summary saves the last step.
  const furthest = state.data?.currentStep ?? 1;
  const persist = (to: number | null, d: SetupData = data) => {
    const saved_ = Math.max(to === LAST_STEP ? LAST_STEP : step, furthest);
    save.mutate({ step: saved_, data: d }, { onSuccess: () => { if (to !== null) { setStep(to); setSaved(false); } else setSaved(true); } });
  };
  const go = (to: number) => { setSaved(false); setStep(to); };

  return (
    <div>
      <PageHead title="Setup" />
      <p className="muted">Done once for the whole product. Reopen any time to change it.</p>
      <div className="stepper">
        {STEPS.map((s, i) => (
          <button key={s} className={`step${step === i + 1 ? ' active' : step > i + 1 ? ' done' : ''}`} onClick={() => go(i + 1)}>
            {i + 1}. {s}
          </button>
        ))}
      </div>
      <ErrorAlert error={save.error} />

      {step === 1 && (
        <StepLoad
          productId={productId}
          productName={product.name}
          applied={applied}
          onApplied={() => { setApplied(true); setLoaded(true); }}
          onSkip={() => go(2)}
          onContinue={() => go(2)}
        />
      )}
      {step === 2 && (
        <StepProduct
          data={data}
          setData={setData}
          onBack={() => go(1)}
          onSaved={(advance) => (advance ? persist(3) : persist(null))}
          saving={save.isPending}
        />
      )}
      {step === 3 && <StepMode onBack={() => go(2)} onSave={() => persist(null)} onNext={() => persist(4)} saved={saved} saving={save.isPending} />}
      {step === 4 && (
        <StepTools
          onBack={() => go(3)}
          saving={save.isPending}
          // The tools are ticked on the organization's list, so the wizard sends the ones the product uses now (fresh
          // from the server), not the list it opened with: a product set up by hand starts with none.
          onSaved={(advance) => {
            void tools.refetch().then((r) => {
              const d = { ...data, tools: toolSelections(r.data ?? []) };
              setData(d);
              persist(advance ? 5 : null, d);
            });
          }}
        />
      )}
      {step === 5 && <StepSummary data={data} onEdit={go} onBack={() => go(4)} />}
    </div>
  );
}
