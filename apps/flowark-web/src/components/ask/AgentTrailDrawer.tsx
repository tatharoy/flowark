import { useMemo, useState } from 'react';
import type { AgentTrace, TraceSpan } from '../../api/askTypes';

/** What "judged in code" means, said where a subagent row opens. */
export const JUDGED_IN_CODE = 'Judged in code, no AI: a log line fails on level ERROR or FATAL, an HTTP status 400 to 599, or an error word such as failed, exception, timeout or cannot. No model, no tokens; the same lines always give the same verdict.';

const RUN_STATUS: Record<AgentTrace['status'], { label: string; cls: string }> = {
  answered: { label: 'Answered', cls: 'ok' },
  failed: { label: 'Failed', cls: 'err' },
  timed_out: { label: 'Timed out', cls: 'warn' },
  cancelled: { label: 'Cancelled', cls: 'unk' },
  fallback: { label: 'Links only', cls: 'unk' },
};

const STEP_STATUS: Record<TraceSpan['status'], { label: string; cls: string }> = {
  ok: { label: 'OK', cls: 'ok' },
  failed: { label: 'Failed', cls: 'err' },
  timeout: { label: 'Timed out', cls: 'warn' },
  refused: { label: 'Not allowed', cls: 'err' },
  skipped: { label: 'Skipped', cls: 'unk' },
  cancelled: { label: 'Cancelled', cls: 'unk' },
};

const KIND_ICON: Record<TraceSpan['kind'], string> = {
  request: '⇥', orchestrator: '◆', clarify: '?', flowark_api: '↔', subagent: '●', tool: '▸', attempt: '·',
};

export const seconds = (ms: number): string => (ms < 1000 ? `${ms} ms` : `${(ms / 1000).toFixed(1)} s`);
const tokensText = (t?: { input: number; output: number }): string => (t ? `${t.input.toLocaleString('en-US')} / ${t.output.toLocaleString('en-US')}` : '');

/** The tokens of the orchestrator and of the subagents, and their sum (it must equal the run's total). */
export function tokenSplit(trace: AgentTrace): { orchestrator: [number, number]; subagents: [number, number]; sum: [number, number] } {
  const add = (spans: TraceSpan[]): [number, number] => spans.reduce<[number, number]>((a, s) => [a[0] + (s.tokens?.input ?? 0), a[1] + (s.tokens?.output ?? 0)], [0, 0]);
  const orchestrator = add(trace.spans.filter((s) => s.kind === 'orchestrator'));
  const subagents = add(trace.spans.filter((s) => s.kind !== 'orchestrator'));
  return { orchestrator, subagents, sum: [orchestrator[0] + subagents[0], orchestrator[1] + subagents[1]] };
}

/** The slowest step that is not just the container of others (a model call, a tool read or a wait for the user). */
export function slowest(trace: AgentTrace): TraceSpan | undefined {
  return trace.spans.filter((s) => ['orchestrator', 'clarify', 'tool', 'flowark_api'].includes(s.kind)).sort((a, b) => b.durationMs - a.durationMs)[0];
}

interface Props {
  trace: AgentTrace;
  runId?: string;
  onClose: () => void;
}

