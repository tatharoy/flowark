/** Agent-driven Investigate: the request and the stream events (contracts `flowark/v1`, docs/schema/agents). */
import type { InvestigationResult } from './types';

export interface AskRequest {
  question: string;
  environmentId: number;
  timeFrom?: string;
  timeTo?: string;
  identifier?: string;
  workflowId?: number;
  systemId?: number;
  /** The library prompt the question was made from, unchanged: the server finds its query. */
  promptKey?: string;
  /** Blank name to what was picked: system and workflow names, ids as typed. */
  promptValues?: Record<string, string>;
}

/** `not_applicable`: a system judged from dashboards only (database, broker, storage...) with none attached: shown as "Not read". */
export type AgentStatus = 'ok' | 'failed' | 'affected' | 'unknown' | 'not_applicable' | 'not_reached' | 'not_checked'
  /** A saved query's result: neither OK nor failed. */
  | 'info';
/** The overall verdict, computed by the agent from the findings. */
export type AgentVerdict = 'success' | 'failed' | 'unclear' | 'info';
export type AgentConfidence = 'confirmed' | 'inferred' | 'unknown';

export interface AgentContact {
  ownerTeam?: string;
  pointOfContact?: string;
  escalationChannel?: string;
  docsUrl?: string;
  sla?: string;
  statusPageUrl?: string;
}

export type CheckKind = 'response_time' | 'errors' | 'problems' | 'dashboard';
/** One check of a question that names several. */
export interface AgentCheck {
  kind: CheckKind;
  status: AgentStatus;
  value?: string | null;
  note?: string | null;
  linkId?: string | null;
  url?: string | null;
}
/** What the saved query behind a prompt did, for Show query. Never any rows. */
export interface QueryRun {
  promptKey: string;
  query: string;
  rows: number;
  durationMs: number;
  error?: string | null;
}

/** One system's typed result (the `Finding` contract). */
export interface AgentFinding {
  runId: string;
  stepId?: string;
  systemId: number;
  systemName?: string;
  signal?: 'logs' | 'trace' | 'health';
  status: AgentStatus;
  confidence: AgentConfidence;
  reason?: string;
  summary: string;
  evidence?: string[];
  sources?: Array<{ tool: string; kind: string; queryId?: string }>;
  linkIds?: string[];
  checkError?: { code: string; message: string };
  tokens?: { input: number; output: number };
  contact?: AgentContact;
  observedFrom?: string;
  checks?: AgentCheck[];
  run?: QueryRun;
}

export interface AgentPlan {
  runId: string;
  summary?: string;
  steps: Array<{ id: string; systemId: number; signal: string; dependsOn?: string[]; group?: number }>;
}
export interface AgentClarification {
  runId: string;
  question: string;
  /** Which question of the run this is (1-based) and the most the agent may ask; absent from older agents. */
  index?: number;
  max?: number;
  /** True when the user may type "something else" (sent as optionId `other` with `text`). */
  allowText?: boolean;
  options: Array<{ id: string; label: string }>;
}
/** What the question was about, resolved by the agent: the same scope the fields form would send to /investigations. */
export interface AgentScope {
  identifier?: string;
  /** What kind of identifier it is: the primary key of a resource (object id, the default) or one id that follows a request (correlation id). */
  identifierRole?: 'correlation_id' | 'object_id' | 'any';
  /** The correlation id the agent found in the first lines and followed to the other systems. */
  correlationId?: string;
  workflowId?: number;
  systemId?: number;
  environmentId: number;
  window?: { from: string; to: string };
}
export interface AgentAnswer {
  runId: string;
  /** Present when the question named an identifier, workflow or system: the links of that scope are shown with the answer. */
  scope?: AgentScope;
  verdict?: AgentVerdict;
  headline: string;
  /** One line from the trace: how the request moved through the systems and where a span failed. */
  flow?: string;
  cause?: string;
  impact?: string;
  causeConfidence?: AgentConfidence;
  systems: AgentFinding[];
  followUps?: string[];
  assumptions?: string[];
}
export interface AgentUsage {
  runId: string;
  total: { input: number; output: number };
  agents: Array<{ agent: string; model?: string; tokens: { input: number; output: number } }>;
  reads: number;
  cost?: { amount: number; currency: string; source: 'gateway' | 'price_list' };
}
export interface AgentFallback {
  reason: string;
  message: string;
  /** The MVP links, when the question named an identifier, workflow or system. */
  result?: InvestigationResult;
}

/** One step of a run in the agent trail. Children point at their parent; times are milliseconds after the request arrived. */
export interface TraceSpan {
  id: string;
  parentId?: string;
  kind: 'request' | 'orchestrator' | 'clarify' | 'flowark_api' | 'subagent' | 'tool' | 'attempt';
  name: string;
  agent?: string;
  model?: string;
  /** How a subagent judged what it read: in code (no AI, no tokens) or with a model. */
  judge?: 'code' | 'model';
  startMs: number;
  durationMs: number;
  tokens?: { input: number; output: number };
  cost?: number;
  status: 'ok' | 'failed' | 'timeout' | 'refused' | 'skipped' | 'cancelled';
  error?: string;
  attempt?: number;
  /** The exact CLI command, never a secret. */
  command?: string;
  exitCode?: number;
  rows?: number;
  /** PII-masked text, only at logging level full. */
  input?: string;
  output?: string;
}
/** The agent trail of one run, sent once when it ends, whatever the outcome. Nothing is stored. */
export interface AgentTrace {
  status: 'answered' | 'failed' | 'timed_out' | 'cancelled' | 'fallback';
  reason?: string;
  startedAt: string;
  durationMs: number;
  tokens: { input: number; output: number };
  cost?: number;
  reads: number;
  readsLimit?: number;
  timeLimitMs?: number;
  level?: 'metadata' | 'full';
  spans: TraceSpan[];
}

export type StreamEvent =
  | { type: 'plan'; runId: string; seq: number; data: AgentPlan }
  | { type: 'progress'; runId: string; seq: number; data: { stepId?: string; state: 'started' | 'finished'; message: string } }
  | { type: 'system_result'; runId: string; seq: number; data: AgentFinding }
  | { type: 'clarify'; runId: string; seq: number; data: AgentClarification }
  | { type: 'answer'; runId: string; seq: number; data: AgentAnswer }
  | { type: 'usage'; runId: string; seq: number; data: AgentUsage }
  | { type: 'fallback'; runId: string; seq: number; data: AgentFallback }
  | { type: 'error'; runId: string; seq: number; data: { code: string; message: string } }
  | { type: 'trace'; runId: string; seq: number; data: AgentTrace };
