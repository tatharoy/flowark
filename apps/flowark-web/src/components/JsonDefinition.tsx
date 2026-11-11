import { useEffect, useRef, useState } from 'react';
import { useAllDefinitions, useApplyDefinition, useItemDefinition, useValidateDefinition } from '../api/hooks';
import type { DefinitionPreview, PlatformDto } from '../api/types';
import { ErrorAlert } from './common';
import { SchemaDrawer } from './SchemaDrawer';

const ACTION_TONE = { create: 'ok', update: 'info', unchanged: '', delete: 'err' } as const;

/** What Validate, Dry run or Apply found: errors, then one line per item (create, update, unchanged, delete) with what changes. */
export function DefinitionPreviewView({ preview, applyLabel = 'Apply' }: { preview: DefinitionPreview; applyLabel?: string }) {
  return (
    <div className="editor stack" aria-label="Validation result">
      {preview.errors.length > 0 ? (
        <div className="alert err" role="alert">
          <strong>Not valid, nothing will change.</strong>
          <ul style={{ margin: '6px 0 0' }}>{preview.errors.map((e) => <li key={e}>{e}</li>)}</ul>
        </div>
      ) : (
        <div className="alert ok">
          {preview.applied ? 'Applied.' : preview.dryRun ? 'Dry run: this is what Apply would do. Nothing was changed.' : `Valid. Nothing is saved until you press ${applyLabel}.`}
          {preview.mode === 'sync' && !preview.applied && preview.items.some((i) => i.action === 'delete') && <> Items marked delete are removed because the document does not mention them.</>}
        </div>
      )}
      {preview.items.length > 0 && (
        <table>
          <thead><tr><th>Name</th><th>Action</th><th>Changes</th></tr></thead>
          <tbody>
            {preview.items.map((it, i) => (
              <tr key={`${it.name}-${i}`}>
                <td style={{ fontWeight: 600 }}>{it.name}</td>
                <td><span className={`badge ${ACTION_TONE[it.action]}`}>{it.action}</span></td>
                <td className="small">{it.changes.length ? it.changes.join(' · ') : <span className="muted">{it.action === 'create' ? 'new' : 'none'}</span>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  );
}

/** Shared body of Upload JSON and Edit as JSON: text, file, Validate, Apply. Apply needs a passing Validate of this exact text. */
function JsonPanel({ label, title, hint, base, scope, id, initial, platforms, applyLabel, onDone, schemaDef }: {
  schemaDef?: 'platform' | 'system' | 'workflow';
  label: string;
  title: string;
  hint: React.ReactNode;
  base: string;
  scope: readonly unknown[];
  id?: number;
  initial?: string;
  platforms?: PlatformDto[];
  applyLabel: string;
  onDone: () => void;
}) {
  const validate = useValidateDefinition(base, id);
  const apply = useApplyDefinition(base, scope, id);
  const [text, setText] = useState(initial ?? '');
  const [checked, setChecked] = useState<{ text: string; preview: DefinitionPreview } | null>(null);
  const [platformId, setPlatformId] = useState('');
  const [showSchema, setShowSchema] = useState(false);
  const file = useRef<HTMLInputElement>(null);
  useEffect(() => { if (initial !== undefined && !text) setText(initial); }, [initial, text]);

  const edit = (v: string) => { setText(v); apply.reset(); };
  const current = checked && checked.text === text ? checked.preview : null;
  const missing = current?.missingSystems ?? [];
  const ready = !!current && current.valid && (missing.length === 0 || !!platformId);
  const run = () => validate.mutate({ content: text }, { onSuccess: (p) => setChecked({ text, preview: p }) });
  const save = () => apply.mutate(
    { content: text, ...(missing.length ? { createMissingSystems: true, platformId: Number(platformId) } : {}) },
    { onSuccess: (p) => setChecked({ text, preview: p }) },
  );

  return (
    <div className="card stack" aria-label={label}>
      <h2>{title}</h2>
      <p className="muted small" style={{ margin: 0 }}>
        {hint}{schemaDef && <>{' '}<button className="link-btn" onClick={() => setShowSchema(true)}>How is the JSON formatted?</button></>}
      </p>
      {showSchema && schemaDef && <SchemaDrawer def={schemaDef} onClose={() => setShowSchema(false)} />}
      <textarea aria-label={`${label} text`} className="mono" rows={16} value={text} onChange={(e) => edit(e.target.value)} spellCheck={false} />
      <div className="row">
        <button onClick={() => file.current?.click()}>Upload JSON file</button>
        <input ref={file} type="file" accept=".json,application/json" aria-label={`${label} file`} hidden
          onChange={async (e) => { const f = e.target.files?.[0]; if (f) edit(await f.text()); e.target.value = ''; }} />
        <button className="primary" disabled={!text.trim() || validate.isPending} onClick={run}>Validate</button>
        {checked && checked.text !== text && <span className="muted small">Changed since the last Validate.</span>}
      </div>
      <ErrorAlert error={validate.error} />
      {current && <DefinitionPreviewView preview={current} applyLabel={applyLabel} />}
      {missing.length > 0 && !current?.applied && (
        <div className="alert warn">
          Not in the inventory yet: <strong>{missing.join(', ')}</strong>. They are created on this platform, marked for review:
          <div className="row" style={{ marginTop: 6 }}>
            <select aria-label="Platform for new systems" value={platformId} onChange={(e) => setPlatformId(e.target.value)}>
              <option value="">— platform —</option>
              {(platforms ?? []).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>
          </div>
        </div>
      )}
      <ErrorAlert error={apply.error} />
      <div className="actions">
        {apply.isSuccess && <span className="badge ok" role="status" style={{ alignSelf: 'center' }}>Saved</span>}
        <button onClick={onDone}>Close</button>
        <button className="primary" onClick={save} disabled={!ready || apply.isPending || !!current?.applied}>{applyLabel}</button>
      </div>
    </div>
  );
}

/**
 * All items of one kind as one JSON document, laid out like the product definition (Setup step 1): load the current
 * definition, paste or upload, choose merge or sync, then Validate, Dry run or Apply. Applying is one transaction.
 */
export function JsonUploadCard({ kind, schemaDef, scopeNote, base, scope, platforms, onDone }: {
  /** Shown in texts, for example "system" or "private platform". */
  kind: string;
  /** The product schema object the items follow: platform, system or workflow. */
  schemaDef: 'platform' | 'system' | 'workflow';
  /** What the list covers, for example "All of this product's systems". */
  scopeNote: string;
  base: string;
  scope: readonly unknown[];
  platforms?: PlatformDto[];
  onDone: () => void;
}) {
  const current = useAllDefinitions(base);
  const validate = useValidateDefinition(base);
  const apply = useApplyDefinition(base, scope);
  const [text, setText] = useState('');
  const [mode, setMode] = useState<'merge' | 'sync'>('merge');
  const [prune, setPrune] = useState(false);
  const [result, setResult] = useState<DefinitionPreview | null>(null);
  const [platformId, setPlatformId] = useState('');
  const [showSchema, setShowSchema] = useState(false);
  const file = useRef<HTMLInputElement>(null);
  const Kind = kind.charAt(0).toUpperCase() + kind.slice(1);
  const missing = result?.missingSystems ?? [];
  const body = () => ({ content: text, mode, ...(missing.length && platformId ? { createMissingSystems: true, platformId: Number(platformId) } : {}) });
  const edit = (v: string) => { setText(v); setResult(null); };
  const load = async () => { const r = await current.refetch(); if (r.data) edit(JSON.stringify(r.data, null, 2)); };
  const run = (dryRun: boolean) => {
    setResult(null);
    apply.mutate({ ...body(), dryRun, prune }, { onSuccess: setResult });
  };

  return (
    <div className="stack">
      <div className="card stack" aria-label={`${Kind} definition`}>
        <h2>{Kind} definition</h2>
        <p className="muted small" style={{ margin: 0 }}>
          {scopeNote} as one JSON list (one object is fine too). Paste it, upload a file or load the current one, then validate,
          dry run or apply. Applying is one transaction.{' '}
          <button className="link-btn" onClick={() => setShowSchema(true)}>How is the JSON formatted?</button>
        </p>
        <div className="row">
          <button onClick={load} disabled={current.isFetching}>Load current definition</button>
          <button onClick={() => file.current?.click()}>Upload .json</button>
          <input ref={file} type="file" accept=".json,application/json" aria-label={`Upload ${kind} definition file`} hidden
            onChange={async (e) => { const f = e.target.files?.[0]; if (f) edit(await f.text()); e.target.value = ''; }} />
          <label className="inline-check">
            Mode
            <select aria-label="Mode" value={mode} onChange={(e) => { setMode(e.target.value as 'merge' | 'sync'); setResult(null); }} style={{ width: 'auto' }}>
              <option value="merge">merge (keep what is not mentioned)</option>
              <option value="sync">sync (remove what is not mentioned)</option>
            </select>
          </label>
          {mode === 'sync' && (
            <label className="inline-check"><input type="checkbox" checked={prune} onChange={(e) => setPrune(e.target.checked)} /> I understand items not in the document will be deleted</label>
          )}
        </div>
        <textarea aria-label={`${Kind} definition JSON`} className="mono" value={text} onChange={(e) => edit(e.target.value)} style={{ minHeight: 240 }} spellCheck={false}
          placeholder={`[ { "name": "…" } ]`} />
        <ErrorAlert error={current.error ?? validate.error ?? apply.error} />
        {missing.length > 0 && !result?.applied && (
          <div className="alert warn">
            Not in the inventory yet: <strong>{missing.join(', ')}</strong>. Choose a platform to create them on (marked for review), then Apply:
            <div className="row" style={{ marginTop: 6 }}>
              <select aria-label="Platform for new systems" value={platformId} onChange={(e) => setPlatformId(e.target.value)}>
                <option value="">— platform —</option>
                {(platforms ?? []).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
              </select>
            </div>
          </div>
        )}
        <div className="row">
          <button disabled={!text.trim() || validate.isPending} onClick={() => { setResult(null); validate.mutate(body(), { onSuccess: setResult }); }}>Validate</button>
          <button disabled={!text.trim() || apply.isPending} onClick={() => run(true)}>Dry run</button>
          <button className="primary" disabled={!text.trim() || apply.isPending || (mode === 'sync' && !prune) || (missing.length > 0 && !platformId)} onClick={() => run(false)}>Apply</button>
          <span className="spacer" style={{ flex: 1 }} />
          <button onClick={onDone}>Close</button>
        </div>
      </div>
      {result && <div className="card"><DefinitionPreviewView preview={result} /></div>}
      {showSchema && <SchemaDrawer def={schemaDef} onClose={() => setShowSchema(false)} />}
    </div>
  );
}

/** One existing item as JSON: edit, Validate, Save. The item keeps its id, so it can also be renamed here. */
export function JsonItemEditor({ kind, name, base, scope, id, platforms, onDone, schemaDef }: {
  schemaDef?: 'platform' | 'system' | 'workflow';
  kind: string;
  name: string;
  base: string;
  scope: readonly unknown[];
  id: number;
  platforms?: PlatformDto[];
  onDone: () => void;
}) {
  const definition = useItemDefinition(base, id);
  if (definition.error) return <ErrorAlert error={definition.error} />;
  if (!definition.data) return <div className="card muted">Loading {name}…</div>;
  return (
    <JsonPanel
      key={id}
      label={`Edit ${kind} JSON`}
      title={`Edit ${name} as JSON`}
      hint={<>This is the {kind} as it is saved now, with names instead of ids. Change it, Validate, then Save.</>}
      base={base}
      scope={scope}
      id={id}
      initial={JSON.stringify(definition.data, null, 2)}
      platforms={platforms}
      applyLabel="Save"
      schemaDef={schemaDef}
      onDone={onDone}
    />
  );
}
