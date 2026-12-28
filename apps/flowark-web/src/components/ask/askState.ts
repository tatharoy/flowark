import type { AgentAnswer, AgentClarification, AgentConfidence, AgentFallback, AgentFinding, AgentPlan, AgentScope, AgentStatus, AgentTrace, AgentUsage, StreamEvent } from '../../api/askTypes';
import type { InvestigationRequest } from '../../api/types';
import type { Finding } from '../../pages/investigate/InvestigationResults';

export type AskPhase = 'idle' | 'working' | 'clarify' | 'done' | 'fallback' | 'error';

export interface AskState {
  phase: AskPhase;
  runId?: string;
  plan?: AgentPlan;
  /** Findings in the order they arrived, one per system (the last one for a system wins). */
  findings: AgentFinding[];
  clarification?: AgentClarification;
  /** The questions the user has answered in this run, oldest first. */
  history: Array<{ question: string; answer: string }>;
  answer?: AgentAnswer;
  usage?: AgentUsage;
  fallback?: AgentFallback;
  error?: string;
  /** The agent trail, the last event of a run (shown in the Agent trail drawer). */
  trace?: AgentTrace;
}

export const initialAsk: AskState = { phase: 'idle', findings: [], history: [] };

export type AskAction =
  | { type: 'start' }
  | { type: 'event'; event: StreamEvent }
  | { type: 'resume'; label?: string }
  | { type: 'fail'; message: string }
  | { type: 'end' }
  | { type: 'cancelled' }
  | { type: 'reset' };

export function askReducer(state: AskState, action: AskAction): AskState {
  switch (action.type) {
    case 'reset': return initialAsk;
    case 'start': return { ...initialAsk, phase: 'working' };
    case 'resume':
      return {
        ...state, phase: 'working', clarification: undefined,
        history: state.clarification ? [...state.history, { question: state.clarification.question, answer: action.label ?? '' }] : state.history,
      };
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
      // a system seen by several signals keeps one row, the most informative one (see PRIORITY)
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
    case 'trace': return { ...state, runId, trace: event.data };
  }
}

// failed beats an effect beats a confirmed ok; a system that was deliberately not read comes before one that could not be told
const PRIORITY: Record<AgentStatus, number> = { failed: 0, affected: 1, ok: 2, info: 2, not_applicable: 3, unknown: 4, not_reached: 5, not_checked: 6 };

const STATUS: Record<AgentStatus, { st: Finding['st']; label: string }> = {
  ok: { st: 'ok', label: 'OK' },
  failed: { st: 'err', label: 'Failed' },
  affected: { st: 'warn', label: 'Affected' },
  unknown: { st: 'unk', label: 'Unknown' },
  not_applicable: { st: 'na', label: 'Not read' },
  not_reached: { st: 'unk', label: 'Not reached' },
  not_checked: { st: 'unk', label: 'Not checked' },
  info: { st: 'na', label: 'Info' },
};
const CONF: Record<AgentConfidence, 'c' | 'i' | 'u'> = { confirmed: 'c', inferred: 'i', unknown: 'u' };

export const statusOf = (status: AgentStatus) => STATUS[status];
export const confOf = (c: AgentConfidence) => CONF[c];

/** One row, one line: longer text is cut here; the full text stays in the title and in the incident summary. */
export const LINE_MAX = 140;
export function oneLine(text: string, max = LINE_MAX): string {
  const t = text.replace(/\s+/g, ' ').trim();
  return t.length <= max ? t : `${t.slice(0, max - 1).trimEnd()}…`;
}

/** What a row says: the summary only, in one line. The reason, the evidence and any check error have their own places. */
export function findingText(f: AgentFinding): string {
  return oneLine(f.summary);
}

/** True when the scope names something to investigate (an identifier, a workflow or a system), so there are links to show. */
export const hasScope = (scope?: AgentScope): scope is AgentScope =>
  !!scope && !!(scope.identifier?.trim() || scope.workflowId || scope.systemId);

/** The kind of id decides the request: a known kind is sent as it is; any (or no kind) searches the correlation field or free text. */
const identifierPart = (scope: AgentScope): Partial<InvestigationRequest> =>
  scope.identifierRole === 'correlation_id' || scope.identifierRole === 'object_id' ? { identifierRole: scope.identifierRole } : { searchAnywhere: true };

/** The /investigations request the fields form would send for the same scope. */
export function investigationBody(scope: AgentScope, errorsOnly = false): InvestigationRequest {
  return {
    environmentId: scope.environmentId,
    ...(scope.identifier?.trim() ? { identifier: scope.identifier.trim(), ...identifierPart(scope) } : {}),
    ...(scope.workflowId ? { workflowId: scope.workflowId } : {}),
    ...(scope.systemId ? { systemId: scope.systemId } : {}),
    // an object id is followed to its correlation id (the one traces carry): trace links search that one
    ...(scope.correlationId?.trim() && scope.correlationId.trim() !== scope.identifier?.trim() ? { correlationId: scope.correlationId.trim() } : {}),
    ...(errorsOnly ? { errorsOnly: true } : {}),
    ...(scope.window ? { timeFrom: scope.window.from, timeTo: scope.window.to } : {}),
  };
}

/** The minutes the scope's window spans (for the "last N min" wording of the results). */
export const windowMinutes = (scope: AgentScope, fallback: number): number =>
  scope.window ? Math.max(1, Math.round((Date.parse(scope.window.to) - Date.parse(scope.window.from)) / 60_000)) || fallback : fallback;

export const tokensLine = (u: AgentUsage): string => {
  const cost = u.cost ? ` · ${u.cost.currency === 'USD' ? '$' : `${u.cost.currency} `}${u.cost.amount.toFixed(2)}` : '';
  return `AI: ${u.total.input.toLocaleString('en-US')} tokens in · ${u.total.output.toLocaleString('en-US')} out${cost}`;
};
