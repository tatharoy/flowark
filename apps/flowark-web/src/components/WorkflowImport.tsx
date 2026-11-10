import { useRef, useState } from 'react';
import { useImportWorkflows, usePlatforms, usePreviewWorkflowImport, useWorkflowPrompt } from '../api/hooks';
import type { WorkflowImportPreview, WorkflowImportResult } from '../api/types';
import { ErrorAlert } from './common';

/** "Extract a workflow with AI": the prompt to run in the user's own AI tool, with a copy button. */
export function AiPromptCard({ productId }: { productId: number }) {
  const prompt = useWorkflowPrompt(productId);
  const [copied, setCopied] = useState(false);
  const copy = () => {
    navigator.clipboard.writeText(prompt.data?.prompt ?? '').then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    }).catch(() => undefined);
  };
  return (
    <div className="card">
      <h2 className="big">Extract a workflow with AI</h2>
      <p className="lead">
        Run this prompt in your enterprise AI to get the systems and connections of one workflow as JSON, then import it below.
        You can edit the result afterwards.
      </p>
      <div className="codebox">
        <button onClick={copy} disabled={!prompt.data}>{copied ? 'Copied!' : 'Copy prompt'}</button>
        <pre aria-label="AI prompt">{prompt.isLoading ? 'Loading…' : prompt.data?.prompt ?? 'The prompt could not be loaded.'}</pre>
      </div>
      <div className="muted small" style={{ marginTop: 8 }}>Add the workflow you want mapped at the end of the prompt. Run once per workflow.</div>
    </div>
  );
}

/** "Import workflow JSON": paste or upload, preview, then import; systems that are missing can be added on confirm. */
export function ImportWorkflowCard({ productId }: { productId: number }) {
  const platforms = usePlatforms(productId).data ?? [];
  const preview = usePreviewWorkflowImport(productId);
  const importer = useImportWorkflows(productId);
  const [text, setText] = useState('');
  const [result, setResult] = useState<WorkflowImportResult | null>(null);
  const [plan, setPlan] = useState<WorkflowImportPreview | null>(null);
  const [selected, setSelected] = useState<number[]>([]);
  const [platformId, setPlatformId] = useState('');
  const file = useRef<HTMLInputElement>(null);

  const missing = [...new Set((plan?.workflows ?? []).filter((w) => selected.includes(w.index)).flatMap((w) => w.missingSystems))];
  const run = (createMissingSystems: boolean) => {
    setResult(null);
    importer.mutate(
      { content: text, selectedIndexes: selected, createMissingSystems, ...(platformId ? { platformId: Number(platformId) } : {}) },
      { onSuccess: (r) => { setResult(r); setPlan(null); } },
    );
  };

  return (
    <div className="card stack">
      <h2 className="big">Import workflow JSON</h2>
      <p className="lead" style={{ margin: 0 }}>Paste the JSON from your AI, or upload it as a <span className="mono">.json</span> file.</p>
      <textarea aria-label="Workflow JSON" value={text} onChange={(e) => { setText(e.target.value); setPlan(null); setResult(null); }} placeholder='[{ "name": "Payment", "entryPoint": { … }, "systems": [ … ] }]' />
      <div className="row">
        <button onClick={() => file.current?.click()}>Upload JSON file</button>
        <input ref={file} type="file" accept=".json,application/json" aria-label="Upload workflow file" hidden onChange={async (e) => { const f = e.target.files?.[0]; if (f) setText(await f.text()); }} />
        <button
          className="primary"
          disabled={!text.trim() || preview.isPending}
          onClick={() => { setResult(null); preview.mutate({ content: text }, { onSuccess: (p) => { setPlan(p); setSelected(p.workflows.filter((w) => w.errors.length === 0).map((w) => w.index)); } }); }}
        >
          Preview import
        </button>
      </div>
      <ErrorAlert error={preview.error ?? importer.error} />

      {plan && (
        <div className="stack">
          <table>
            <thead><tr><th /><th>Workflow</th><th>Entry</th><th>Systems</th><th>Connections</th><th>Problems</th></tr></thead>
            <tbody>
              {plan.workflows.map((w) => (
                <tr key={w.index}>
                  <td>
                    <input type="checkbox" aria-label={`Import ${w.name ?? w.index}`} disabled={w.errors.length > 0} checked={selected.includes(w.index)}
                      onChange={(e) => setSelected(e.target.checked ? [...selected, w.index] : selected.filter((x) => x !== w.index))} />
                  </td>
                  <td>{w.name ?? '(no name)'}</td>
                  <td className="mono">{w.method} {w.endpoint}</td>
                  <td>{w.systemCount}</td>
                  <td>{w.connectionCount}</td>
                  <td className="small">{w.errors.map((e) => <div key={e} className="badge err">{e}</div>)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {missing.length > 0 && (
            <div className="alert warn" role="status">
              <strong>{missing.length} system{missing.length > 1 ? 's are' : ' is'} not in your inventory yet</strong>
              <div className="small">They will be added to Systems when you confirm, as type application and marked as needing review so someone can fill in their team, tools and details.</div>
              <div style={{ margin: '8px 0' }}>{missing.map((m) => <span key={m} className="chip">{m}</span>)}</div>
              <label className="inline-check small">Platform for the new systems
                <select aria-label="Platform for new systems" value={platformId} onChange={(e) => setPlatformId(e.target.value)} style={{ width: 'auto' }}>
                  <option value="">Unspecified (created for you)</option>
                  {platforms.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
                </select>
              </label>
              <div className="row" style={{ marginTop: 8 }}>
                <button className="primary" disabled={importer.isPending || selected.length === 0} onClick={() => run(true)}>Confirm import and add systems</button>
                <button onClick={() => setPlan(null)}>Cancel</button>
              </div>
            </div>
          )}
          {missing.length === 0 && (
            <div className="row">
              <button className="primary" disabled={importer.isPending || selected.length === 0} onClick={() => run(false)}>Import {selected.length} workflow(s)</button>
            </div>
          )}
        </div>
      )}

      {result && (
        <div className="alert ok" role="status">
          Imported {result.created.length} workflow(s)
          {result.createdSystems.length > 0 && <> and added {result.createdSystems.length} system(s) for review: {result.createdSystems.join(', ')}</>}.
          {result.rejected.length > 0 && <> {result.rejected.length} could not be imported: {result.rejected.map((r) => `${r.name} (${r.errors.join('; ') || 'unknown systems'})`).join(', ')}.</>}
        </div>
      )}
    </div>
  );
}
