import { useRef, useState, type ReactNode } from 'react';
import type { ConnectionDto, ProtocolFamily, TopologyEdge, TopologyView } from '../api/types';
import { protocolFamily } from '../api/types';
import { Icon, iconFor, type IconSource } from '../icons';

const NODE_W = 160;
const NODE_H = 46;
const COL_GAP = 130;
const ROW_GAP = 60;
const PAD = 16;

const TYPE_COLORS: Record<string, string> = {
  application: 'var(--node-app)',
  database: 'var(--node-db)',
  messaging: 'var(--node-msg)',
  integration: 'var(--node-integration)',
  cache: 'var(--node-cache)',
  gateway: 'var(--node-gateway)',
  external: 'var(--node-external)',
};
const colorOf = (type?: string) => TYPE_COLORS[type ?? ''] ?? 'var(--node-other)';

/** What the graph knows about a system beyond the topology itself: used for icons and hover details. */
export interface SystemInfo extends IconSource {
  id: number;
  name: string;
  description?: string | null;
}
export type SystemInfos = Record<number, SystemInfo>;
/** Extra text for a node subtitle, keyed by system id (kept for callers that only have notes). */
export type NodeNotes = Record<number, string>;

interface Placed { systemId: number; name: string; type?: string; entryPoint?: boolean; deployed?: boolean | null; col: number; row: number; x: number; y: number; h: number }

/**
 * Layers by distance from the entry point (or from systems nothing points to) so flows read left to right.
 * `heights` lets a node that receives many calls grow taller so each call can arrive at its own point.
 */
export function layout(view: TopologyView, heights: Map<number, number> = new Map()): Placed[] {
  const depth = new Map<number, number>();
  const incoming = new Set(view.edges.map((e) => e.toSystemId));
  const roots = view.nodes.filter((n) => n.entryPoint).map((n) => n.systemId);
  if (roots.length === 0) roots.push(...view.nodes.filter((n) => !incoming.has(n.systemId)).map((n) => n.systemId));
  if (roots.length === 0 && view.nodes.length) roots.push(view.nodes[0].systemId);
  roots.forEach((r) => depth.set(r, 0));
  const queue = [...roots];
  while (queue.length) {
    const id = queue.shift()!;
    for (const e of view.edges) {
      if (e.fromSystemId === id && !depth.has(e.toSystemId)) {
        depth.set(e.toSystemId, (depth.get(id) ?? 0) + 1);
        queue.push(e.toSystemId);
      }
    }
  }
  const maxDepth = Math.max(0, ...depth.values());
  const cursor = new Map<number, number>();
  const rowsInCol = new Map<number, number>();
  return view.nodes.map((n) => {
    const col = depth.get(n.systemId) ?? maxDepth + 1;
    const row = rowsInCol.get(col) ?? 0;
    rowsInCol.set(col, row + 1);
    const h = heights.get(n.systemId) ?? NODE_H;
    const y = cursor.get(col) ?? PAD;
    cursor.set(col, y + h + ROW_GAP);
    return { ...n, col, row, x: PAD + col * (NODE_W + COL_GAP), y, h };
  });
}

/** One drawn arrow: a single call, or several calls between the same systems folded into one. */
export interface EdgeItem { key: string; from: number; to: number; protocol?: string; mode?: string; edges: TopologyEdge[]; collapsed: boolean }

/**
 * Calls with the same direction, protocol and mode between two systems (for example five inserts into five tables) are
 * folded into one arrow. Expanding either end shows them one by one.
 */
export function buildItems(edges: TopologyEdge[], expanded: Set<number>): EdgeItem[] {
  const groups = new Map<string, TopologyEdge[]>();
  for (const e of edges) {
    const k = `${e.fromSystemId}>${e.toSystemId}|${e.protocol}|${e.mode}`;
    groups.set(k, [...(groups.get(k) ?? []), e]);
  }
  const items: EdgeItem[] = [];
  groups.forEach((list, k) => {
    const first = list[0];
    const open = expanded.has(first.fromSystemId) || expanded.has(first.toSystemId);
    if (list.length > 1 && !open) {
      items.push({ key: k, from: first.fromSystemId, to: first.toSystemId, protocol: first.protocol, mode: first.mode, edges: list, collapsed: true });
    } else {
      list.forEach((e, i) => items.push({ key: `${k}#${i}`, from: e.fromSystemId, to: e.toSystemId, protocol: e.protocol, mode: e.mode, edges: [e], collapsed: false }));
    }
  });
  return items;
}

