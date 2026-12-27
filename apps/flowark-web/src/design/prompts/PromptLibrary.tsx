import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { ApiError, api } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { useConfirm } from '../../components/ConfirmDialog';
import { queryBlanks, type Choice, type Choices, type Converted } from './convert';
import { promptsKey, usePrompts, useSavePrompt, type PromptChange } from './promptApi';
import { QueryDrawer } from './QueryDrawer';
import { QueryForm, useConvert } from './QueryForm';
import { BLANK_LABELS, NAME_MAX, TEXT_MAX, parts, type Blank, type PromptDto } from './prompts';

type Draft = PromptChange & { converted?: Converted };

/** A prompt as people read it: its blanks stand out. */
export function PromptText({ text }: { text: string }) {
  return <>{parts(text).map((x, i) => ('blank' in x ? <span key={i} className="blank">{BLANK_LABELS[x.blank]}</span> : <span key={i}>{x.words}</span>))}</>;
}

const BLANKS: Array<[Blank, string]> = [['workflow', 'Workflow'], ['system', 'System'], ['id', 'Id'], ['correlationId', 'Correlation id']];

const CHOICES: Record<Choice, string> = { system: 'Choose a system', id: 'Type an id', correlationId: 'Type a correlation id', fixed: 'Keep fixed' };

