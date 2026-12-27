import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useConnectors, useSystems, useTools, useWorkflows } from '../../api/hooks';
import { AskPanel, Spark, type AskApi, type AskExtension } from '../../components/ask/AskPanel';
import { useProduct } from '../../product';
import type { CheckedFinding } from './api';
import { ChecksTable } from './ChecksTable';
import { usePrompts } from './promptApi';
import { PromptLibrary, PromptText } from './PromptLibrary';
import { QueryAnswer } from './QueryAnswer';
import { BLANK_LABELS, compose, parts, toPrompt, type Blank, type Values } from './prompts';
import './prompts.css';

const FAVORITES_SHOWN = 8;
const ID_BOXES: Partial<Record<Blank, { label: string; hint: string }>> = {
  id: { label: 'Id', hint: 'type an id' }, correlationId: { label: 'Correlation id', hint: 'type a correlation id' },
};

/**
 * Design (app mock only): AI Assist with favorites, the prompt library and the combined answer, around the real panel.
 * docs/design/saved-prompts-and-dynatrace-mcp.md, screens in docs/wireframes/flowark-saved-prompts.html.
 */
export function DesignAskPanel({ onUseFields }: { onUseFields: () => void }) {
  const { product, productId } = useProduct();
  const navigate = useNavigate();
  const tools = useTools(productId);
  const connectors = useConnectors(product.organizationId ?? 0);
  const prompts = usePrompts(productId);
  const workflows = (useWorkflows(productId).data?.content ?? []).map((w) => w.name);
  const allSystems = useSystems(productId).data?.content ?? [];
  const systems = allSystems.map((s) => s.name);
  const apps = allSystems.filter((s) => s.type === 'application').map((s) => s.name);  // only these have a service name to query
  const [picked, setPicked] = useState<string | null>(null);
  const [values, setValues] = useState<Values>({});
  const [open, setOpen] = useState<{ start?: string } | null>(null);
  const [fromLibrary, setFromLibrary] = useState('');  // the question a prompt made, unchanged: already in the library
  const [saved, setSaved] = useState('');  // the question just saved

  if (!tools.data || !connectors.data) return <div className="empty">Loading…</div>;
  const dynatrace = tools.data.filter((t) => t.vendor === 'dynatrace');
  const eligible = dynatrace.some((t) => t.category === 'logging') && dynatrace.some((t) => t.category === 'apm');
  const connected = connectors.data.some((c) => c.configured && dynatrace.some((t) => t.id === c.toolId));

  if (!eligible) {
    const intro = (
      <div className="alert prompts-need" data-testid="prompts-need-dynatrace">
        <b>Saved prompts need Dynatrace for logs and APM.</b> This product uses other tools. You can still ask in your own words. <Link to="/attributes">Attributes &amp; Tools</Link>
      </div>
    );
    return <AskPanel onUseFields={onUseFields} extend={() => ({ intro })} />;
  }
  if (!connected) {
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

  const extend = (ask: AskApi): AskExtension => {
    const change = (text: string, next: Values) => { setPicked(text); setValues(next); setFromLibrary(compose(text, next)); ask.setText(compose(text, next)); };
    const pick = (text: string) => { setOpen(null); change(text, { workflow: values.workflow ?? workflows[0], system: values.system ?? systems[0], system2: values.system2 ?? apps[1] ?? systems[0], system3: values.system3 ?? apps[2] ?? systems[0], id: '', correlationId: '' }); };
    const setBlank = (patch: Values) => change(picked!, { ...values, ...patch });
    const words = () => parts(picked ?? '').map((x) => ('blank' in x ? values[x.blank] ?? '' : x.words)).join('');
    const favorites = (prompts.data ?? []).filter((p) => p.favorite).slice(0, FAVORITES_SHOWN);
    const settled = ask.phase !== 'working' && ask.phase !== 'clarify';
    const question = ask.text.trim();
    const own = settled && picked === null && !!question && question !== fromLibrary.trim();
    const libraryLink = <button className="link small" type="button" onClick={() => setOpen({})}>Prompt library</button>;
    return {
      onAsk: () => setPicked(null),
      composer: picked === null ? undefined : (
        <div className="compose" data-testid="compose">
          {parts(picked).map((x, i) => {
            if (!('blank' in x)) return <span key={i}>{x.words}</span>;
            const box = ID_BOXES[x.blank];
            if (box) return <input key={i} aria-label={box.label} placeholder={box.hint} value={values[x.blank] ?? ''} autoFocus onChange={(e) => setBlank({ [x.blank]: e.target.value })} />;
            const names = x.blank === 'workflow' ? workflows : systems;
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
                <button className="link small" type="button" onClick={() => { ask.setText(words()); setPicked(null); }}>Edit the words</button>
                <button className="link small" type="button" onClick={() => { ask.setText(''); setPicked(null); }}>Clear</button>
              </>
            )}
            {own && question === saved && <span className="small prompt-saved" role="status">Saved to the prompt library</span>}
            {own && question !== saved && <button className="link small" type="button" onClick={() => setOpen({ start: toPrompt(question, workflows, systems) })}>Save as a prompt</button>}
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
              <button key={p.id} type="button" className="fav" aria-pressed={picked === p.text} onClick={() => pick(p.text)}><b>{p.name}</b><span><PromptText text={p.text} /></span></button>
            ))}
          </div>
        </>
      ),
      results: (answer, links) => ((answer.systems as CheckedFinding[]).some((r) => r.fromQuery) ? <QueryAnswer key={answer.headline} productId={productId} rows={answer.systems as CheckedFinding[]} links={links} systems={apps} /> : (answer.systems as CheckedFinding[]).some((r) => r.checks) ? <ChecksTable answer={answer} links={links} /> : undefined),
    };
  };
  return <AskPanel onUseFields={onUseFields} extend={extend} />;
}