const UNITS: Record<ProtocolFamily, string> = {
  api: 'calls', messaging: 'topics', database: 'tables', cache: 'keys', storage: 'buckets', file: 'files', other: 'calls',
};
const unitOf = (protocol?: string) => UNITS[protocolFamily(protocol)];

export const protocolLabel = (p?: string) => (p ?? '').replace(/_/g, ' ');

/** The one thing a connection reaches: a path, a table, a topic or a queue, depending on the protocol. */
export function detailOf(c: Pick<ConnectionDto, 'protocol' | 'label' | 'logHints'> | undefined, edge?: Pick<TopologyEdge, 'label' | 'protocol'>): string {
  const protocol = c?.protocol ?? edge?.protocol;
  const label = c?.label ?? edge?.label ?? '';
  const topic = c?.logHints?.request?.topic;
  const group = c?.logHints?.request?.consumerGroup;
  const family = protocolFamily(protocol);
  if (family === 'messaging') {
    const where = topic || label;
    return [where, group ? `group ${group}` : ''].filter(Boolean).join(' · ');
  }
  if (family === 'database') {
    if (!label) return '';
    // a statement such as "INSERT ledger_entries" already says what it does; a bare name is a table
    return /^(insert|update|delete|select|merge|upsert)\b/i.test(label) ? label : `table ${label.replace(/^table\s+/i, '')}`;
  }
  return label;
}

function Chips({ items }: { items?: Array<string | null | undefined> | null }) {
  const list = (items ?? []).filter((x): x is string => !!x);
  return list.length ? <>{list.map((x) => <span className="chip" key={x}>{x}</span>)}</> : <span className="muted small">none</span>;
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return <div style={{ marginTop: 6 }}><div className="wiz-label" style={{ marginBottom: 2 }}>{title}</div>{children}</div>;
}

/** Everything the workflow JSON says about one connection. Shown on hover. */
export function ConnectionDetails({ c }: { c?: ConnectionDto }) {
  if (!c) return <div className="muted small">No further details.</div>;
  const req = c.logHints?.request;
  const res = c.logHints?.response;
  return (
    <div className="small">
      <strong>{c.fromSystemName} → {c.toSystemName}</strong>
      <div className="muted">{protocolLabel(c.protocol)} · {c.mode ?? 'sync'}</div>
      <Section title="Request fields"><Chips items={c.request?.fields} /></Section>
      {c.request?.identifierField && <Section title="Identifier field"><span className="chip">{c.request.identifierField}</span></Section>}
      {(req?.params ?? []).length > 0 && <Section title="Parameters"><Chips items={req!.params!.map((p) => `${p.name}${p.location ? ` (${p.location})` : ''}`)} /></Section>}
      {(req?.headers ?? []).length > 0 && <Section title="Headers"><Chips items={req!.headers!.map((h) => h.name)} /></Section>}
      {req?.topic && <Section title="Topic or queue"><span className="chip">{req.topic}</span>{req.consumerGroup && <span className="chip">group {req.consumerGroup}</span>}</Section>}
      <Section title="Response">
        <div>Success <Chips items={(c.response?.successCodes ?? res?.success?.statusCodes ?? []).map(String)} /></div>
        <div>Error <Chips items={(c.response?.errorCodes ?? res?.failure?.statusCodes ?? []).map(String)} /></div>
        {(c.response?.responseFields ?? []).length > 0 && <div>Fields <Chips items={c.response!.responseFields} /></div>}
      </Section>
      {c.correlationMapping && <Section title="Correlation"><span className="chip">{c.correlationMapping.upstreamField}</span> → <span className="chip">{c.correlationMapping.downstreamField}</span></Section>}
    </div>
  );
}

