import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import type { QueryRun } from './api';
import { queryBlanks } from './convert';
import { TestValues, firstValues, useConvert } from './QueryForm';
import { usePrompts, useSavePrompt } from './promptApi';
import { TEXT_MAX, type PromptDto, type Values } from './prompts';

const rowsText = (n: number) => `${n} row${n === 1 ? '' : 's'}`;

function EditQuery({ productId, prompt, systems, onSaved, onCancel }: { productId: number; prompt: PromptDto; systems: string[]; onSaved: () => void; onCancel: () => void }) {
  const [query, setQuery] = useState(prompt.query ?? '');
  const [values, setValues] = useState<Values>(firstValues(systems));
  const [works, setWorks] = useState<{ query: string; rows: number } | null>(null);
  const [text, setText] = useState<string | null>(null);  // new words; null keeps the ones it has
  const save = useSavePrompt(productId);
  const reword = useConvert(productId);
  const test = useMutation({
    mutationFn: () => api.post<{ rows: number }>(`/products/${productId}/prompts/test`, { tool: 'dynatrace', query, values }),
    onSuccess: ({ rows }) => setWorks({ query, rows }),
  });
  const blanks = queryBlanks(query);
  const tested = works?.query === query;
  const change = (q: string) => { setQuery(q); test.reset(); save.reset(); };
  return (
    <div className="stack">
      <p className="small muted" style={{ margin: 0 }}>For the prompt <b>{prompt.name}</b>. A change applies to everyone who uses this product.</p>
      <label className="field">Dynatrace query<textarea className="query" value={query} autoFocus spellCheck={false} onChange={(e) => change(e.target.value)} /></label>
      <TestValues blanks={blanks} systems={systems} values={values} onChange={setValues} />
      <div className="row">
        <button type="button" disabled={!query.trim() || test.isPending || !blanks.every((b) => values[b]?.trim())} onClick={() => test.mutate()}>{test.isPending ? 'Testing…' : 'Run test'}</button>
        {tested && (works.rows ? <span className="small prompt-saved" role="status">Works, {rowsText(works.rows)}</span> : <span className="small query-empty" role="status">It runs, but found nothing. Try another value to be sure.</span>)}
      </div>
      <ErrorAlert error={test.error ?? save.error ?? reword.error} />
      {tested && (
        <fieldset className="words-fit">
          <legend>Do these words still fit?</legend>
          {text === null ? <p className="note" style={{ margin: 0 }}>{prompt.text}</p>
            : <textarea className="words" aria-label="Prompt" value={text} maxLength={TEXT_MAX} onChange={(e) => setText(e.target.value)} />}
          <label className="inline-check"><input type="radio" name="fit" checked={text === null} onChange={() => setText(null)} /> Yes, keep them</label>
          <label className="inline-check"><input type="radio" name="fit" checked={text !== null} onChange={() => reword.mutate({ query }, { onSuccess: (c) => setText(c.text) })} /> Suggest new words</label>
        </fieldset>
      )}
      <div className="row">
        {prompt.previousQuery && prompt.previousQuery !== query && <button type="button" onClick={() => change(prompt.previousQuery!)}>Restore previous query</button>}
        <span style={{ flex: 1 }} />
        <button type="button" onClick={onCancel}>Cancel</button>
        <button type="button" className="primary" title={tested ? undefined : 'Run the test first'} disabled={!tested || save.isPending} onClick={() => save.mutate({ ...prompt, query, text: text ?? prompt.text }, { onSuccess: onSaved })}>Save</button>
      </div>
    </div>
  );
}

/** Design: the native query behind a prompt, to debug and fix it. `run`: what ran for the answer on screen. Never any rows. */
export function QueryDrawer({ productId, promptId, run, link, systems, edit = false, onClose }: {
  productId: number; promptId: number; run?: QueryRun; link?: string; systems: string[]; edit?: boolean; onClose: (saved: boolean) => void;
}) {
  const prompt = usePrompts(productId).data?.find((p) => p.id === promptId);
  const [editing, setEditing] = useState(edit);
  const [copied, setCopied] = useState(false);
  const query = run?.query ?? prompt?.query ?? '';
  const title = editing ? 'Edit query' : 'Query behind the prompt';
  const copy = () => void navigator.clipboard?.writeText(query).then(() => setCopied(true), () => setCopied(false));
  return (
    <>
      <div className="drawer-backdrop" onClick={() => onClose(false)} />
      <aside className="drawer" aria-label={title}>
        <div className="row" style={{ justifyContent: 'space-between', marginBottom: 12 }}>
          <h2 style={{ margin: 0, fontSize: 16 }}>{title}</h2>
          <button className="icon-btn" onClick={() => onClose(false)} title="Close">✕</button>
        </div>
        {!prompt ? <div className="empty">This prompt no longer exists.</div>
          : editing ? <EditQuery productId={productId} prompt={prompt} systems={systems} onSaved={() => onClose(true)} onCancel={() => (edit ? onClose(false) : setEditing(false))} />
            : (
              <div className="stack">
                <div><b>{prompt.name}</b><div className="small muted">{run ? (run.error ? 'Dynatrace, did not work' : `Dynatrace, ran in ${(run.durationMs / 1000).toFixed(1)} s, ${rowsText(run.rows)}`) : 'Dynatrace. The blanks are filled in when someone asks.'}</div></div>
                {run?.error && <div className="alert err" role="alert" style={{ margin: 0 }}>{run.error}</div>}
                <pre className="native" data-testid="native-query">{query}</pre>
                <div className="row">
                  <button type="button" onClick={copy}>{copied ? 'Copied' : 'Copy'}</button>
                  {link && <a className="btn" href={link} target="_blank" rel="noreferrer">Open in Dynatrace</a>}
                  <span style={{ flex: 1 }} />
                  <button type="button" className="primary" onClick={() => setEditing(true)}>Edit query</button>
                </div>
              </div>
            )}
      </aside>
    </>
  );
}
