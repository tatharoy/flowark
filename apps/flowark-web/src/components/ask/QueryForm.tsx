import { useState } from 'react';
import { useConvertQuery } from '../../api/hooks';
import type { PromptConversion } from '../../api/promptTypes';
import { MOCK } from '../../design/mode';
import { ErrorAlert } from '../common';
import { BLANK_LABELS, QUERY_MAX, QUERY_TOOL, type Blank, type Values } from './prompts';

const EXAMPLES: Array<[string, string]> = MOCK ? [
  ['Fill in an example', `fetch logs
| filter service.name == "product-api" and loglevel == "ERROR"
| summarize count(), by:{exception.type}`],
  ['Fill in one with two systems', `fetch logs
| filter service.name == "order-gateway" and loglevel == "INFO"
| lookup [fetch logs | filter service.name == "product-api"], sourceField:correlationId, lookupField:correlationId, prefix:"other."
| filter isNull(other.correlationId)
| summarize count(), by:{endpoint}
| sort count() desc`],
] : [];

/** A value for each blank of a query, to run it with. */
export function TestValues({ blanks, systems, values, onChange }: { blanks: Blank[]; systems: string[]; values: Values; onChange: (v: Values) => void }) {
  if (!blanks.length) return null;
  return (
    <div className="row">
      <span className="muted small">Test it with:</span>
      {blanks.map((b) => (b.startsWith('system')
        ? <label key={b} className="field">{BLANK_LABELS[b]}<select aria-label={`Test ${BLANK_LABELS[b]}`} value={values[b]} onChange={(e) => onChange({ ...values, [b]: e.target.value })}>{systems.map((s) => <option key={s}>{s}</option>)}</select></label>
        : <label key={b} className="field">{BLANK_LABELS[b]}<input aria-label={`Test ${BLANK_LABELS[b]}`} placeholder={`type ${b === 'id' ? 'an' : 'a'} ${BLANK_LABELS[b]}`} value={values[b] ?? ''} onChange={(e) => onChange({ ...values, [b]: e.target.value })} /></label>))}
    </div>
  );
}
export const firstValues = (systems: string[]): Values => ({ system: systems[0], system2: systems[1] ?? systems[0], system3: systems[2] ?? systems[0] });

/** The first step of a prompt made from a query. It never shows what the query returned, only whether it works. */
export function QueryForm({ productId, query: start, onConverted, onCancel }: {
  productId: number; query: string; onConverted: (c: PromptConversion) => void; onCancel: () => void;
}) {
  const [query, setQuery] = useState(start);
  const check = useConvertQuery(productId);
  return (
    <div className="stack">
      <p className="small muted" style={{ margin: 0 }}>Paste a query that already works in Dynatrace. Flowark checks it and turns it into a prompt in plain words that anyone can use.</p>
      <label className="field">Dynatrace query<textarea className="query" value={query} autoFocus spellCheck={false} maxLength={QUERY_MAX} placeholder="fetch logs | filter …" onChange={(e) => { setQuery(e.target.value); check.reset(); }} /></label>
      {MOCK && !query.trim() && (
        <div className="row">
          {EXAMPLES.map(([label, example]) => <button key={label} type="button" className="link small" onClick={() => setQuery(example)}>{label}</button>)}
        </div>
      )}
      <ErrorAlert error={check.error} />
      <div className="row">
        <span style={{ flex: 1 }} />
        <button type="button" onClick={onCancel}>Cancel</button>
        <button type="button" className="primary" disabled={!query.trim() || check.isPending} onClick={() => check.mutate({ tool: QUERY_TOOL, query }, { onSuccess: onConverted })}>{check.isPending ? 'Checking the query…' : 'Check and convert'}</button>
      </div>
    </div>
  );
}
