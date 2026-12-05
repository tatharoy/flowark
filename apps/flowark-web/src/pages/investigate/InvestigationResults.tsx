import { useState, type ReactNode } from 'react';
import { useSystems, useTools, useTopology, useWorkflow, useWorkflows } from '../../api/hooks';
import type {
  ConnectionDto, ContextField, DashboardHit, InvestigationResult, MissingLink, SystemDto, SystemLink, SystemRow, ToolDto,
  WorkflowLink,
} from '../../api/types';
import { protocolFamily } from '../../api/types';
import { TopologyGraph, protocolLabel, type SystemInfos } from '../../components/TopologyGraph';
import { Tabs } from '../../components/common';
import { ICONS, Icon, iconFor } from '../../icons';

/** What the user asked for, so the right case (a to f) is drawn. */
export interface RequestView {
  identifier?: string;
  role: 'none' | 'correlation_id' | 'object_id';
  workflowId?: number;
  systemId?: number;
  environmentId: number;
  environmentName?: string;
  minutes: number;
  /** True when the request asked for links of systems that are not deployed too. */
  showUndeployed?: boolean;
  /** AI Assist: how the identifier was searched, so the summary says "AI Assist searched: ..." (and the id it followed). */
  assist?: { kind: 'object id' | 'correlation id' | 'id'; followed?: string };
}

type Case = 'a' | 'b' | 'c' | 'd' | 'e' | 'f';
type ResultTab = 'systems' | 'links' | 'topology';
const caseOf = (r: RequestView): Case => (r.workflowId && r.systemId ? 'e' : r.workflowId ? (r.identifier ? 'a' : 'b')
  : r.systemId ? (r.identifier ? 'c' : 'd') : 'f');

const UI: Record<string, string> = {
  open: 'M14 4h6v6M20 4l-9 9M18 14v5H5V6h5', copy: 'M8 8h11v11H8zM5 16V5h11', down: 'M6 9l6 6 6-6', right: 'M9 6l6 6-6 6',
  warn: 'M12 4l9 16H3zM12 10v4M12 17v.5', link: 'M10 14a4 4 0 0 0 5.66 0l3-3a4 4 0 0 0-5.66-5.66l-1 1M14 10a4 4 0 0 0-5.66 0l-3 3a4 4 0 0 0 5.66 5.66l1-1',
};
const Ico = ({ n, size = 13 }: { n: string; size?: number }) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" style={{ flex: 'none' }}>
    <path d={UI[n]} />
  </svg>
);

const VENDOR_ICON: Record<string, string> = {
  splunk: 'splunk', datadog: 'datadog', dynatrace: 'dynatrace', elk: 'kibana', kibana: 'kibana', elastic: 'kibana',
  cloudwatch: 'cloudwatch', 'aws-cloudwatch': 'cloudwatch', grafana: 'grafana', 'grafana-loki': 'grafana', prometheus: 'prometheus',
};
function ToolIcon({ tool, size = 13 }: { tool?: ToolDto; size?: number }) {
  const key = tool ? (VENDOR_ICON[tool.vendor] ?? VENDOR_ICON[tool.name.toLowerCase()]) : undefined;
  return key && ICONS[key] ? <Icon icon={{ kind: 'brand', key, icon: ICONS[key] }} size={size} /> : <Ico n="link" size={size - 1} />;
}

const kindOf = (l: SystemLink) => l.kind ?? 'log_search';
const verb = (c: ConnectionDto) => c.label || protocolLabel(c.protocol);
const protoName = (c: ConnectionDto) => (protocolFamily(c.protocol) === 'database' ? 'database' : protocolLabel(c.protocol));
const sent = (c: ConnectionDto) => [...(c.request?.fields ?? []), ...(c.logHints?.request?.params ?? []).map((p) => p.name)];
const headers = (c: ConnectionDto) => (c.logHints?.request?.headers ?? []).map((h) => h.name);
const back = (c: ConnectionDto) => [
  ...(c.response?.successCodes ?? []), ...(c.response?.errorCodes ?? []), ...(c.response?.responseFields ?? []),
];
const List = ({ items }: { items: Array<string | number> }) => (items.length
  ? <>{items.map((x, i) => <span key={i} className="dr-fchip">{String(x)}</span>)}</>
  : <span className="dr-none">—</span>);
