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
}

export type AgentStatus = 'ok' | 'failed' | 'affected' | 'unknown' | 'not_reached' | 'not_checked';
export type AgentConfidence = 'confirmed' | 'inferred' | 'unknown';

export interface AgentContact {
  ownerTeam?: string;
  pointOfContact?: string;
  escalationChannel?: string;
  docsUrl?: string;
  sla?: string;
  statusPageUrl?: string;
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
}

export interface AgentPlan {
  runId: string;
  summary?: string;
  steps: Array<{ id: string; systemId: number; signal: string; dependsOn?: string[]; group?: number }>;
}
export interface AgentClarification {
  runId: string;
  question: string;
  options: Array<{ id: string; label: string }>;
}
export interface AgentAnswer {
  runId: string;
  headline: string;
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

export type StreamEvent =
  | { type: 'plan'; runId: string; seq: number; data: AgentPlan }
  | { type: 'progress'; runId: string; seq: number; data: { stepId?: string; state: 'started' | 'finished'; message: string } }
  | { type: 'system_result'; runId: string; seq: number; data: AgentFinding }
  | { type: 'clarify'; runId: string; seq: number; data: AgentClarification }
  | { type: 'answer'; runId: string; seq: number; data: AgentAnswer }
  | { type: 'usage'; runId: string; seq: number; data: AgentUsage }
  | { type: 'fallback'; runId: string; seq: number; data: AgentFallback }
  | { type: 'error'; runId: string; seq: number; data: { code: string; message: string } };
