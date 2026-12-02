import { useEffect, useReducer, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { answerClarification, cancelAsk, streamAsk } from '../../api/ask';
import type { AgentFinding } from '../../api/askTypes';
import { useEnvironments } from '../../api/hooks';
import type { InvestigationResult } from '../../api/types';
import { TIME_RANGES } from '../../pages/investigate/timeRanges';
import { InvestigationResults, type RequestView } from '../../pages/investigate/InvestigationResults';
import { useProduct } from '../../product';
import { ErrorAlert } from '../common';
import { askReducer, confOf, findingText, initialAsk, statusOf, tokensLine } from './askState';
import { IncidentSummary } from './IncidentSummary';
import './ask.css';

const EXAMPLES = [
  'What happened to payment PAY-20261109-4829?',
  'Was order ORD-88213 created in every system?',
  'Is something wrong in us-east-1?',
  'Payment PAY-20261109-4829 is stuck in pending, why?',
  'Are settlements slow right now?',
  'Did anything fail in Create Payment in the last hour?',
];

/** Why Investigate showed only the links, and where to change it. An agent failure has no help: the banner says to check directly. */
const FALLBACK_HELP: Record<string, { text: string; to: string; link: string }> = {
  ai_disabled: { text: 'AI is switched off for this environment, so Investigate builds links only.', to: '/settings', link: 'Settings → AI model' },
  not_configured: { text: 'The agent service is not set up for this installation, or no tool has a connection yet.', to: '/settings', link: 'Settings → Connectors' },
  spend_cap_reached: { text: 'The monthly AI spend cap is reached, so Investigate builds links only until next month.', to: '/settings', link: 'Settings → AI model' },
  mode_links_only: { text: 'This product is in Links-Only mode.', to: '/setup', link: 'Setup, step 3' },
};

const CONF_LABEL = { c: 'Confirmed', i: 'Inferred', u: 'Unknown' } as const;

function Status({ finding }: { finding: AgentFinding }) {
  const s = statusOf(finding.status);
  return <span className={`st ${s.st}`}><i />{s.label}</span>;
}

function FindingRow({ f }: { f: AgentFinding }) {
  const conf = confOf(f.confidence);
  return (
    <tr data-testid={`ask-row-${f.systemName ?? f.systemId}`}>
      <td className="keep"><b>{f.systemName ?? `System ${f.systemId}`}</b>{f.observedFrom && <div className="dr-sysmeta">seen from {f.observedFrom}</div>}</td>
      <td className="stc">
        <Status finding={f} /> <span className={`conf ${conf}`}>{CONF_LABEL[conf]}</span>
        <div>{findingText(f)}</div>
        {(f.sources ?? []).length > 0 && <div className="srcs">{(f.sources ?? []).map((s) => <span key={`${s.tool}${s.queryId ?? s.kind}`}>{s.tool} · {s.kind}</span>)}</div>}
        {(f.evidence ?? []).length > 0 && <div className="evid">{(f.evidence ?? []).join('\n')}</div>}
        {f.contact && (
          <div className="contact" data-testid="contact-block">
            <b>Handed over to {f.contact.ownerTeam ?? 'the owning team'}</b>
            <dl className="kv">
              {f.contact.pointOfContact && <><dt>Point of contact</dt><dd>{f.contact.pointOfContact}</dd></>}
              {f.contact.escalationChannel && <><dt>Escalate</dt><dd>{f.contact.escalationChannel}</dd></>}
              {f.contact.docsUrl && <><dt>Docs</dt><dd>{f.contact.docsUrl}</dd></>}
              {f.contact.sla && <><dt>SLA</dt><dd>{f.contact.sla}</dd></>}
              {f.contact.statusPageUrl && <><dt>Status page</dt><dd>{f.contact.statusPageUrl}</dd></>}
            </dl>
            <div className="small muted">Flowark stops at our side of that call: it does not read this system&apos;s own logs, traces or dashboards.</div>
          </div>
        )}
      </td>
    </tr>
  );
}

/** The question box of Investigate: ask in plain words and read the answer as it streams in. */
export function AskPanel({ onUseFields }: { onUseFields: () => void }) {
  const { product, productId } = useProduct();
  const environments = useEnvironments(productId);
  const [state, dispatch] = useReducer(askReducer, initialAsk);
  const [text, setText] = useState('');
  const [environmentId, setEnvironmentId] = useState('');
  const [minutes, setMinutes] = useState(60);
  const [failure, setFailure] = useState<unknown>(null);
  const [summary, setSummary] = useState(false);
  const abort = useRef<AbortController | null>(null);
  const runId = useRef<string | undefined>(undefined);
  runId.current = state.runId;
  useEffect(() => () => abort.current?.abort(), []);

  const envId = Number(environmentId || product.defaultEnvironmentId || environments.data?.[0]?.id || 0);
  const envName = environments.data?.find((e) => e.id === envId)?.label || environments.data?.find((e) => e.id === envId)?.name;
  const working = state.phase === 'working';

  const ask = (question: string) => {
    const q = question.trim();
    if (!q || !envId) return;
    setText(q);
    setFailure(null);
    setSummary(false);
    abort.current?.abort();
    const controller = new AbortController();
    abort.current = controller;
    dispatch({ type: 'start' });
    const to = new Date();
    const body = { question: q, environmentId: envId, timeFrom: new Date(to.getTime() - minutes * 60_000).toISOString(), timeTo: to.toISOString() };
    streamAsk(productId, body, (event) => dispatch({ type: 'event', event }), controller.signal)
      .then(() => dispatch({ type: 'end' }))
      .catch((error: unknown) => { setFailure(error); dispatch({ type: 'fail', message: error instanceof Error ? error.message : 'The question failed.' }); });
  };

  const cancel = () => {
    abort.current?.abort();
    if (runId.current) void cancelAsk(productId, runId.current);
    dispatch({ type: 'cancelled' });
  };

  const choose = (optionId: string) => {
    if (!state.runId) return;
    dispatch({ type: 'resume' });
    void answerClarification(productId, state.runId, optionId);
  };

  const planned = new Set((state.plan?.steps ?? []).map((s) => s.systemId));
  const answerRows = state.answer?.systems ?? state.findings;
  const links: InvestigationResult | undefined = state.fallback?.result;
  const view: RequestView | null = links ? {
    identifier: links.identifier, role: links.identifier ? 'object_id' : 'none', workflowId: links.workflowId,
    environmentId: links.environmentId ?? envId, environmentName: links.environmentName ?? envName, minutes,
  } : null;

  return (
    <div data-testid="ask-panel">
      <div className="card stack">
        <p className="muted small" style={{ margin: 0 }}>
          Ask in your own words, or paste an identifier. Flowark finds the workflow and the systems, reads them with read-only access and tells you what it found. The tool links are still there.
        </p>
        <form className="askbox" onSubmit={(e) => { e.preventDefault(); ask(text); }}>
          <input aria-label="Ask Flowark" value={text} onChange={(e) => setText(e.target.value)} placeholder="e.g. What happened to payment PAY-20261109-4829?" />
          <button className="primary" type="submit" disabled={working || !text.trim()}>{working ? 'Investigating…' : 'Investigate'}</button>
        </form>
        <div className="defaults">
          Unless you say otherwise:
          <select aria-label="Environment" value={envId || ''} onChange={(e) => setEnvironmentId(e.target.value)}>
            {(environments.data ?? []).map((e) => <option key={e.id} value={e.id}>{e.label || e.name}</option>)}
          </select>
          <select aria-label="Time range" value={minutes} onChange={(e) => setMinutes(Number(e.target.value))}>
            {TIME_RANGES.map((t) => <option key={t.minutes} value={t.minutes}>{t.label}</option>)}
          </select>
          <span style={{ flex: 1 }} />
          <button className="link small" type="button" onClick={onUseFields}>Use fields instead</button>
        </div>
      </div>

      {state.phase === 'idle' && (
        <div className="card">
          <h2>Try one of these</h2>
          <div className="suggest">{EXAMPLES.map((q) => <button key={q} onClick={() => ask(q)}>{q}</button>)}</div>
          <p className="small muted" style={{ margin: '10px 0 0' }}>
            Ask about one identifier (what happened to it, was it created, where did it stop), a workflow or a system (is it healthy, what failed), or a region or cloud (is there an outage).
          </p>
          <div className="rules"><b>Read-only</b> Flowark only queries your tools with the read-only access set per tool in Settings → Connectors. It never writes, restarts or acknowledges anything.</div>
        </div>
      )}

      <ErrorAlert error={failure} />

      {(working || state.phase === 'clarify') && (
        <div className="card" data-testid="ask-working">
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <strong>{planned.size ? `Checking ${planned.size} system${planned.size === 1 ? '' : 's'} · ${state.findings.length} done` : 'Working out what to check…'}</strong>
            {working && <button className="small" onClick={cancel}>Cancel</button>}
          </div>
          <div style={{ marginTop: 8 }}>
            {state.findings.map((f) => (
              <div key={f.systemId} className="row ask-line">
                <strong style={{ width: 180 }}>{f.systemName ?? `System ${f.systemId}`}</strong><Status finding={f} /><span className="small muted">{findingText(f)}</span>
              </div>
            ))}
          </div>
        </div>
      )}

      {state.phase === 'clarify' && state.clarification && (
        <div className="alert ask-clarify" role="group" aria-label="Question from Flowark">
          <b>{state.clarification.question}</b>
          <div className="followups">
            {state.clarification.options.map((o, i) => <button key={o.id} className={i === 0 ? 'primary' : undefined} onClick={() => choose(o.id)}>{o.label}</button>)}
          </div>
        </div>
      )}

      {state.phase === 'error' && <div className="alert err" role="alert" data-testid="ask-error">{state.error}</div>}

      {state.phase === 'fallback' && state.fallback && (
        <>
          {FALLBACK_HELP[state.fallback.reason] ? (
            <div className="alert" data-testid="ai-fallback-help" style={{ background: 'var(--accent-light)', color: 'var(--fg)' }}>
              <b>{state.fallback.message}</b>
              <div className="small" style={{ marginTop: 4 }}>
                {FALLBACK_HELP[state.fallback.reason].text} Change it in <Link to={FALLBACK_HELP[state.fallback.reason].to}>{FALLBACK_HELP[state.fallback.reason].link}</Link>.
                The links are below.
              </div>
            </div>
          ) : (
            <div className="alert err" data-testid="ai-fallback"><b>{state.fallback.message}</b> Flowark could not check the systems automatically; use the links below. Nothing is shown as failed or OK that was not checked.</div>
          )}
          {links && view
            ? <InvestigationResults productId={productId} result={links} request={view} errorsOnly={false} onErrorsOnly={() => undefined} onShowUndeployed={() => undefined} onPickWorkflow={() => undefined} />
            : <div className="card"><p className="small muted" style={{ margin: 0 }}>This question names no identifier, workflow or system, so there are no links to build. <button className="link small" onClick={onUseFields}>Use the fields</button> to choose them.</p></div>}
        </>
      )}

      {state.phase === 'done' && state.answer && (
        <div className={`answer${answerRows.some((r) => r.status === 'failed') ? '' : answerRows.some((r) => r.status === 'affected') ? ' warn' : ' ok'}`} data-testid="ask-answer">
          <div className="meta">
            <span>{answerRows.length} system{answerRows.length === 1 ? '' : 's'}</span>
            <span style={{ flex: 1 }} />
            {state.usage && <span className="usage" title={`Run ${state.runId ?? ''} · ${state.usage.reads} reads`}>{tokensLine(state.usage)}</span>}
          </div>
          <h2 style={{ marginTop: 8 }}>{state.answer.headline}</h2>
          {(state.answer.cause || state.answer.impact) && (
            <dl className="cause">
              {state.answer.cause && <><dt>Likely cause</dt><dd>{state.answer.cause}{state.answer.causeConfidence && <> <span className={`conf ${confOf(state.answer.causeConfidence)}`}>{CONF_LABEL[confOf(state.answer.causeConfidence)]}</span></>}</dd></>}
              {state.answer.impact && <><dt>Impact</dt><dd>{state.answer.impact}</dd></>}
            </dl>
          )}
          {(state.answer.assumptions ?? []).length > 0 && <div className="dr-sum"><span className="understood">Assumed:</span>{(state.answer.assumptions ?? []).map((a) => <span key={a} className="badge">{a}</span>)}</div>}
          <div className="followups">
            <button onClick={() => setSummary(true)}>Incident summary</button>
            {(state.answer.followUps ?? []).map((f) => <button key={f} onClick={() => ask(f)}>{f}</button>)}
          </div>
        </div>
      )}

      {summary && state.answer && <IncidentSummary answer={state.answer} onClose={() => setSummary(false)} />}

      {(state.phase === 'done' || (state.phase === 'error' && answerRows.length > 0)) && answerRows.length > 0 && (
        <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
          <table className="dr-res" data-testid="ask-systems">
            <thead><tr><th>System</th><th>Status</th></tr></thead>
            <tbody>{answerRows.map((f) => <FindingRow key={f.systemId} f={f} />)}</tbody>
          </table>
        </div>
      )}
    </div>
  );
}
