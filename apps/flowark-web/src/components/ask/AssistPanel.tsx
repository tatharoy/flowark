import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import type { AskRequest } from '../../api/askTypes';
import { useConnectors, usePrompts, useSystems, useTools, useWorkflows } from '../../api/hooks';
import { useProduct } from '../../product';
import { AskPanel, Spark, type AskApi, type AskExtension } from './AskPanel';
import { ChecksTable } from './ChecksTable';
import { PromptLibrary, PromptText, type PromptUse } from './PromptLibrary';
import { QueryAnswer } from './QueryAnswer';
import { BLANK_LABELS, blanksOf, compose, parts, toPrompt, type Blank, type Values } from './prompts';
import './prompts.css';

const FAVORITES_SHOWN = 8;
const ID_BOXES: Partial<Record<Blank, { label: string; hint: string }>> = {
  id: { label: 'Id', hint: 'type an id' }, correlationId: { label: 'Correlation id', hint: 'type a correlation id' },
};
type Fields = Partial<AskRequest>;

/**
 * AI Assist: favorites, the prompt library and the combined and saved-query answers around the Ask panel. Saved prompts need Dynatrace for
 * logs and APM (docs/design/saved-prompts-and-dynatrace-mcp.md); other products keep the plain panel with a message.
 */
export function AssistPanel({ onUseFields }: { onUseFields: () => void }) {
  const { product, productId } = useProduct();
  const navigate = useNavigate();
  const tools = useTools(productId);
  const connectors = useConnectors(product.organizationId ?? 0);
  const dynatrace = (tools.data ?? []).filter((t) => t.vendor === 'dynatrace');
  const eligible = dynatrace.some((t) => t.category === 'logging') && dynatrace.some((t) => t.category === 'apm');
  const prompts = usePrompts(productId, eligible);
  const workflows = useWorkflows(productId).data?.content ?? [];
  const systems = useSystems(productId).data?.content ?? [];
  const workflowNames = workflows.map((w) => w.name);
  const systemNames = systems.map((s) => s.name);
  const apps = systems.filter((s) => s.type === 'application').map((s) => s.name);  // only these have a service name to query
  const [picked, setPicked] = useState<PromptUse | null>(null);
  const [values, setValues] = useState<Values>({});
  const [open, setOpen] = useState<{ start?: string } | null>(null);
  /** The question a prompt made and what goes with it, until the words are edited. */
  const [made, setMade] = useState<{ question: string; fields: Fields } | null>(null);
  const [fromLibrary, setFromLibrary] = useState('');  // that question: it is in the library already
  const [saved, setSaved] = useState('');  // the question just saved

  if (tools.isLoading || (eligible && connectors.isLoading)) return <div className="empty">Loading…</div>;
  // if the tools cannot be read, the plain panel still answers
  if (!tools.data) return <AskPanel onUseFields={onUseFields} />;

  if (!eligible) {
    const intro = (
      <div className="alert prompts-need" data-testid="prompts-need-dynatrace">
        <b>Saved prompts need Dynatrace for logs and APM.</b> This product uses other tools. You can still ask in your own words. <Link to="/attributes">Attributes &amp; Tools</Link>
      </div>
    );
    return <AskPanel onUseFields={onUseFields} extend={() => ({ intro })} />;
  }
  if (connectors.data && !connectors.data.some((c) => c.configured && dynatrace.some((t) => t.id === c.toolId))) {
    return (
      <div className="assist" data-testid="connect-first">
        <div className="assist-head"><Spark /><h2>AI Assist</h2></div>
        <div className="empty">
          <strong>Connect Dynatrace to use AI Assist</strong>
          <p>Choose its command line (dtctl) or its MCP server. Until then, use Manual search.</p>
          <div className="row empty-action">
            <button className="primary" onClick={() => navigate('/settings?section=connectors')}>Connect Dynatrace</button>
            <button onClick={onUseFields}>Manual search</button>
          </div>
        </div>
      </div>
    );
  }

  /** What goes with a question made from a prompt: the key, what was picked, and the ids Flowark knows for it. */
  const fieldsOf = (use: PromptUse, next: Values): Fields => {
    const blanks = blanksOf(use.text);
    const chosen = Object.fromEntries(blanks.flatMap((b) => (next[b]?.trim() ? [[b, next[b]!.trim()]] : [])));
    const workflowId = workflows.find((w) => w.name === chosen.workflow)?.id;
    const systemId = systems.find((s) => s.name === chosen.system)?.id;
    const identifier = chosen.id ?? chosen.correlationId;
    return {
      ...(use.key ? { promptKey: use.key } : {}),
      ...(Object.keys(chosen).length ? { promptValues: chosen } : {}),
      ...(workflowId ? { workflowId } : {}),
      ...(systemId ? { systemId } : {}),
      ...(identifier ? { identifier } : {}),
    };
  };

  const extend = (ask: AskApi): AskExtension => {
    const change = (use: PromptUse, next: Values) => {
      const question = compose(use.text, next);
      setPicked(use);
      setValues(next);
      setFromLibrary(question);
      setMade({ question, fields: fieldsOf(use, next) });
      ask.setText(question);
    };
    const pick = (use: PromptUse) => {
      setOpen(null);
      change(use, {
        workflow: values.workflow ?? workflowNames[0], system: values.system ?? systemNames[0], system2: values.system2 ?? apps[1] ?? systemNames[0],
        system3: values.system3 ?? apps[2] ?? systemNames[0], id: '', correlationId: '',
      });
    };
    const setBlank = (patch: Values) => change(picked!, { ...values, ...patch });
    const words = () => parts(picked?.text ?? '').map((x) => ('blank' in x ? values[x.blank] ?? '' : x.words)).join('');
    const favorites = (prompts.data ?? []).filter((p) => p.favorite).slice(0, FAVORITES_SHOWN);
    const settled = ask.phase !== 'working' && ask.phase !== 'clarify';
    const question = ask.text.trim();
    const own = settled && picked === null && !!question && question !== fromLibrary.trim();
    const libraryLink = <button className="link small" type="button" onClick={() => setOpen({})}>Prompt library</button>;
    return {
      onAsk: () => setPicked(null),
      fields: (q) => (made && q === made.question.trim() ? made.fields : undefined),
      composer: picked === null ? undefined : (
        <div className="compose" data-testid="compose">
          {parts(picked.text).map((x, i) => {
            if (!('blank' in x)) return <span key={i}>{x.words}</span>;
            const box = ID_BOXES[x.blank];
            if (box) return <input key={i} aria-label={box.label} placeholder={box.hint} value={values[x.blank] ?? ''} maxLength={500} autoFocus onChange={(e) => setBlank({ [x.blank]: e.target.value })} />;
            const names = x.blank === 'workflow' ? workflowNames : systemNames;
            const label = BLANK_LABELS[x.blank];
            return <select key={i} aria-label={label[0].toUpperCase() + label.slice(1)} value={values[x.blank]} onChange={(e) => setBlank({ [x.blank]: e.target.value })}>{names.map((n) => <option key={n}>{n}</option>)}</select>;
          })}
        </div>
      ),
      under: (
        <>
          <div className="prompt-links">
            {picked !== null && (
              <>
                <button className="link small" type="button" onClick={() => { ask.setText(words()); setPicked(null); setMade(null); }}>Edit the words</button>
                <button className="link small" type="button" onClick={() => { ask.setText(''); setPicked(null); setMade(null); }}>Clear</button>
              </>
            )}
            {own && question === saved && <span className="small prompt-saved" role="status">Saved to the prompt library</span>}
            {own && question !== saved && <button className="link small" type="button" onClick={() => setOpen({ start: toPrompt(question, workflowNames, systemNames) })}>Save as a prompt</button>}
            {ask.phase === 'done' && libraryLink}
          </div>
          {open && <PromptLibrary productId={productId} systems={apps} start={open.start} onUse={pick} onSaved={() => setSaved(question)} onClose={() => setOpen(null)} />}
        </>
      ),
      starters: (
        <>
          <div className="fav-head"><b>Favorites</b>{libraryLink}</div>
          {favorites.length === 0 && prompts.data && <p className="small muted" style={{ margin: 0 }}>Star a prompt in the library to see it here.</p>}
          <div className="favs">
            {favorites.map((p) => (
              <button key={p.key} type="button" className="fav" aria-pressed={picked?.key === p.key} onClick={() => pick(p)}><b>{p.name}</b><span><PromptText text={p.text} /></span></button>
            ))}
          </div>
        </>
      ),
      results: (answer, links, runId) => {
        if (answer.systems.some((r) => r.run)) {
          return <QueryAnswer key={runId} productId={productId} rows={answer.systems} links={links} systems={apps} environmentId={answer.scope?.environmentId} />;
        }
        return answer.systems.some((r) => r.checks?.length) ? <ChecksTable answer={answer} links={links} /> : undefined;
      },
    };
  };
  return <AskPanel onUseFields={onUseFields} extend={extend} />;
}
