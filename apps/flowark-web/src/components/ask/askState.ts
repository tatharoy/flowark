import type { AgentAnswer, AgentClarification, AgentConfidence, AgentFallback, AgentFinding, AgentPlan, AgentStatus, AgentUsage, StreamEvent } from '../../api/askTypes';
import type { Finding } from '../../pages/investigate/InvestigationResults';

export type AskPhase = 'idle' | 'working' | 'clarify' | 'done' | 'fallback' | 'error';

export interface AskState {
  phase: AskPhase;
  runId?: string;
  plan?: AgentPlan;
  /** Findings in the order they arrived, one per system (the last one for a system wins). */
  findings: AgentFinding[];
  clarification?: AgentClarification;
  answer?: AgentAnswer;
  usage?: AgentUsage;
  fallback?: AgentFallback;
  error?: string;
}

export const initialAsk: AskState = { phase: 'idle', findings: [] };

export type AskAction =
  | { type: 'start' }
  | { type: 'event'; event: StreamEvent }
  | { type: 'resume' }
  | { type: 'fail'; message: string }
  | { type: 'end' }
  | { type: 'cancelled' }
  | { type: 'reset' };

export function askReducer(state: AskState, action: AskAction): AskState {
  switch (action.type) {
    case 'reset': return initialAsk;
    case 'start': return { ...initialAsk, phase: 'working' };
    case 'resume': return { ...state, phase: 'working', clarification: undefined };
    case 'fail': return { ...state, phase: 'error', error: action.message };
    case 'cancelled':
      return state.answer ? { ...state, phase: 'done' }
        : { ...state, phase: 'error', error: 'Stopped. The systems that were not checked stay Unknown; use the links.' };
    case 'end':
      // the stream closed without an answer, a fallback or a question
      return state.phase === 'working' ? { ...state, phase: 'error', error: state.error ?? 'The run ended before an answer. Use the links.' } : state;
    case 'event': return onEvent(state, action.event);
  }
}

function onEvent(state: AskState, event: StreamEvent): AskState {
  const runId = event.runId;
  switch (event.type) {
    case 'plan': return { ...state, runId, plan: event.data };
    case 'progress': return { ...state, runId };
    case 'system_result': {
      // a system seen by several signals keeps one row: a failure beats an effect beats a confirmed ok beats "could not tell"
      const known = state.findings.find((f) => f.systemId === event.data.systemId);
      if (known && PRIORITY[known.status] < PRIORITY[event.data.status]) return { ...state, runId };
      const rest = state.findings.filter((f) => f.systemId !== event.data.systemId);
      return { ...state, runId, findings: [...rest, event.data] };
    }
    case 'clarify': return { ...state, runId, phase: 'clarify', clarification: event.data };
    case 'answer': return { ...state, runId, phase: 'done', answer: event.data, clarification: undefined };
    case 'usage': return { ...state, runId, usage: event.data };
    case 'fallback': return { ...state, runId, phase: 'fallback', fallback: event.data };
    case 'error': return { ...state, runId, error: event.data.message, phase: state.answer || state.findings.length ? state.phase : 'error' };
  }
}

const PRIORITY: Record<AgentStatus, number> = { failed: 0, affected: 1, ok: 2, unknown: 3, not_reached: 4, not_checked: 5 };

const STATUS: Record<AgentStatus, { st: Finding['st']; label: string }> = {
  ok: { st: 'ok', label: 'OK' },
  failed: { st: 'err', label: 'Failed' },
  affected: { st: 'warn', label: 'Affected' },
  unknown: { st: 'unk', label: 'Unknown' },
  not_reached: { st: 'unk', label: 'Not reached' },
  not_checked: { st: 'unk', label: 'Not checked' },
};
const CONF: Record<AgentConfidence, 'c' | 'i' | 'u'> = { confirmed: 'c', inferred: 'i', unknown: 'u' };

export const statusOf = (status: AgentStatus) => STATUS[status];
export const confOf = (c: AgentConfidence) => CONF[c];

/** What a row says: the summary, the reason when it adds something, and why a system could not be checked. */
export function findingText(f: AgentFinding): string {
  const parts = [f.summary];
  if (f.reason && !f.summary.toLowerCase().includes(f.reason.toLowerCase())) parts.push(f.reason);
  if (f.checkError) parts.push(f.checkError.message);
  return parts.join(' ');
}

export const tokensLine = (u: AgentUsage): string => {
  const cost = u.cost ? ` · ${u.cost.currency === 'USD' ? '$' : `${u.cost.currency} `}${u.cost.amount.toFixed(2)}` : '';
  return `AI: ${u.total.input.toLocaleString('en-US')} tokens in · ${u.total.output.toLocaleString('en-US')} out${cost}`;
};