function NodeDetails({ id, name, type, entry, info }: { id: number; name: string; type?: string; entry?: boolean; info?: SystemInfo }) {
  const meta = Object.entries(info?.metadata ?? {}).filter(([k, v]) => k !== 'icon' && v !== null && typeof v !== 'object');
  return (
    <div className="small" data-system={id}>
      <strong>{name}</strong> <span className="muted">{type}{entry ? ' · entry point' : ''}</span>
      {info?.description && <div className="muted">{info.description}</div>}
      {info?.platformName && <Section title="Platform"><span className="chip">{info.platformName}</span></Section>}
      {meta.length > 0 && <Section title="Metadata">{meta.map(([k, v]) => <div key={k}><span className="muted">{k}</span> {String(v)}</div>)}</Section>}
    </div>
  );
}

interface Tip { x: number; y: number; content: ReactNode }

/**
 * Read-only workflow diagram: icon and name per system, arrows with protocol and endpoint. Everything else from the
 * workflow JSON appears in a hover card. Wide flows scroll horizontally inside the container.
 */
const STATUS_COLOR = { ok: 'var(--success)', warn: 'var(--warning)', err: 'var(--error)', unk: 'var(--fg-tertiary)' } as const;

export function TopologyGraph({ view, systems = {}, connections = [], status }: {
  view: TopologyView;
  systems?: SystemInfos;
  connections?: ConnectionDto[];
  /** Post-MVP: a health status per system id, drawn as the node's border colour and a dot. */
  status?: Record<number, 'ok' | 'warn' | 'err' | 'unk'>;
  /** @deprecated kept so older callers still compile; subtitles are no longer drawn */
  notes?: NodeNotes;
}) {
  const [expanded, setExpanded] = useState<Set<number>>(new Set());
  const items = buildItems(view.edges, expanded);
  const arrivals = new Map<number, EdgeItem[]>();
  items.forEach((it) => arrivals.set(it.to, [...(arrivals.get(it.to) ?? []), it]));
  const heights = new Map<number, number>();
  arrivals.forEach((list, id) => { if (list.length > 1) heights.set(id, Math.max(NODE_H, list.length * 20 + 12)); });
  const nodes = layout(view, heights);
  const byId = new Map(nodes.map((n) => [n.systemId, n]));
  const connById = new Map(connections.map((c) => [c.id, c]));
  const wrap = useRef<HTMLDivElement>(null);
  const [tip, setTip] = useState<Tip | null>(null);
  const width = Math.max(...nodes.map((n) => n.x + NODE_W), 420) + PAD;
  const height = Math.max(...nodes.map((n) => n.y + n.h), 120) + PAD;
  const types = [...new Set(nodes.map((n) => n.type).filter((t): t is string => !!t))];

  // how many calls each system hides while folded (shown as a badge on the system)
  const folded = new Map<number, number>();
  buildItems(view.edges, new Set()).filter((i) => i.collapsed).forEach((i) => {
    folded.set(i.from, (folded.get(i.from) ?? 0) + i.edges.length);
    folded.set(i.to, (folded.get(i.to) ?? 0) + i.edges.length);
  });
  const toggle = (id: number) => setExpanded((prev) => { const n = new Set(prev); if (n.has(id)) n.delete(id); else n.add(id); return n; });

  const show = (e: React.MouseEvent, content: ReactNode) => {
    const box = wrap.current?.getBoundingClientRect();
    if (!box) return;
    setTip({ x: e.clientX - box.left + 14, y: e.clientY - box.top + 14, content });
  };

  // departure offsets so calls from one system to the same system do not overlap
  const departures = new Map<string, EdgeItem[]>();
  items.forEach((it) => departures.set(`${it.from}>${it.to}`, [...(departures.get(`${it.from}>${it.to}`) ?? []), it]));

  return (
    <div>
      <div className="card" style={{ padding: 12, position: 'relative' }} ref={wrap} onMouseLeave={() => setTip(null)}>
        <div className="topo-scroll" data-testid="topology-scroll">
          <svg width={width} height={height} viewBox={`0 0 ${width} ${height}`} role="img" aria-label={`Topology of ${view.workflowName}`}>
            <defs>
              <marker id="arrow" markerWidth="9" markerHeight="9" refX="8" refY="4.5" orient="auto">
                <path d="M0,0 L9,4.5 L0,9 z" fill="var(--fg-tertiary)" />
              </marker>
            </defs>
            {items.map((it) => {
              const a = byId.get(it.from);
              const b = byId.get(it.to);
              if (!a || !b) return null;
              const forward = b.x >= a.x;
              const x1 = forward ? a.x + NODE_W : a.x;
              const x2 = forward ? b.x : b.x + NODE_W;
              const dep = departures.get(`${it.from}>${it.to}`) ?? [it];
              const y1 = a.y + a.h / 2 + (dep.indexOf(it) - (dep.length - 1) / 2) * 10;
              const into = arrivals.get(it.to) ?? [it];
              const slot = into.indexOf(it);
              const y2 = into.length > 1 ? b.y + (b.h / into.length) * (slot + 0.5) : b.y + b.h / 2;
              const mx = (x1 + x2) / 2;
              const my = (y1 + y2) / 2;
              const first = it.edges[0];
              const conn = connById.get(first.connectionId);
              const detail = it.collapsed ? `${it.edges.length} ${unitOf(it.protocol)}` : detailOf(conn, first);
              const noCorrelation = it.edges.some((e) => e.hasCorrelationMapping === false);
              const halo = { paintOrder: 'stroke', stroke: 'var(--surface)', strokeWidth: 4, strokeLinejoin: 'round' } as const;
              const hover = (ev: React.MouseEvent) => show(ev, it.collapsed
                ? (
                  <div className="small">
                    <strong>{it.edges.length} {unitOf(it.protocol)}</strong> <span className="muted">click a system to expand</span>
                    {it.edges.map((e) => (
                      <div key={e.connectionId} style={{ marginTop: 8 }}>
                        <span className="chip">{detailOf(connById.get(e.connectionId), e)}</span>
                        <ConnectionDetails c={connById.get(e.connectionId)} />
                      </div>
                    ))}
                  </div>
                )
                : <ConnectionDetails c={conn} />);
              // inside a fan of calls the label sits next to the system that receives them
              const inFan = !it.collapsed && into.length > 1;
              const showProtocol = !inFan || slot === 0;
              return (
                <g key={it.key} data-edge={first.connectionId ?? it.key} data-collapsed={it.collapsed ? it.edges.length : undefined} onMouseMove={hover} style={{ cursor: 'help' }}>
                  <line x1={x1} y1={y1} x2={x2} y2={y2} stroke="transparent" strokeWidth="16" />
                  <line x1={x1} y1={y1} x2={x2} y2={y2} stroke={noCorrelation ? 'var(--warning)' : 'var(--fg-tertiary)'} strokeWidth={it.collapsed ? 2.6 : 1.6} strokeDasharray={it.mode === 'async' ? '6 4' : undefined} markerEnd="url(#arrow)" />
                  {showProtocol && (
                    <text x={mx} y={my - 6} fontSize="10" fontWeight="600" textAnchor="middle" fill="var(--fg-secondary)" style={halo}>
                      {protocolLabel(it.protocol)}{it.mode ? ` · ${it.mode}` : ''}
                    </text>
                  )}
                  {detail && (inFan
                    ? <text x={x2 - 10} y={y2 - 4} fontSize="9.5" textAnchor="end" fill="var(--fg-secondary)" style={halo}>{detail.length > 26 ? `${detail.slice(0, 25)}…` : detail}</text>
                    : <text x={mx} y={my + 10} fontSize="9.5" textAnchor="middle" fill="var(--fg-secondary)" style={halo}>{detail.length > 34 ? `${detail.slice(0, 33)}…` : detail}</text>)}
                </g>
              );
            })}
            {nodes.map((n) => {
              const info = systems[n.systemId];
              const icon = iconFor({ type: n.type, ...(info ?? {}) });
              const name = n.name.length > 17 ? `${n.name.slice(0, 16)}…` : n.name;
              const hidden = folded.get(n.systemId) ?? 0;
              const open = expanded.has(n.systemId);
              return (
                <g key={n.systemId} transform={`translate(${n.x},${n.y})`} data-node={n.systemId} style={{ cursor: hidden ? 'pointer' : 'help' }}
                  onClick={() => hidden > 0 && toggle(n.systemId)}
                  onMouseMove={(ev) => show(ev, <NodeDetails id={n.systemId} name={n.name} type={n.type} entry={n.entryPoint} info={info} />)}>
                  <rect width={NODE_W} height={n.h} rx="8" fill={status?.[n.systemId] === 'err' ? 'var(--error-light)' : 'var(--surface)'} stroke={status?.[n.systemId] ? STATUS_COLOR[status[n.systemId]] : colorOf(n.type)} strokeWidth={status?.[n.systemId] === 'err' || n.entryPoint ? 3 : 2}
                    strokeDasharray={n.deployed === false || status?.[n.systemId] === 'unk' ? '5 4' : undefined} opacity={n.deployed === false ? 0.55 : 1} data-deployed={n.deployed === false ? 'false' : undefined} />
                  {status?.[n.systemId] && <circle cx={NODE_W - 4} cy={4} r={6} fill={STATUS_COLOR[status[n.systemId]]} stroke="var(--surface)" strokeWidth={2} data-status={status[n.systemId]} />}
                  <Icon icon={icon} size={24} x={11} y={Math.min(11, n.h / 2 - 12)} />
                  <text x={44} y={Math.min(NODE_H / 2 + (n.deployed === false ? 0 : 4), n.h / 2 + (n.deployed === false ? 0 : 4))} fontSize="12" fontWeight="600" fill="var(--fg)">{name}</text>
                  {n.deployed === false && <text x={44} y={Math.min(NODE_H / 2 + 12, n.h / 2 + 12)} fontSize="9.5" fill="var(--warning)">not deployed here</text>}
                  {hidden > 0 && (
                    <g data-toggle={n.systemId} aria-label={open ? `Fold calls of ${n.name}` : `Expand ${hidden} calls of ${n.name}`}>
                      <rect x={NODE_W - 38} y={n.h - 20} width={32} height={15} rx="7" fill={open ? 'var(--accent)' : 'var(--surface-alt)'} stroke="var(--border)" />
                      <text x={NODE_W - 22} y={n.h - 9} fontSize="9.5" fontWeight="600" textAnchor="middle" fill={open ? '#fff' : 'var(--fg-secondary)'}>{open ? '▾' : '▸'} {hidden}</text>
                    </g>
                  )}
                </g>
              );
            })}
          </svg>
        </div>
        {tip && <div className="hover-card" role="tooltip" style={{ left: tip.x, top: tip.y, display: 'block' }}>{tip.content}</div>}
      </div>
      <div className="legend">
        {types.map((t) => (
          <span key={t} style={{ display: 'flex', alignItems: 'center', gap: 4 }}><span className="dot" style={{ background: colorOf(t) }} />{t}</span>
        ))}
        <span style={{ marginLeft: 'auto', display: 'flex', gap: 14 }}>
          <span style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <svg width="28" height="6"><line x1="0" y1="3" x2="28" y2="3" stroke="var(--fg-tertiary)" strokeWidth="1.6" /></svg>Sync call
          </span>
          <span style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <svg width="28" height="6"><line x1="0" y1="3" x2="28" y2="3" stroke="var(--fg-tertiary)" strokeWidth="1.6" strokeDasharray="6 4" /></svg>Async message
          </span>
        </span>
      </div>
    </div>
  );
}

/** A short value with a hover card: "3 fields" that reveals the list. */
export function HoverLink({ label, children }: { label: string; children: ReactNode }) {
  return (
    <span className="hover-link" tabIndex={0}>
      <span className="link-btn">{label}</span>
      <span className="hover-card" role="tooltip">{children}</span>
    </span>
  );
}
