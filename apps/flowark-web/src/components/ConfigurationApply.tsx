import { useRef, useState, type ReactNode } from 'react';
import { useApplyConfiguration, useConfiguration, useValidateConfiguration } from '../api/hooks';
import type { ConfigurationPlan } from '../api/types';
import { ErrorAlert } from './common';
import { PlanViewer } from './PlanViewer';
import { SchemaDrawer } from './SchemaDrawer';

/**
 * Paste, upload or export the product definition JSON, then validate, dry-run or apply it. Used by Setup (step 1) and
 * Settings, Configuration.
 */
export function ConfigurationApply({ productId, title = 'Product definition', lead, onApplied }: {
  productId: number;
  title?: ReactNode;
  /** Replaces the sentence under the title; the link to the format stays. */
  lead?: ReactNode;
  onApplied?: () => void;
}) {
  const config = useConfiguration(productId);
  const validate = useValidateConfiguration(productId);
  const apply = useApplyConfiguration(productId);
  const [text, setText] = useState('');
  const [mode, setMode] = useState<'merge' | 'sync'>('merge');
  const [prune, setPrune] = useState(false);
  const [plan, setPlan] = useState<ConfigurationPlan | null>(null);
  const [showSchema, setShowSchema] = useState(false);
  const file = useRef<HTMLInputElement>(null);
  const error = validate.error ?? apply.error;

  const run = (dryRun: boolean) => {
    setPlan(null);
    apply.mutate({ document: text, mode, dryRun, prune }, {
      onSuccess: (p) => { setPlan(p); if (p.applied) onApplied?.(); },
    });
  };
  const upload = async (f?: File) => { if (f) setText(await f.text()); };

  return (
    <div className="stack">
      <div className="card stack">
        <h2>{title}</h2>
        <p className="muted small" style={{ margin: 0 }}>
          {lead ?? <>The whole product (environments, tools, platforms, systems, workflows) as one JSON document. Paste it, upload a
          file or export the current one, then validate, dry run or apply. Applying is one transaction.</>}{' '}
          <button className="link-btn" onClick={() => setShowSchema(true)}>How is the JSON formatted?</button>
        </p>
        <div className="row">
          <button onClick={() => setText(JSON.stringify(config.data ?? {}, null, 2))} disabled={!config.data}>Load current definition</button>
          <button onClick={() => file.current?.click()}>Upload .json</button>
          <input ref={file} type="file" accept=".json,application/json" aria-label="Upload definition file" hidden onChange={(e) => upload(e.target.files?.[0])} />
          <label className="inline-check">
            Mode
            <select aria-label="Mode" value={mode} onChange={(e) => setMode(e.target.value as 'merge' | 'sync')} style={{ width: 'auto' }}>
              <option value="merge">merge (keep what is not mentioned)</option>
              <option value="sync">sync (remove what is not mentioned)</option>
            </select>
          </label>
          {mode === 'sync' && (
            <label className="inline-check"><input type="checkbox" checked={prune} onChange={(e) => setPrune(e.target.checked)} /> I understand items not in the document will be deleted</label>
          )}
        </div>
        <textarea aria-label="Definition JSON" value={text} onChange={(e) => setText(e.target.value)} style={{ minHeight: 240 }} placeholder='{ "version": "flowark/v1", "product": "…" }' />
        <ErrorAlert error={error} />
        <div className="row">
          <button disabled={!text.trim() || validate.isPending} onClick={() => { setPlan(null); validate.mutate({ document: text, mode }, { onSuccess: setPlan }); }}>Validate</button>
          <button disabled={!text.trim() || apply.isPending} onClick={() => run(true)}>Dry run</button>
          <button className="primary" disabled={!text.trim() || apply.isPending || (mode === 'sync' && !prune)} onClick={() => run(false)}>Apply</button>
        </div>
      </div>
      {plan && <div className="card"><PlanViewer plan={plan} /></div>}
      {showSchema && <SchemaDrawer onClose={() => setShowSchema(false)} />}
    </div>
  );
}