/** What the query does and which of its values are asked for, for the person who knows the query to check. */
function QueryReview({ converted, onChoose, busy }: { converted: Converted; onChoose: (value: string, choice: Choice) => void; busy: boolean }) {
  return (
    <>
      <div className="alert ok" role="status" style={{ margin: 0 }}><b>The query works.</b> This is what it does:</div>
      <ol className="query-steps" data-testid="query-steps">{converted.steps.map((s, i) => <li key={i}>{s}</li>)}</ol>
      {converted.values.length > 0 && (
        <table className="query-values">
          <thead><tr><th>Value in the query</th><th>When someone asks</th></tr></thead>
          <tbody>
            {converted.values.map((v) => (
              <tr key={v.value}>
                <td><code>{v.value}</code></td>
                <td>{v.options.length === 1 ? <span className="muted small">Stays fixed</span> : <select aria-label={`When someone asks: ${v.value}`} value={v.choice} disabled={busy} onChange={(e) => onChoose(v.value, e.target.value as Choice)}>{v.options.map((o) => <option key={o} value={o}>{CHOICES[o]}</option>)}</select>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {converted.notes.length > 0 && <ul className="small muted query-notes">{converted.notes.map((n) => <li key={n}>{n}</li>)}</ul>}
    </>
  );
}

function PromptForm({ productId, draft, onSaved, onCancel, onTry, onEditQuery }: { productId: number; draft: Draft; onSaved: () => void; onCancel: () => void; onEditQuery: (d: Draft) => void; onTry: (text: string) => void }) {
  const prompts = usePrompts(productId);
  const save = useSavePrompt(productId);
  const [form, setForm] = useState(draft);
  const reword = useConvert(productId);
  const [other, setOther] = useState(false);
  const [checked, setChecked] = useState(false);
  const blanks: Array<[Blank, string]> = form.query ? queryBlanks(form.query).map((b) => [b, BLANK_LABELS[b][0].toUpperCase() + BLANK_LABELS[b].slice(1)]) : BLANKS;
  const box = useRef<HTMLTextAreaElement>(null);
  const conflict = save.error instanceof ApiError && save.error.status === 409;
  const theirs = conflict ? prompts.data?.find((p) => p.id === form.id) : undefined;
  const set = (patch: Partial<Draft>) => setForm((f) => ({ ...f, ...patch }));
  const add = (blank: Blank) => {
    const at = box.current?.selectionStart ?? form.text.length;
    const end = box.current?.selectionEnd ?? at;
    set({ text: `${form.text.slice(0, at)}{${blank}}${form.text.slice(end)}` });
    box.current?.focus();
  };
  const redo = (again: boolean, change: Choices = {}) => {
    const choices = { ...Object.fromEntries(form.converted!.values.map((v) => [v.value, v.choice])), ...change };
    reword.mutate({ query: form.converted!.source, again, choices }, { onSuccess: (converted) => { set({ converted, text: converted.text, query: converted.query }); setOther(again); setChecked(false); } });
  };
  const submit = (version = form.version) => save.mutate({ ...form, version }, { onSuccess: onSaved });
  const incomplete = !form.name.trim() || !form.text.trim() || (!!form.converted && !checked);
  return (
    <div className="stack">
      {conflict && theirs && (
        <div className="alert warn" role="alert" data-testid="prompt-conflict">
          <b>Someone changed this prompt while you were editing.</b> Theirs: &quot;<PromptText text={theirs.text} />&quot;
        </div>
      )}
      {!conflict && <ErrorAlert error={save.error} />}
      {form.converted && <QueryReview converted={form.converted} busy={reword.isPending} onChoose={(value, choice) => redo(other, { [value]: choice })} />}
      <label className="field">Name<input autoFocus={!form.converted} value={form.name} maxLength={NAME_MAX} onChange={(e) => set({ name: e.target.value })} /></label>
      <label className="field">Prompt<textarea ref={box} className="words" value={form.text} maxLength={TEXT_MAX} onChange={(e) => set({ text: e.target.value })} /></label>
      <div className="row">
        {blanks.length > 0 && <span className="muted small">Add a blank to choose when asking:</span>}
        {blanks.map(([b, label]) => <button key={b} type="button" className="small" onClick={() => add(b)}>{label}</button>)}
      </div>
      {form.text.trim() && <div className="note"><b>How it will look:</b> <PromptText text={form.text} /></div>}
      {form.query && <p className="small muted" style={{ margin: "8px 0 0" }}>This prompt runs a saved Dynatrace query. Changing the words does not change what it checks.</p>}
      <label className="inline-check"><input type="checkbox" checked={form.favorite} onChange={(e) => set({ favorite: e.target.checked })} /> Show in favorites</label>
      {form.converted && <label className="inline-check"><input type="checkbox" checked={checked} onChange={(e) => setChecked(e.target.checked)} /> I checked that this describes the query correctly</label>}
      <div className="row">
        {form.query ? (
          <>
            <button type="button" onClick={() => onEditQuery(form)}>{form.converted ? 'Edit query' : 'Show query'}</button>
            {form.converted && <button type="button" disabled={reword.isPending} onClick={() => redo(!other)}>Convert again</button>}
          </>
        ) : <button type="button" disabled={!form.text.trim()} onClick={() => onTry(form.text)}>Try it</button>}
        <span style={{ flex: 1 }} />
        {theirs
          ? <><button type="button" onClick={() => { save.reset(); setForm({ ...theirs }); }}>Use theirs</button><button type="button" className="primary" onClick={() => submit(theirs.version)}>Save mine</button></>
          : <><button type="button" onClick={onCancel}>Cancel</button><button type="button" className="primary" disabled={incomplete || save.isPending} onClick={() => submit()}>Save</button></>}
      </div>
    </div>
  );
}

/**
 * Design: the product's prompt library. Everyone who opens the product sees, edits and stars the same prompts.
 * With `start` it opens on a new prompt made from a question, and Save or Cancel goes back to that question.
 */
export function PromptLibrary({ productId, systems, start, onUse, onSaved, onClose }: { productId: number; systems: string[]; start?: string; onUse: (text: string) => void; onSaved?: () => void; onClose: () => void }) {
  const prompts = usePrompts(productId);
  const save = useSavePrompt(productId);
  const client = useQueryClient();
  const confirm = useConfirm();
  const [find, setFind] = useState('');
  const [draft, setDraft] = useState<Draft | null>(start === undefined ? null : { name: '', text: start, favorite: true });
  const [querying, setQuerying] = useState<Draft | null>(null);  // the step where a query is typed
  const [showing, setShowing] = useState<number | null>(null);  // the saved prompt whose query is open
  const remove = useMutation({
    mutationFn: (p: PromptDto) => api.del(`/products/${productId}/prompts/${p.id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: promptsKey(productId) }),
  });
  const ask = async (p: PromptDto) => {
    const ok = p.builtIn
      ? await confirm({ title: `Reset "${p.name}"?`, body: 'Flowark’s original text comes back for everyone who uses this product.', confirmLabel: 'Reset prompt' })
      : await confirm({ title: `Delete "${p.name}"?`, body: 'Everyone who uses this product loses it. It can’t be brought back.', confirmLabel: 'Delete prompt', danger: true });
    if (ok) remove.mutate(p);
  };
  const hits = (prompts.data ?? []).filter((p) => `${p.name} ${p.text}`.toLowerCase().includes(find.trim().toLowerCase()));
  const title = querying ? 'New prompt from a query' : draft ? (draft.id ? 'Edit prompt' : 'New prompt') : 'Prompt library';
  if (showing !== null) return <QueryDrawer productId={productId} promptId={showing} systems={systems} onClose={() => { setShowing(null); setDraft(null); }} />;
  return (
    <>
      <div className="drawer-backdrop" onClick={onClose} />
      <aside className="drawer" aria-label={title}>
        <div className="row" style={{ justifyContent: 'space-between', marginBottom: 12 }}>
          <h2 style={{ margin: 0, fontSize: 16 }}>{title}</h2>
          <button className="icon-btn" onClick={onClose} title="Close">✕</button>
        </div>
        {querying ? (
          <QueryForm productId={productId} query={querying.converted?.source ?? ''} systems={systems}
            onConverted={(converted) => { setDraft({ ...querying, name: querying.name || converted.name, text: converted.text, query: converted.query, converted }); setQuerying(null); }}
            onCancel={() => { if (querying.query) setDraft(querying); setQuerying(null); }} />
        ) : draft ? <PromptForm productId={productId} draft={draft} onEditQuery={(d) => { if (d.converted) { setDraft(null); setQuerying(d); } else setShowing(d.id!); }} onSaved={start === undefined ? () => setDraft(null) : () => { onSaved?.(); onClose(); }} onCancel={start === undefined ? () => setDraft(null) : onClose} onTry={onUse} /> : (
          <>
            <input aria-label="Search prompts" placeholder="Search prompts…" value={find} onChange={(e) => setFind(e.target.value)} />
            <div className="row" style={{ marginTop: 10 }}>
              <button className="primary" style={{ whiteSpace: 'nowrap' }} onClick={() => setDraft({ name: '', text: '', favorite: true })}>+ New prompt</button>
              <button onClick={() => setQuerying({ name: '', text: '', favorite: true })}>+ From a query</button>
            </div>
            <ErrorAlert error={prompts.error ?? save.error ?? remove.error} />
            {prompts.data && hits.length === 0 && <div className="empty">No prompt matches.</div>}
            {hits.map((p) => (
              <div className="prow" key={p.id} data-testid={`prompt-${p.name}`}>
                <button className="star" aria-pressed={p.favorite} title={p.favorite ? 'Remove from favorites' : 'Add to favorites'} onClick={() => save.mutate({ ...p, favorite: !p.favorite })}>{p.favorite ? '★' : '☆'}</button>
                <div>
                  <b>{p.name}</b>{p.builtIn && <> <span className="badge">{p.changed ? 'Built in, changed' : 'Built in'}</span></>}{p.query && <> <span className="badge">From a query</span></>}
                  <p><PromptText text={p.text} /></p>
                </div>
                <button className="small" onClick={() => onUse(p.text)}>Use</button>
                <button className="small" onClick={() => setDraft({ ...p })}>Edit</button>
                {p.builtIn ? p.changed && <button className="small" onClick={() => void ask(p)}>Reset to original</button> : <button className="small" onClick={() => void ask(p)}>Delete</button>}
              </div>
            ))}
          </>
        )}
      </aside>
    </>
  );
}
