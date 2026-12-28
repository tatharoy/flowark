import { useEffect, useReducer, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { CLARIFY_TEXT_MAX, answerClarification, cancelAsk, streamAsk } from '../../api/ask';
import type { AgentAnswer, AgentFinding, AskRequest } from '../../api/askTypes';
import { useEnvironments, useInvestigate } from '../../api/hooks';
import type { InvestigationResult } from '../../api/types';
import { DEFAULT_TIMEFRAME, resolveTimeframe, type Timeframe } from '../../pages/investigate/timeRanges';
import { TimeframePicker } from '../../pages/investigate/TimeframePicker';
import { InvestigationResults, type Finding, type RequestView } from '../../pages/investigate/InvestigationResults';
import { useProduct } from '../../product';
import { ErrorAlert } from '../common';
import {
  askReducer, confOf, findingText, hasScope, initialAsk, investigationBody, statusOf, tokensLine, windowMinutes,
} from './askState';
import { AgentTrailDrawer, seconds } from './AgentTrailDrawer';
import { IncidentSummary } from './IncidentSummary';
import { StatusLegend } from './StatusLegend';
import './ask.css';

const EXAMPLES = [
  'What happened to order ORD-F58611?',
  'What happened to payment PAY-20261109-4829?',
  'Was order ORD-88213 created in every system?',
  'Is something wrong in us-east-1?',
  'Are settlements slow right now?',
  'Did anything fail in Create Payment in the last hour?',
];

/** The sparkle that marks AI Assist. */
export const Spark = ({ size = 16 }: { size?: number }) => (
  <span className="spark" aria-hidden="true">
    <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor"><path d="M12 2l1.9 5.6L19.5 9.5l-5.6 1.9L12 17l-1.9-5.6L4.5 9.5l5.6-1.9zM19 14l.9 2.6 2.6.9-2.6.9L19 21l-.9-2.6-2.6-.9 2.6-.9zM5 15l.7 1.8 1.8.7-1.8.7L5 20l-.7-1.8L2.5 17.5l1.8-.7z" /></svg>
  </span>
);

/** What kind of id the answer searched, in words. */
const kindLabel = (role?: string): 'object id' | 'correlation id' | 'id' =>
  role === 'object_id' ? 'object id' : role === 'correlation_id' ? 'correlation id' : 'id';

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

/** Handing a system over to its owner: our side ends at that call. */
function ContactBlock({ f }: { f: AgentFinding }) {
  if (!f.contact) return null;
  return (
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
  );
}

/** What the agent found in one system, in the shape the per-system table of the fields form draws as its Status column. */
export function toFinding(f: AgentFinding): Finding {
  const s = statusOf(f.status);
  const check: ReactNode = f.checkError ? <div className="small muted">{f.checkError.message}</div> : null;
  return {
    st: s.st,
    label: s.label,
    txt: findingText(f),
    src: (f.sources ?? []).map((x) => `${x.tool} · ${x.kind}`),
    conf: f.status === 'not_applicable' || f.status === 'info' ? undefined : confOf(f.confidence),
    ev: (f.evidence ?? []).join('\n') || undefined,
    extra: (check || f.contact) ? <>{check}<ContactBlock f={f} /></> : undefined,
  };
}

function FindingRow({ f }: { f: AgentFinding }) {
  const conf = confOf(f.confidence);
  return (
    <tr data-testid={`ask-row-${f.systemName ?? f.systemId}`}>
      <td className="keep"><b>{f.systemName ?? `System ${f.systemId}`}</b>{f.observedFrom && <div className="dr-sysmeta">seen from {f.observedFrom}</div>}</td>
      <td className="stc">
        <Status finding={f} />{f.status !== 'not_applicable' && f.status !== 'info' && <> <span className={`conf ${conf}`}>{CONF_LABEL[conf]}</span></>}
        <div title={f.summary}>{findingText(f)}</div>
        {f.checkError && <div className="small muted">{f.checkError.message}</div>}
        {(f.sources ?? []).length > 0 && <div className="srcs">{(f.sources ?? []).map((s) => <span key={`${s.tool}${s.queryId ?? s.kind}`}>{s.tool} · {s.kind}</span>)}</div>}
        {(f.evidence ?? []).length > 0 && <div className="evid">{(f.evidence ?? []).join('\n')}</div>}
        <ContactBlock f={f} />
      </td>
    </tr>
  );
}

function FindingsTable({ rows, title }: { rows: AgentFinding[]; title?: string }) {
  return (
    <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
      {title && <div className="small muted" style={{ padding: '10px 14px 0' }}>{title}</div>}
      <table className="dr-res" data-testid="ask-systems">
        <thead><tr><th>System</th><th>Status</th></tr></thead>
        <tbody>{rows.map((f) => <FindingRow key={f.systemId} f={f} />)}</tbody>
      </table>
    </div>
  );
}

/** Names of every system the investigation lists, in any of its tables. */
function listedNames(result: InvestigationResult): Set<string> {
  const names = new Set<string>();
  (result.systems ?? []).forEach((s) => names.add(s.systemName));
  (result.links ?? []).forEach((l) => names.add(l.systemName));
  (result.healthRows ?? []).forEach((h) => names.add(h.systemName));
  (result.missingLinks ?? []).forEach((m) => names.add(m.systemName));
  return names;
}

/** The card's colour follows the agent's verdict: success green, failure red (amber when only systems are affected), unclear grey. */
export function verdictClass(answer: AgentAnswer, rows: AgentFinding[]): string {
  const failed = rows.some((r) => r.status === 'failed');
  const affected = rows.some((r) => r.status === 'affected');
  switch (answer.verdict) {
    case 'success': return ' ok';
    case 'unclear':
    case 'info': return ' unclear';
    case 'failed': return failed ? '' : affected ? ' warn' : '';
    default: return failed ? '' : affected ? ' warn' : ' ok';
  }
}

/** The summary of a finished run: the headline on top, then cause, impact, usage, assumptions and the follow-up buttons. */
function Summary({ answer, rows, usage, runId, onTrail, onSummary, onAsk }: {
  answer: AgentAnswer; rows: AgentFinding[]; usage?: Parameters<typeof tokensLine>[0]; runId?: string; onTrail?: () => void; onSummary: () => void; onAsk: (q: string) => void;
}) {
  return (
    <div className={`answer${verdictClass(answer, rows)}`} data-testid="ask-answer">
      <div className="meta">
        <span>{rows.length} system{rows.length === 1 ? '' : 's'}</span>
        <span style={{ flex: 1 }} />
        {usage && <span className="usage" title={`Run ${runId ?? ''} · ${usage.reads} reads`}>{tokensLine(usage)}</span>}
        {onTrail && <button className="link small" type="button" onClick={onTrail}>Agent trail</button>}
      </div>
      <h2 style={{ marginTop: 8 }}>{answer.headline}</h2>
      {answer.flow && <p className="flow" data-testid="ask-flow">{answer.flow}</p>}
      {(answer.cause || answer.impact) && (
        <dl className="cause">
          {answer.cause && <><dt>Likely cause</dt><dd>{answer.cause}{answer.causeConfidence && <> <span className={`conf ${confOf(answer.causeConfidence)}`}>{CONF_LABEL[confOf(answer.causeConfidence)]}</span></>}</dd></>}
          {answer.impact && <><dt>Impact</dt><dd>{answer.impact}</dd></>}
        </dl>
      )}
      {(answer.assumptions ?? []).length > 0 && <div className="dr-sum"><span className="understood">Assumed:</span>{(answer.assumptions ?? []).map((a) => <span key={a} className="badge">{a}</span>)}</div>}
      <div className="followups">
        <button onClick={onSummary}>Incident summary</button>
        {(answer.followUps ?? []).map((f) => <button key={f} onClick={() => onAsk(f)}>{f}</button>)}
      </div>
    </div>
  );
}

/** What an extension of the panel can read and do. */
export interface AskApi {
  text: string;
  setText: (text: string) => void;
  ask: (question: string) => void;
  phase: ReturnType<typeof askReducer>['phase'];
  answer?: AgentAnswer;
}
/** Optional parts that replace or join the panel's own (the prompt library, `AssistPanel`); without them nothing changes. */
export interface AskExtension {
  /** In place of the question's text box. */
  composer?: ReactNode;
  /** Above the example questions. */
  intro?: ReactNode;
  /** In place of the example questions. */
  starters?: ReactNode;
  /** Under the question box, in every phase. */
  under?: ReactNode;
  /** In place of the per-system results of a finished run; undefined keeps the panel's own. */
  results?: (answer: AgentAnswer, links?: InvestigationResult, runId?: string) => ReactNode;
  /** More of the request for this question, for example the prompt it was made from. */
  fields?: (question: string) => Partial<AskRequest> | undefined;
  onAsk?: () => void;
}

/** The question box of Investigate: ask in plain words and read the answer as it streams in. */
export function AskPanel({ onUseFields, extend }: { onUseFields: () => void; extend?: (api: AskApi) => AskExtension }) {
  const { product, productId } = useProduct();
  const environments = useEnvironments(productId);
  const investigate = useInvestigate(productId);
  const [state, dispatch] = useReducer(askReducer, initialAsk);
  const latest = useRef(state);  // what the stream's catch handler needs to know: was a question waiting for the user?
  latest.current = state;
  const [text, setText] = useState('');
  const [environmentId, setEnvironmentId] = useState('');
  const [timeframe, setTimeframe] = useState<Timeframe>(DEFAULT_TIMEFRAME);
  const [rangeError, setRangeError] = useState<string | null>(null);
  const resolved = resolveTimeframe(timeframe);
  const minutes = 'error' in resolved ? 60 : resolved.minutes;
  const [failure, setFailure] = useState<unknown>(null);
  const [summary, setSummary] = useState(false);
  const [trail, setTrail] = useState(false);
  const [errorsOnly, setErrorsOnly] = useState(false);
  const abort = useRef<AbortController | null>(null);
  const runId = useRef<string | undefined>(undefined);
  const investigated = useRef<AgentAnswer | undefined>(undefined);
  runId.current = state.runId;
  useEffect(() => () => abort.current?.abort(), []);

  const envId = Number(environmentId || product.defaultEnvironmentId || environments.data?.[0]?.id || 0);
  const envName = environments.data?.find((e) => e.id === envId)?.label || environments.data?.find((e) => e.id === envId)?.name;
  const working = state.phase === 'working';
  const clarifying = state.phase === 'clarify' && !!state.clarification;
  const scope = state.answer?.scope;
  const scoped = hasScope(scope);

  // When the answer says what it was about, ask the API for the same links the fields form shows for that scope.
  const { mutate } = investigate;
  useEffect(() => {
    if (state.phase !== 'done' || !state.answer || !hasScope(state.answer.scope) || investigated.current === state.answer) return;
    investigated.current = state.answer;
    mutate(investigationBody(state.answer.scope));
  }, [state.phase, state.answer, mutate]);

  const onAsk = useRef<(() => void) | undefined>(undefined);
  const fields = useRef<AskExtension['fields']>(undefined);
  const ask = (question: string) => {
    const q = question.trim();
    if (!q || !envId) return;
    onAsk.current?.();
    const range = resolveTimeframe(timeframe);
    if ('error' in range) { setRangeError(range.error); return; }
    setRangeError(null);
    setText(q);
    setFailure(null);
    setSummary(false);
    setTrail(false);
    setErrorsOnly(false);
    investigate.reset();
    investigated.current = undefined;
    abort.current?.abort();
    const controller = new AbortController();
    abort.current = controller;
    dispatch({ type: 'start' });
    const body = { question: q, environmentId: envId, timeFrom: range.from.toISOString(), timeTo: range.to.toISOString(), ...fields.current?.(q) };
    streamAsk(productId, body, (event) => dispatch({ type: 'event', event }), controller.signal)
      .then(() => dispatch({ type: 'end' }))
      .catch((error: unknown) => {
        setFailure(error);
        const waiting = latest.current.phase === 'clarify';  // the question was on screen and nobody answered in time
        const message = waiting ? 'Connection closed. Please start a new question.' : error instanceof Error ? error.message : 'The question failed.';
        dispatch({ type: 'fail', message });
      });
  };

  const cancel = () => {
    abort.current?.abort();
    if (runId.current) void cancelAsk(productId, runId.current);
    dispatch({ type: 'cancelled' });
  };

  const [typed, setTyped] = useState('');
  const choose = (optionId: string, label: string, text?: string) => {
    if (!state.runId) return;
    dispatch({ type: 'resume', label });
    setTyped('');
    void answerClarification(productId, state.runId, optionId, text);
  };
  const sendText = () => {
    const t = typed.trim();
    if (t) choose('other', t, t);
  };

  const ext = extend?.({ text, setText, ask, phase: state.phase, answer: state.answer });
  onAsk.current = ext?.onAsk;
  fields.current = ext?.fields;

  const planned = new Set((state.plan?.steps ?? []).map((s) => s.systemId));
  const answerRows = state.answer?.systems ?? state.findings;
  const links: InvestigationResult | undefined = state.fallback?.result;
  const view: RequestView | null = links ? {
    identifier: links.identifier, role: links.identifier ? 'object_id' : 'none', workflowId: links.workflowId,
    environmentId: links.environmentId ?? envId, environmentName: links.environmentName ?? envName, minutes,
  } : null;

  // The results of the answer: the same table as the fields form, with the agent's status in each row.
  const scopedResult = scoped ? investigate.data : undefined;
  const scopedView: RequestView | null = scoped && scopedResult ? {
    identifier: scope.identifier?.trim() || undefined, role: scope.identifier?.trim() ? (scope.identifierRole === 'object_id' ? 'object_id' : 'correlation_id') : 'none',
    workflowId: scope.workflowId, systemId: scope.systemId, environmentId: scope.environmentId,
    environmentName: scopedResult.environmentName ?? envName, minutes: windowMinutes(scope, minutes),
    assist: { kind: kindLabel(scope.identifierRole), ...(scope.correlationId ? { followed: scope.correlationId } : {}) },
  } : null;
  const findings: Record<string, Finding> = Object.fromEntries(answerRows.filter((r) => r.systemName).map((r) => [r.systemName as string, toFinding(r)]));
  const agentOnly = scopedResult ? answerRows.filter((r) => !listedNames(scopedResult).has(r.systemName ?? '')) : [];

  const ownResults = state.phase === 'done' && state.answer ? ext?.results?.(state.answer, scopedResult, state.runId) : undefined;

  return (
    <div data-testid="ask-panel">
      <div className="rules" data-testid="read-only-rule" style={{ marginTop: 0, marginBottom: 16 }}><b>Read-only</b><span>Flowark only queries your tools with the read-only access set per tool in Settings → Connectors. It never writes, restarts or acknowledges anything.</span></div>
      <div className="assist">
        <div className="assist-head">
          <Spark /><h2>AI Assist</h2><span className="assist-badge">AI Assisted mode</span>
          <span style={{ flex: 1 }} />
          {state.trace && (
            <>
              <button className="link small" type="button" data-testid="trail-link" onClick={() => setTrail(true)}
                title={`${seconds(state.trace.durationMs)} · ${(state.trace.tokens.input + state.trace.tokens.output).toLocaleString('en-US')} tokens${state.trace.cost ? ` · $${state.trace.cost.toFixed(2)}` : ''}`}>
                Agent trail
              </button>
              <span className="muted small" aria-hidden="true">·</span>
            </>
          )}
        </div>
        {(clarifying || state.history.length > 0) && (
          <div className="chat" data-testid="ask-chat" aria-live="polite">
            <div className="bubble you">{text}</div>
            {state.history.map((h, i) => (
              <div key={i} className="chat-turn">
                <div className="bubble bot">{h.question}</div>
                <div className="bubble you">{h.answer}</div>
              </div>
            ))}
            {state.clarification && clarifying && (
              <div className="bubble bot" role="group" aria-label="Question from Flowark">
                <b>{state.clarification.question}</b>
                <div className="chips">
                  {state.clarification.options.map((o) => <button key={o.id} type="button" onClick={() => choose(o.id, o.label)}>{o.label}</button>)}
                </div>
                <div className="small muted">Please answer within 2 minutes, after that start a new question.{state.clarification.index && state.clarification.max ? ` Question ${state.clarification.index} of up to ${state.clarification.max}.` : ''}</div>
              </div>
            )}
          </div>
        )}
        <form className="askbox" onSubmit={(e) => { e.preventDefault(); if (clarifying) sendText(); else ask(text); }}>
          {clarifying ? (
            <input aria-label="Your answer" value={typed} maxLength={CLARIFY_TEXT_MAX} disabled={!state.clarification?.allowText} onChange={(e) => setTyped(e.target.value)} placeholder={state.clarification?.allowText ? 'Or type your answer here' : 'Choose one of the buttons above'} autoFocus />
          ) : ext?.composer ?? (
            <input aria-label="Ask Flowark" value={text} onChange={(e) => setText(e.target.value)} placeholder="AI Assist, e.g. What happened to order ORD-F58611?" />
          )}
          <button className="primary" type="submit" disabled={working || !(clarifying ? typed : text).trim()}>
            {working ? 'Asking…' : clarifying ? 'Send' : <><Spark />Ask</>}
          </button>
        </form>
        {ext?.under}
        <div className="defaults" style={{ marginTop: 8 }}>
          Unless you say otherwise:
          <select aria-label="Environment" value={envId || ''} onChange={(e) => setEnvironmentId(e.target.value)}>
            {(environments.data ?? []).map((e) => <option key={e.id} value={e.id}>{e.label || e.name}</option>)}
          </select>
          <TimeframePicker value={timeframe} onChange={(t) => { setTimeframe(t); setRangeError(null); }} />
        </div>
        {rangeError && <div className="alert err" role="alert" style={{ marginTop: 8 }}>{rangeError}</div>}
        {(state.phase === 'idle' || state.phase === 'error') && ext?.intro}
        {(state.phase === 'idle' || state.phase === 'error') && (ext?.starters ?? (
          <>
            <div className="chips">{EXAMPLES.map((q) => <button key={q} onClick={() => ask(q)}>{q}</button>)}</div>
            <p className="small muted" style={{ margin: '10px 0 0' }}>
              Ask about one id (what happened to it, was it created, where did it stop), a workflow or a system (is it healthy, what failed), or a region or cloud (is there an outage).
            </p>
          </>
        ))}
      </div>

      {state.phase !== 'error' && <ErrorAlert error={failure} />}

      {(working || state.phase === 'clarify') && (
        <div className="card" data-testid="ask-working">
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <strong>{planned.size ? `Checking ${planned.size} system${planned.size === 1 ? '' : 's'} · ${state.findings.length} done` : 'Working out what to check…'}</strong>
            {state.phase === 'clarify' && <span className="small muted">Waiting for your answer</span>}
            {(working || state.phase === 'clarify') && <button className="small" onClick={cancel}>Cancel</button>}
          </div>
          <div style={{ marginTop: 8 }}>
            {state.findings.map((f) => (
              <div key={f.systemId} className="row ask-line">
                <strong style={{ width: 180 }}>{f.systemName ?? `System ${f.systemId}`}</strong><Status finding={f} /><span className="small muted" title={f.summary}>{findingText(f)}</span>
              </div>
            ))}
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
            : <div className="card"><p className="small muted" style={{ margin: 0 }}>This question names no identifier, workflow or system, so there are no links to build. <button className="link small" onClick={onUseFields}>Use Manual search</button> to choose them.</p></div>}
        </>
      )}

      {state.phase === 'done' && state.answer && (
        <Summary answer={state.answer} rows={answerRows} usage={state.usage} runId={state.runId} onTrail={state.trace ? () => setTrail(true) : undefined} onSummary={() => setSummary(true)} onAsk={ask} />
      )}

      {state.phase === 'done' && state.answer && <StatusLegend />}

      {summary && state.answer && <IncidentSummary answer={state.answer} onClose={() => setSummary(false)} />}

      {ownResults}
      {!ownResults && state.phase === 'done' && scoped && (
        <>
          {investigate.isPending && <div className="empty">Loading the systems and links…</div>}
          <ErrorAlert error={investigate.error} />
          {scopedResult && scopedView && (
            <InvestigationResults
              productId={productId} result={scopedResult} request={scopedView} findings={findings} errorsOnly={errorsOnly}
              onErrorsOnly={(v) => { setErrorsOnly(v); investigate.mutate(investigationBody(scope, v)); }}
              onShowUndeployed={() => investigate.mutate({ ...investigationBody(scope, errorsOnly), showUndeployed: true })}
              onPickWorkflow={(id) => investigate.mutate({ ...investigationBody(scope, errorsOnly), workflowId: id })}
            />
          )}
          {agentOnly.length > 0 && <FindingsTable rows={agentOnly} title="Also checked by the agent, not in the table above" />}
          {investigate.isError && answerRows.length > 0 && <FindingsTable rows={answerRows} />}
        </>
      )}

      {!ownResults && ((state.phase === 'done' && !scoped) || (state.phase === 'error' && answerRows.length > 0)) && answerRows.length > 0 && (
        <>
          <FindingsTable rows={answerRows} />
          {state.phase === 'done' && (
            <p className="small muted" data-testid="ask-no-scope">
              Links need an identifier, a workflow or a system. <button className="link small" onClick={onUseFields}>Use Manual search</button> to choose one.
            </p>
          )}
        </>
      )}
      {trail && state.trace && <AgentTrailDrawer trace={state.trace} runId={state.runId} onClose={() => setTrail(false)} />}
    </div>
  );
}