const FieldChips = ({ fields }: { fields: ContextField[] }) => (
  <>{fields.map((f, i) => (
    <span key={i} className="dr-fchip"><span className={`dr-ld dr-L-${(f.source ?? 'system').toLowerCase()}`} title={f.source ?? ''} />{f.fieldName}={f.value}</span>
  ))}</>
);

const MISSING_TEXT: Record<string, string> = {
  identifier_required: 'Needs an identifier',
  needs_attributes: 'Needs attributes',
  no_address_in_environment: 'No address here',
  kind_not_supported: 'Not offered by the vendor',
  no_tool: 'No tool',
  external_system: 'External system',
  not_deployed: 'Not deployed',
};

/** The results of an investigation for each of the six requests (identifier, workflow, system, in any combination). */
/** Post-MVP: what Flowark found in one system (the Investigate answer); the table gets a Status column when given. */
export interface Finding { st: 'ok' | 'warn' | 'err' | 'unk' | 'na'; label?: string; txt: string; src?: string[]; conf?: 'c' | 'i' | 'u'; ev?: string; extra?: ReactNode }
const CONF = { c: 'Confirmed', i: 'Inferred', u: 'Unknown' } as const;
/** The topology draws a system that was not read like one that could not be told: neutral, dashed. */
const topologyStatus = (st: Finding['st']): 'ok' | 'warn' | 'err' | 'unk' => (st === 'na' ? 'unk' : st);
const STATUS_LABEL = { ok: 'OK', warn: 'Affected', err: 'Failed', unk: 'Not reached', na: 'Not read' } as const;

