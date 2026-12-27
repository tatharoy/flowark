import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { EXAMPLE_QUERY, JOINED_QUERY, queryBlanks, type Choices, type Converted } from './convert';
import { BLANK_LABELS, type Blank, type Values } from './prompts';

/** Runs the query once and writes the steps and the words; nothing is saved. */
export const useConvert = (productId: number) => useMutation({
  mutationFn: (x: { query: string; again?: boolean; choices?: Choices }) => api.post<Converted>(`/products/${productId}/prompts/convert`, { tool: 'dynatrace', ...x }),
});

/** A value for each blank of a query, to run it with. */
export function TestValues({ blanks, systems, values, onChange }: { blanks: Blank[]; systems: string[]; values: Values; onChange: (v: Values) => void }) {
  if (!blanks.length) return null;
  return (
    <div className="row">
      <span className="muted small">Test it with:</span>
      {blanks.map((b) => (b.startsWith('system')
        ? <select key={b} aria-label={`Test ${BLANK_LABELS[b]}`} value={values[b]} onChange={(e) => onChange({ ...values, [b]: e.target.value })}>{systems.map((s) => <option key={s}>{s}</option>)}</select>
        : <input key={b} aria-label={`Test ${BLANK_LABELS[b]}`} placeholder={`type ${b === 'id' ? 'an' : 'a'} ${BLANK_LABELS[b]}`} value={values[b] ?? ''} onChange={(e) => onChange({ ...values, [b]: e.target.value })} />))}
    </div>
  );
}
export const firstValues = (systems: string[]): Values => ({ system: systems[0], system2: systems[1] ?? systems[0], system3: systems[2] ?? systems[0] });

/** Design: the first step of a prompt made from a query. It never shows what the query returned, only whether it works. */
export function QueryForm({ productId, query: start, systems, onConverted, onCancel }: {
  productId: number; query: string; systems: string[]; onConverted: (c: Converted) => void; onCancel: () => void;
}) {
  const [query, setQuery] = useState(start);
  const [test, setTest] = useState<Values>(firstValues(systems));
  const check = useConvert(productId);
  const blanks = queryBlanks(query);
  const ready = query.trim() && blanks.every((b) => test[b]?.trim());
  return (
    <div className="stack">
      <p className="small muted" style={{ margin: 0 }}>Paste a query that already works in Dynatrace. Flowark checks it and turns it into a prompt in plain words that anyone can use.</p>
      <label className="field">Dynatrace query<textarea className="query" value={query} autoFocus spellCheck={false} placeholder="fetch logs | filter …" onChange={(e) => { setQuery(e.target.value); check.reset(); }} /></label>
      {!query.trim() && (
        <div className="row">
          <button type="button" className="link small" onClick={() => setQuery(EXAMPLE_QUERY)}>Fill in an example</button>
          <button type="button" className="link small" onClick={() => setQuery(JOINED_QUERY)}>Fill in one with two systems</button>
        </div>
      )}
      <TestValues blanks={blanks} systems={systems} values={test} onChange={setTest} />
      <ErrorAlert error={check.error} />
      <div className="row">
        <span style={{ flex: 1 }} />
        <button type="button" onClick={onCancel}>Cancel</button>
        <button type="button" className="primary" disabled={!ready || check.isPending} onClick={() => check.mutate({ query }, { onSuccess: onConverted })}>{check.isPending ? 'Checking the query…' : 'Check and convert'}</button>
      </div>
    </div>
  );
}