/** The agent trail of one run, from the right like the connector drawer: every step as a row, children indented under their parent. */
export function AgentTrailDrawer({ trace, runId, onClose }: Props) {
  const [open, setOpen] = useState<Set<string>>(new Set());
  const [errorsOnly, setErrorsOnly] = useState(trace.status !== 'answered');
  const [copied, setCopied] = useState(false);
  const kids = useMemo(() => {
    const map = new Map<string | undefined, TraceSpan[]>();
    trace.spans.forEach((s) => map.set(s.parentId, [...(map.get(s.parentId) ?? []), s]));
    return map;
  }, [trace]);
  // with Errors only, a row shows when it or one of its descendants did not end OK
  const troubled = useMemo(() => {
    const out = new Set<string>();
    const visit = (s: TraceSpan): boolean => {
      const bad = (kids.get(s.id) ?? []).map(visit).some(Boolean) || s.status !== 'ok';
      if (bad) out.add(s.id);
      return bad;
    };
    (kids.get(undefined) ?? []).forEach(visit);
    return out;
  }, [kids]);
  const total = Math.max(trace.durationMs, 1);
  const split = tokenSplit(trace);
  const slow = slowest(trace);
  const status = RUN_STATUS[trace.status];
  const json = JSON.stringify({ runId, ...trace }, null, 2);
  const toggle = (id: string) => setOpen((o) => { const n = new Set(o); if (n.has(id)) n.delete(id); else n.add(id); return n; });

  const download = () => {
    const url = URL.createObjectURL(new Blob([json], { type: 'application/json' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = `agent-trail-${runId ?? 'run'}.json`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const rows = (parent: string | undefined, depth: number): JSX.Element[] =>
    (kids.get(parent) ?? []).filter((s) => !errorsOnly || troubled.has(s.id)).flatMap((s) => {
      const st = STEP_STATUS[s.status];
      const expanded = open.has(s.id);
      return [
        <div key={s.id} className={`trail-step ${s.status !== 'ok' ? 'bad' : ''}`} data-testid={`trail-${s.id}`}>
          <button type="button" className="trail-row" aria-expanded={expanded} onClick={() => toggle(s.id)} style={{ paddingLeft: 8 + depth * 18 }}>
            <span className="trail-caret" aria-hidden="true">{expanded ? '▾' : '▸'}</span>
            <span className="trail-icon" aria-hidden="true">{KIND_ICON[s.kind]}</span>
            <span className="trail-name">{s.name}
              {s.model && <span className="trail-tag">{s.model}</span>}
              {s.judge === 'code' && <span className="trail-tag">Judged in code, no AI</span>}
            </span>
            <span className="trail-num">{seconds(s.durationMs)}</span>
            <span className="trail-num">{tokensText(s.tokens)}</span>
            <span className={`st ${st.cls}`}>{st.label}</span>
            <span className="trail-bar" aria-hidden="true"><i style={{ left: `${(s.startMs / total) * 100}%`, width: `${Math.max(0.6, (s.durationMs / total) * 100)}%` }} /></span>
          </button>
          {expanded && (
            <dl className="trail-detail" data-testid={`trail-detail-${s.id}`}>
              {s.agent && <><dt>Agent</dt><dd>{s.agent}</dd></>}
              {s.model && <><dt>Model</dt><dd>{s.model}{s.cost !== undefined ? ` · $${s.cost.toFixed(4)}` : ''}</dd></>}
              {s.tokens && <><dt>Tokens in / out</dt><dd>{tokensText(s.tokens)}</dd></>}
              {s.judge && <><dt>Judged</dt><dd>{s.judge === 'code' ? JUDGED_IN_CODE : `By a model (${s.model ?? 'see the model rows below'}).`}</dd></>}
              <dt>When</dt><dd>{seconds(s.startMs)} after the request, took {seconds(s.durationMs)}</dd>
              {s.attempt !== undefined && <><dt>Attempt</dt><dd>{s.attempt}</dd></>}
              {s.command && <><dt>Command</dt><dd><pre className="trail-pre">{s.command}</pre><span className="small muted">Keys and tokens travel in the environment, never in the command.</span></dd></>}
              {s.exitCode !== undefined && <><dt>Exit code</dt><dd>{s.exitCode}</dd></>}
              {s.rows !== undefined && <><dt>Rows</dt><dd>{s.rows}</dd></>}
              {s.error && <><dt>Error</dt><dd className="trail-error">{s.error}</dd></>}
              {s.input && <><dt>{s.kind === 'orchestrator' ? 'Prompt' : 'Given'}</dt><dd><pre className="trail-pre">{s.input}</pre></dd></>}
              {s.output && <><dt>{s.kind === 'orchestrator' ? 'Reply' : 'Returned'}</dt><dd><pre className="trail-pre">{s.output}</pre></dd></>}
              {!s.input && !s.output && trace.level === 'metadata' && <><dt>Text</dt><dd className="small muted">Not kept at logging level metadata.</dd></>}
            </dl>
          )}
        </div>,
        ...rows(s.id, depth + 1),
      ];
    });

  return (
    <>
      <div className="drawer-backdrop" onClick={onClose} />
      <aside className="drawer stack trail-drawer" aria-label="Agent trail">
        <div className="row" style={{ justifyContent: 'space-between', alignItems: 'center' }}>
          <h2 style={{ margin: 0 }}>Agent trail <span className={`st ${status.cls}`} data-testid="trail-status">{status.label}</span></h2>
          <span className="row" style={{ gap: 6 }}>
            <button className="small" type="button" onClick={() => { void navigator.clipboard?.writeText(json); setCopied(true); }}>{copied ? 'Copied' : 'Copy JSON'}</button>
            <button className="small" type="button" onClick={download}>Download</button>
            <button className="small" type="button" aria-label="Close" onClick={onClose}>✕</button>
          </span>
        </div>
        <div className="small muted" data-testid="trail-meta">
          {runId && <span className="mono">{runId}</span>} · asked {new Date(trace.startedAt).toISOString().replace('T', ' ').slice(0, 19)} UTC
          · {seconds(trace.durationMs)} end to end · {tokensText(trace.tokens)} tokens{trace.cost ? ` · $${trace.cost.toFixed(2)}` : ''}
          · {trace.reads}{trace.readsLimit ? ` of ${trace.readsLimit}` : ''} reads{trace.timeLimitMs ? ` · time limit ${seconds(trace.timeLimitMs)}` : ''}
        </div>
        {trace.reason && <div className={`alert ${trace.status === 'timed_out' ? 'warn' : trace.status === 'failed' ? 'err' : ''}`} data-testid="trail-reason">{trace.reason}</div>}
        <label className="inline-check small"><input type="checkbox" checked={errorsOnly} onChange={(e) => setErrorsOnly(e.target.checked)} /> Errors only</label>
        <div className="trail-head small muted"><span>Step</span><span>Time</span><span>Tokens in / out</span><span>Status</span><span>When</span></div>
        <div className="trail-list">{rows(undefined, 0)}</div>
        {errorsOnly && troubled.size === 0 && <p className="small muted">Every step ended OK.</p>}
        <div className="small" data-testid="trail-totals">
          <b>Tokens:</b> orchestrator {tokensText({ input: split.orchestrator[0], output: split.orchestrator[1] })} + subagents and tools{' '}
          {tokensText({ input: split.subagents[0], output: split.subagents[1] })} = {tokensText({ input: split.sum[0], output: split.sum[1] })}
          {(split.sum[0] !== trace.tokens.input || split.sum[1] !== trace.tokens.output) && <span className="muted"> (the run total is {tokensText(trace.tokens)})</span>}.
          {slow && <> <b>Slowest step:</b> {slow.name}, {seconds(slow.durationMs)} of {seconds(trace.durationMs)}.</>}
          <span className="muted"> Subagents of one wave run at the same time, so their times overlap: the bars show when each ran.</span>
        </div>
      </aside>
    </>
  );
}