export function InvestigationResults({ productId, result, request, errorsOnly, onErrorsOnly, onShowUndeployed, onPickWorkflow, findings }: {
  findings?: Record<string, Finding>;
  productId: number;
  result: InvestigationResult;
  request: RequestView;
  errorsOnly: boolean;
  onErrorsOnly: (value: boolean) => void;
  onShowUndeployed: () => void;
  onPickWorkflow: (workflowId: number) => void;
}) {
  const [open, setOpen] = useState<Set<number>>(new Set());
  const [hc, setHc] = useState<{ x: number; y: number; c: ReactNode } | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const [tab, setTab] = useState<ResultTab>('systems');
  const tools = useTools(productId).data ?? [];
  const systems = useSystems(productId).data?.content ?? [];
  const workflows = useWorkflows(productId).data?.content ?? [];
  const workflow = useWorkflow(productId, request.workflowId).data;
  const topology = useTopology(productId, request.workflowId, request.environmentId).data;

  const mode = caseOf(request);
  const sysById = Object.fromEntries(systems.map((s) => [s.id, s])) as Record<number, SystemDto>;
  const names: Record<number, string> = Object.fromEntries(systems.map((s) => [s.id, s.name]));
  const toolByName = (n?: string) => tools.find((t) => t.name === n);
  const connections = workflow?.connections ?? [];
  const infos: SystemInfos = Object.fromEntries(systems.map((x) => [x.id, x]));
  const links = result.links ?? [];
  const missing = result.missingLinks ?? [];
  const rows = result.systems ?? [];

  const hover = (e: React.MouseEvent, c: ReactNode) => setHc({
    x: Math.min(e.clientX + 14, window.innerWidth - 440), y: Math.min(e.clientY + 14, window.innerHeight - 200), c,
  });
  const unhover = () => setHc(null);
  const say = (t: string) => { setToast(t); window.setTimeout(() => setToast(null), 3500); };
  const jump = (sid: number) => {
    setOpen((p) => new Set(p).add(sid));
    window.setTimeout(() => {
      const el = document.getElementById(`dr-row-${sid}`);
      if (el) { el.scrollIntoView({ behavior: 'smooth', block: 'center' }); el.style.outline = '2px solid var(--accent)'; window.setTimeout(() => { el.style.outline = ''; }, 1500); }
    }, 50);
  };

  const Btn = ({ url, query, toolName, label, err }: { url?: string; query?: string; toolName?: string; label?: string; err?: boolean }) => (
    <a className={`dr-lk${err ? ' err' : ''}`} href={url} target="_blank" rel="noreferrer"
      onMouseMove={query ? (e) => hover(e, <><h4>Query</h4><div className="dr-code">{query || '(time window only)'}</div></>) : undefined} onMouseLeave={unhover}>
      <ToolIcon tool={toolByName(toolName)} />{label ?? toolName} <Ico n="open" size={11} />
    </a>
  );
  const LinkBtn = ({ l, label }: { l: SystemLink; label?: string }) => (
    <Btn url={l.url} query={l.query ?? l.filters} toolName={l.toolName} label={errorsOnly && kindOf(l) === 'log_search' ? `${l.toolName} · errors` : label} err={errorsOnly && kindOf(l) === 'log_search'} />
  );

  const ownLinks = (sid: number, kind: string) => links.filter((l) => l.systemId === sid && kindOf(l) === kind);
  const ownMissing = (sid: number) => missing.filter((m) => m.systemId === sid);
  const missingText = (m: MissingLink) => `${m.toolName ? m.toolName + ': ' : ''}${m.reason}`;
  const dashOf = (name: string) => (result.dashboards ?? []).filter((d) => d.ownerType === 'system' && d.ownerName === name);
  const otherDashboards = (result.dashboards ?? []).filter((d) => d.ownerType !== 'system');
  const wide = (kind: string) => (result.workflowLinks ?? []).filter((w) => w.kind === kind);

  const Dash = ({ d }: { d: DashboardHit }) => (
    <a className="dr-lk" href={d.url} target="_blank" rel="noreferrer"><ToolIcon tool={toolByName(d.toolName)} />{d.name} <Ico n="open" size={11} /></a>
  );

  // ---- cells -----------------------------------------------------------------------------------------------------------
  const logsCell = (r: SystemRow) => {
    const logs = ownLinks(r.systemId, 'log_search');
    if (logs.length) return <>{logs.map((l, i) => <LinkBtn key={i} l={l} label={l.toolName} />)}{!request.identifier && <div className="dr-miss">fields + time window</div>}</>;
    if (r.logsFromSystemIds && r.logsFromSystemIds.length > 0) {
      return (
        <span className="dr-ptr" data-testid={`logs-from-${r.systemId}`}>
          No own logs. See {r.logsFromSystemIds.map((f, i) => <span key={f}>{i > 0 && ', '}<a onClick={() => jump(f)}>{names[f] ?? f}</a></span>)}
        </span>
      );
    }
    const m = ownMissing(r.systemId).filter((x) => x.code !== 'not_deployed');
    if (m.length) return <span className="dr-miss"><b>{MISSING_TEXT[m[0].code ?? ''] ?? 'No link'}</b><br />{m.map(missingText).join('; ')}</span>;
    return <span className="dr-miss">—</span>;
  };
  const healthCell = (r: SystemRow) => {
    const ls = [...ownLinks(r.systemId, 'service'), ...ownLinks(r.systemId, 'problems')];
    if (ls.length) return <>{ls.map((l, i) => <LinkBtn key={i} l={l} label={kindOf(l) === 'problems' ? `${l.toolName} problems` : l.toolName} />)}</>;
    const m = ownMissing(r.systemId).find((x) => x.kind === 'service');
    return m ? <span className="dr-miss"><b>{MISSING_TEXT[m.code ?? ''] ?? 'No link'}</b><br />{m.reason}</span> : <span className="dr-miss">—</span>;
  };
  const traceCell = (r: SystemRow) => {
    const ls = ownLinks(r.systemId, 'trace');
    if (ls.length) return <>{ls.map((l, i) => <LinkBtn key={i} l={l} label={l.toolName} />)}</>;
    const m = ownMissing(r.systemId).find((x) => x.kind === 'trace');
    return m ? <span className="dr-miss"><b>{MISSING_TEXT[m.code ?? ''] ?? 'No link'}</b><br />{m.code === 'identifier_required' ? 'Add a correlation or object id' : m.reason}</span>
      : <span className="dr-miss">—</span>;
  };

  // ---- receives and sends ---------------------------------------------------------------------------------------------
  const io = (sid: number, withLinks: boolean) => {
    const ins = connections.filter((c) => c.toSystemId === sid);
    const outs = connections.filter((c) => c.fromSystemId === sid);
    const other = (c: ConnectionDto, dir: 'in' | 'out') => {
      const o = dir === 'in' ? c.fromSystemId : c.toSystemId;
      const logs = ownLinks(o, 'log_search')[0];
      const health = ownLinks(o, 'service')[0];
      return (
        <>
          <span style={{ display: 'inline-flex', gap: 6, alignItems: 'center' }}>{sysById[o] && <Icon icon={iconFor(sysById[o])} size={14} />}{names[o]}</span>
          {withLinks && <div>{logs && <LinkBtn l={logs} label="logs" />}{health && <LinkBtn l={health} label="health" />}</div>}
        </>
      );
    };
    const tbl = (list: ConnectionDto[], dir: 'in' | 'out') => (list.length ? (
      <table>
        <thead><tr><th>{dir === 'in' ? 'From' : 'To'}</th><th>Call</th><th>{dir === 'in' ? 'Takes in' : 'Sends'}</th><th>{dir === 'in' ? 'Returns' : 'Gets back'}</th></tr></thead>
        <tbody>{list.map((c, i) => (
          <tr key={i}>
            <td>{other(c, dir)}</td>
            <td><span className="dr-proto">{protoName(c)}{c.mode === 'async' ? ' · async' : ''}</span><br />{verb(c)}</td>
            <td><List items={sent(c)} />{headers(c).length > 0 && <><div className="small muted" style={{ marginTop: 2 }}>headers</div><List items={headers(c)} /></>}</td>
            <td><List items={back(c)} /></td>
          </tr>
        ))}</tbody>
      </table>
    ) : <div className="dr-none">{dir === 'in' ? 'Nothing calls it in this workflow (entry point).' : 'Calls nothing further in this workflow.'}</div>);
    return <div className="dr-io"><div><h4>Receives</h4>{tbl(ins, 'in')}</div><div><h4>Sends</h4>{tbl(outs, 'out')}</div></div>;
  };

  // ---- pieces ---------------------------------------------------------------------------------------------------------
  const summary = (
    <div className="dr-sum">
      {request.assist && <span className="understood">AI Assist searched:</span>}
      <span className="badge">{request.environmentName}</span>
      {result.regionUsed && <span className="badge info">region {result.regionUsed}</span>}
      <span className="badge">last {request.minutes >= 60 ? `${request.minutes / 60} h` : `${request.minutes} min`}</span>
      {workflow && <span className="badge info">{workflow.name}</span>}
      {request.systemId && <span className="badge info">{names[request.systemId]}</span>}
      {request.identifier && <><span className="badge">{request.assist ? request.assist.kind : request.role === 'object_id' ? 'object id' : 'correlation id'}</span><span className="mono">{request.identifier}</span></>}
      {request.assist?.followed && <><span className="understood">and followed correlation id</span><span className="mono">{request.assist.followed}</span></>}
      <span className="dr-sp" />
      <label className="inline-check" title="Adds the error clause to every log search">
        <input type="checkbox" checked={errorsOnly} onChange={(e) => onErrorsOnly(e.target.checked)} /> Errors only
      </label>
      <button className="small" onClick={() => {
        const urls = [...links.map((l) => l.url), ...(result.workflowLinks ?? []).map((w) => w.url), result.aggregatedLink?.url].filter(Boolean) as string[];
        void navigator.clipboard?.writeText(urls.join('\n')).catch(() => undefined);
        say(`Copied ${urls.length} links (one per line).`);
      }} style={{ display: 'inline-flex', gap: 6, alignItems: 'center' }}><Ico n="copy" /> Copy all links</button>
    </div>
  );

  const workflowCards = () => {
    const trace = wide('trace');
    const logs = wide('log_search');
    const problems = wide('problems');
    const wl = (w: WorkflowLink, label: string) => (w.missing
      ? <span className="dr-miss" key={`${w.kind}-${w.toolName}`}><b>{MISSING_TEXT[w.missing] ?? 'No link'}</b><br />{w.detail}</span>
      : <div key={`${w.kind}-${w.toolName}`}><Btn url={w.url} query={w.query} toolName={w.toolName} label={label} err={errorsOnly && w.kind === 'log_search'} />
        {w.query && w.kind !== 'problems' && <div className="dr-code"><span className="u">query </span>{w.query}</div>}</div>);
    return (
      <div className="dr-wide" data-testid="workflow-links">
        <div className="dr-kind"><h3>Trace: the whole transaction</h3>
          {trace.length ? trace.map((w) => wl(w, 'One trace through every system')) : <span className="dr-miss">No trace tool is configured.</span>}
        </div>
        <div className="dr-kind"><h3>Logs: every system of the workflow</h3>
          {logs.length ? logs.map((w) => wl(w, `${errorsOnly ? 'All errors' : 'All logs'} in ${workflow?.name ?? 'the workflow'} (${w.toolName})`))
            : <span className="dr-miss">No logging tool covers these systems.</span>}
          <div className="dr-miss">Shared fields once, one group per system. Systems that are not deployed, excluded, external or without own logs are left out.</div>
        </div>
        <div className="dr-kind"><h3>Problems in APM</h3>
          {problems.length ? problems.map((w) => wl(w, `Open problems for ${w.services?.length ?? 0} services`)) : <span className="dr-miss">No APM tool offers a problems page.</span>}
          <div className="dr-miss" style={{ marginTop: 6 }}>The tool&apos;s own page, filtered to this workflow&apos;s services. A link: Flowark does not read it.</div>
        </div>
        <div className="dr-kind dr-post"><h3>Flow Pulse <span className="badge">Post-MVP</span></h3>
          <div className="small muted">Error counts, open problems and SLO burn read from the tools, as a status per system and on the topology.</div>
        </div>
      </div>
    );
  };

  const table = () => (
    <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
      <table className="dr-res" data-testid="systems-table">
        <thead><tr><th style={{ width: '24%' }}>System</th>{findings && <th>Status</th>}<th>Logs</th><th>Health</th><th>Trace</th><th>Dashboards</th></tr></thead>
        <tbody>
          {rows.map((r, i) => {
            const sys = sysById[r.systemId];
            const off = !r.deployed && !request.showUndeployed;
            const isOpen = open.has(r.systemId);
            const cells = r.external
              ? <td colSpan={3}><span className="dr-miss"><b>External system</b><br />No links: Flowark has no tools inside it. Its status page is under Dashboards.</span></td>
              : off
                ? <td colSpan={3} className="keep"><span className="badge warn" style={{ display: 'inline-flex', gap: 4, alignItems: 'center' }}><Ico n="warn" size={11} /> Not deployed in {request.environmentName}</span>{' '}
                  <span className="small muted">Its environments: {(r.deployedIn ?? []).join(', ') || 'none'}.</span>{' '}
                  <button className="small" onClick={onShowUndeployed}>Show anyway</button></td>
                : <><td>{logsCell(r)}</td><td>{healthCell(r)}</td><td>{traceCell(r)}</td></>;
            return [
              <tr key={r.systemId} id={`dr-row-${r.systemId}`} className={`${off ? 'off' : ''}${findings?.[r.systemName]?.st === 'err' ? ' bad' : ''}`} data-testid={`row-${r.systemName}`}>
                <td className="keep">
                  <div className="dr-sysname"><span className="dr-num">{i + 1}</span>{sys && <Icon icon={iconFor(sys)} size={18} />}<span>{r.systemName}<div className="dr-sysmeta">{r.systemType}, {r.platformName}{!r.deployed && <span className="badge warn" style={{ marginLeft: 6 }}>not deployed here</span>}</div></span></div>
                  {workflow && !off && (
                    <button className="link small" onClick={() => setOpen((p) => { const n = new Set(p); if (n.has(r.systemId)) n.delete(r.systemId); else n.add(r.systemId); return n; })}>
                      <Ico n={isOpen ? 'down' : 'right'} size={12} /> receives and sends
                    </button>
                  )}
                </td>
                {findings && <td className="stc">{(() => { const f = findings[r.systemName]; return f ? (
                  <>
                    <span className={`st ${f.st}`}><i />{f.label ?? STATUS_LABEL[f.st]}</span> {f.conf && <span className={`conf ${f.conf}`}>{CONF[f.conf]}</span>}
                    <div>{f.txt}</div>
                    {f.src && f.src.length > 0 && <div className="srcs">{f.src.map((s) => <span key={s}>{s}</span>)}</div>}
                    {f.ev && <div className="evid">{f.ev}</div>}
                    {f.extra}
                  </>) : <span className="dr-miss">—</span>; })()}</td>}
                {cells}
                <td>{dashOf(r.systemName).length ? dashOf(r.systemName).map((d, k) => <Dash key={k} d={d} />) : <span className="dr-miss">—</span>}</td>
              </tr>,
              isOpen && !off ? <tr key={`${r.systemId}-d`} className="detail"><td colSpan={findings ? 6 : 5}>{io(r.systemId, false)}</td></tr> : null,
            ];
          })}
        </tbody>
      </table>
    </div>
  );

  const dashRows = (ds: DashboardHit[]) => ds.map((d, i) => (
    <div key={i} className="dr-dash"><ToolIcon tool={toolByName(d.toolName)} size={15} /><span>{d.name}</span><span className="dr-owner">{d.ownerType} {d.ownerName}</span><span style={{ flex: 1 }} />
      <a className="dr-lk" href={d.url} target="_blank" rel="noreferrer">Open <Ico n="open" size={11} /></a></div>
  ));

  const systemCase = () => {
    const r = rows[0];
    if (!r) return <div className="empty">No result for this system.</div>;
    const sys = sysById[r.systemId];
    const off = !r.deployed && !request.showUndeployed;
    if (off) {
      return <div className="alert warn">{r.systemName} is not deployed in {request.environmentName} (its environments: {(r.deployedIn ?? []).join(', ') || 'none'}). <button className="small" onClick={onShowUndeployed}>Show anyway</button></div>;
    }
    const logs = ownLinks(r.systemId, 'log_search')[0];
    const health = ownLinks(r.systemId, 'service')[0];
    const problems = ownLinks(r.systemId, 'problems')[0];
    const trace = ownLinks(r.systemId, 'trace')[0];
    const context: ContextField[] = [];
    links.filter((l) => l.systemId === r.systemId).forEach((l) => (l.context ?? []).forEach((f) => {
      if (f.usedInQuery && !context.some((x) => x.fieldName === f.fieldName && x.value === f.value)) context.push(f);
    }));
    return (
      <>
        <div className="card" data-testid="system-card">
          <div className="dr-sysname" style={{ marginBottom: 10 }}>{sys && <Icon icon={iconFor(sys)} size={22} />}<span style={{ fontSize: 16 }}>{r.systemName}<div className="dr-sysmeta">{r.systemType}, {r.platformName}</div></span></div>
          <div className="dr-kind-grid">
            <div className="dr-kind"><h3>Logs</h3>{logs ? <><LinkBtn l={logs} label={`Open in ${logs.toolName}`} /><div className="dr-code"><span className="u">query </span>{logs.query}</div>{!request.identifier && <div className="dr-miss">No identifier: fields and time window only.</div>}</> : logsCell(r)}</div>
            <div className="dr-kind"><h3>Health</h3>{health ? <><LinkBtn l={health} label={`Service page in ${health.toolName}`} />{problems && <div style={{ marginTop: 8 }}><LinkBtn l={problems} label={`Open problems in ${problems.toolName}`} /></div>}</> : healthCell(r)}</div>
            <div className="dr-kind"><h3>Trace</h3>{trace ? <><LinkBtn l={trace} label={`Traces in ${trace.toolName}`} /><div className="dr-code"><span className="u">query </span>{trace.query}</div></> : traceCell(r)}</div>
          </div>
          <div className="small" style={{ marginTop: 10 }}><strong>Fields used</strong> <FieldChips fields={context} />
            <span className="muted"> Colour shows the layer: <span className="dr-ld dr-L-environment" /> environment <span className="dr-ld dr-L-platform" /> platform <span className="dr-ld dr-L-product" /> product <span className="dr-ld dr-L-system" /> system <span className="dr-ld dr-L-workflow" /> workflow</span></div>
        </div>
        {mode === 'e' && workflow && (
          <div className="card"><h2>In {workflow.name}: what {r.systemName} receives and sends</h2>{io(r.systemId, true)}</div>
        )}
        {mode !== 'e' && (sys?.workflows ?? []).length > 0 && (
          <div className="card"><h2>Workflows this system is in</h2>
            <div className="row">{sys!.workflows!.map((w) => <button key={w.id} className="small" onClick={() => onPickWorkflow(w.id)}>{w.name} <Ico n="right" size={11} /></button>)}</div>
            <p className="small muted" style={{ margin: '6px 0 0' }}>Adds the workflow: its fields, its dashboards and what this system receives and sends.</p></div>
        )}
        <div className="card"><h2>Dashboards</h2>{(result.dashboards ?? []).length ? dashRows(result.dashboards ?? []) : <span className="dr-miss">None for this system.</span>}</div>
      </>
    );
  };

  const identifierOnly = () => {
    const agg = result.aggregatedLink;
    return (
      <>
        <div className="card"><h2>Search everywhere for <span className="mono">{request.identifier}</span> in {request.environmentName}</h2>
          <p className="small muted" style={{ marginTop: 0 }}>No workflow or system chosen, so there are no rows per system. These searches use the tool, environment and product fields, plus the identifier.</p>
          <div className="dr-kind-grid" style={{ gridTemplateColumns: '1fr 1fr' }}>
            <div className="dr-kind" data-testid="search-logs"><h3>Logs</h3>
              {agg ? <><Btn url={agg.url} query={agg.filters} toolName={agg.toolName} label={`${errorsOnly ? 'Errors' : 'Search'} in ${agg.toolName}`} err={errorsOnly} />
                <div className="dr-code"><span className="u">filters </span>{agg.filters || '(identifier only)'}</div></> : <span className="dr-miss">No logging tool with an address here.</span>}
              {wide('log_search').map((w, i) => <div key={i} style={{ marginTop: 6 }}><Btn url={w.url} query={w.query} toolName={w.toolName} label={`Search in ${w.toolName}`} /></div>)}
            </div>
            <div className="dr-kind" data-testid="search-trace"><h3>Trace</h3>
              {wide('trace').length ? wide('trace').map((w, i) => (w.missing ? <span key={i} className="dr-miss"><b>{MISSING_TEXT[w.missing]}</b><br />{w.detail}</span>
                : <div key={i}><Btn url={w.url} query={w.query} toolName={w.toolName} label={`Find the trace in ${w.toolName}`} /><div className="dr-code"><span className="u">query </span>{w.query}</div></div>))
                : <span className="dr-miss">No trace tool has an address in {request.environmentName}.</span>}
              <div className="dr-miss">The trace view shows every service the request passed through.</div>
            </div>
          </div>
        </div>
        <div className="card"><h2>Want links per system?</h2><p className="small muted" style={{ marginTop: 0 }}>Pick the workflow; the identifier is kept.</p>
          <div className="row">{workflows.map((w) => <button key={w.id} className="small" onClick={() => onPickWorkflow(w.id)}>{w.name} <Ico n="right" size={11} /></button>)}</div></div>
        <div className="card dr-post"><h2>Likely workflow <span className="badge">Post-MVP</span></h2>
          <p className="small muted" style={{ margin: 0 }}>Suggested from the identifier&apos;s shape, or the real path read from the trace tool&apos;s API in Deterministic mode.</p></div>
      </>
    );
  };

  return (
    <div data-testid="results">
      {summary}
      {(mode === 'a' || mode === 'b') && (
        <>
          <Tabs<ResultTab>
            tabs={[
              { id: 'systems', label: workflow ? `Per system (${rows.length})` : 'Per system' },
              { id: 'links', label: 'Trace and logs' },
              ...(topology && workflow ? [{ id: 'topology' as const, label: 'Topology' }] : []),
            ]}
            active={topology && workflow ? tab : tab === 'topology' ? 'systems' : tab}
            onChange={setTab}
          />
          <div role="tabpanel" hidden={tab !== 'topology' || !(topology && workflow)}>
            {topology && workflow && <TopologyGraph view={topology} systems={infos} connections={connections} status={findings ? Object.fromEntries(systems.filter((x) => findings[x.name]).map((x) => [x.id, topologyStatus(findings[x.name].st)])) : undefined} />}
          </div>
          <div role="tabpanel" hidden={tab !== 'links'}>{workflowCards()}</div>
          <div role="tabpanel" hidden={tab !== 'systems' && !(tab === 'topology' && !(topology && workflow))}>
          {table()}
          <div className="card"><h2>Dashboards for the workflow</h2>
            {otherDashboards.length ? dashRows(otherDashboards) : <span className="dr-miss">None attached to this workflow or its platforms.</span>}
            <p className="small muted" style={{ margin: '6px 0 0' }}>System dashboards are in each row. Filtered to {request.environmentName}{result.regionUsed ? ' and the region' : ''}.</p></div>
          </div>
        </>
      )}
      {(mode === 'c' || mode === 'd' || mode === 'e') && systemCase()}
      {mode === 'f' && identifierOnly()}
      {hc && <div className="dr-hc" style={{ left: hc.x, top: hc.y }}>{hc.c}</div>}
      {toast && <div className="dr-toast" role="status">{toast}</div>}
    </div>
  );
}
