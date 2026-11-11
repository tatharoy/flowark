import type { ConnectionDto, HttpMethod, Protocol, WorkflowDetailDto, WorkflowRequest } from '../api/types';

/** What a call carries besides its ends: kept untouched when the form or the flow editor saves. */
export type ConnExtras = Pick<ConnectionDto, 'request' | 'response' | 'correlationMapping' | 'logHints'>;

export interface ConnDraft {
  fromSystemId: number | '';
  toSystemId: number | '';
  protocol: Protocol;
  mode: 'sync' | 'async';
  label: string;
  /** Environments the call is limited to; empty means everywhere. */
  environmentIds: number[];
  extras?: ConnExtras;
  /** Client-only: the call was split by inserting a system and its details should be checked. Never sent. */
  check?: boolean;
}

export interface Draft {
  name: string;
  description: string;
  entrySystemId: number | '';
  method: HttpMethod;
  endpoint: string;
  systemIds: number[];
  connections: ConnDraft[];
}

export function draftFrom(w?: WorkflowDetailDto): Draft {
  if (!w) {
    return { name: '', description: '', entrySystemId: '', method: 'POST', endpoint: '/', systemIds: [], connections: [] };
  }
  return {
    name: w.name,
    description: w.description ?? '',
    entrySystemId: w.entryPoint.systemId,
    method: w.entryPoint.method,
    endpoint: w.entryPoint.endpoint,
    systemIds: w.systems.map((s) => s.systemId),
    connections: w.connections.map((c) => ({
      fromSystemId: c.fromSystemId, toSystemId: c.toSystemId, protocol: c.protocol, mode: c.mode ?? 'sync', label: c.label ?? '',
      environmentIds: c.environmentIds ?? [],
      extras: {
        ...(c.request ? { request: c.request } : {}),
        ...(c.response ? { response: c.response } : {}),
        ...(c.correlationMapping ? { correlationMapping: c.correlationMapping } : {}),
        ...(c.logHints ? { logHints: c.logHints } : {}),
      },
    })),
  };
}

export function workflowRequest(d: Draft): WorkflowRequest {
  return {
    name: d.name.trim(),
    ...(d.description.trim() ? { description: d.description.trim() } : {}),
    entryPoint: { systemId: Number(d.entrySystemId), method: d.method, endpoint: d.endpoint.trim() || '/' },
    systemIds: d.systemIds,
    connections: d.connections
      .filter((c) => c.fromSystemId !== '' && c.toSystemId !== '')
      .map((c) => ({
        fromSystemId: Number(c.fromSystemId), toSystemId: Number(c.toSystemId), protocol: c.protocol, mode: c.mode,
        ...(c.label.trim() ? { label: c.label.trim() } : {}),
        ...(c.environmentIds && c.environmentIds.length ? { environmentIds: c.environmentIds } : {}),
        ...(c.extras ?? {}),
      })),
  };
}
