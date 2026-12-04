/** Post-MVP mock: Settings → Connectors, redesigned for agents. Per tool: MCP server or official CLI, a secret-store reference, capabilities, limits. Demo data only. */
import { useState } from 'react';
import { Rules, useDemo } from './demo';

type Op = 'search_logs' | 'get_trace' | 'list_problems' | 'service_health' | 'get_dashboard' | 'run_panel_query';
const OPS: Array<[Op, string]> = [
  ['search_logs', 'Search logs'], ['get_trace', 'Read a trace'], ['list_problems', 'List problems and alerts'],
  ['service_health', 'Service health'], ['get_dashboard', 'Read a dashboard'], ['run_panel_query', 'Run a panel query'],
];

interface Conn {
  tool: string; type: 'mcp' | 'cli' | 'none'; endpoint?: string; version?: string; ref?: string; expires?: React.ReactNode;
  can: Op[]; supports: Op[]; breaker?: 'closed' | 'open'; note?: string; test?: string;
}
const ALL = OPS.map(([o]) => o);
const CONNS: Conn[] = [
  { tool: 'Datadog', type: 'cli', endpoint: 'pup', version: '0.9.1', ref: 'secret/flowark/datadog#api_key, #app_key', expires: 'no expiry', can: ALL, supports: ALL, breaker: 'closed', test: 'Read OK. A write call was refused (as it must be).' },
  { tool: 'Grafana', type: 'mcp', endpoint: 'https://grafana-mcp.acme.internal', ref: 'secret/flowark/grafana#token', expires: <span className="badge warn">in 106 days</span>, can: ['list_problems', 'get_dashboard', 'run_panel_query'], supports: ['search_logs', 'list_problems', 'get_dashboard', 'run_panel_query'], breaker: 'closed', test: 'Read OK. A write call was refused.' },
  { tool: 'Dynatrace', type: 'cli', endpoint: 'dtctl', version: '0.12.0', ref: 'secret/flowark/dynatrace#platform_token', expires: <span className="badge warn">in 21 days</span>, can: ['search_logs', 'get_trace', 'list_problems', 'service_health', 'get_dashboard'], supports: ALL, breaker: 'closed', test: 'Read OK. A write call was refused.' },
  { tool: 'Splunk', type: 'cli', endpoint: 'splunkctl', version: '2.3.0', ref: 'secret/flowark/splunk#token', expires: <span className="badge err">expired 12 Nov</span>, can: ['search_logs'], supports: ['search_logs', 'get_dashboard'], breaker: 'open', note: 'Skipped since 14:20: 5 failures in a row (401, token expired). Rows show links only.', test: '401: the token in Vault has expired.' },
  { tool: 'CloudWatch', type: 'cli', endpoint: 'aws', version: '2.17.4', ref: 'IAM role flowark-readonly (no secret)', expires: 'no expiry', can: ['search_logs', 'service_health'], supports: ['search_logs', 'get_trace', 'list_problems', 'service_health'], breaker: 'closed', test: 'Read OK. A write call was refused.' },
  { tool: 'Kibana', type: 'cli', endpoint: 'elastic', version: '1.2.0', ref: 'secret/flowark/kibana#password', expires: 'no expiry', can: ['search_logs'], supports: ['search_logs', 'get_dashboard'], breaker: 'closed', test: 'index kafka-* OK, index msk-* 403.' },
  { tool: 'Internal Log Portal', type: 'none', can: [], supports: [], note: 'No API: links only.' },
];
const CLIS = ['pup (Datadog)', 'dtctl (Dynatrace)', 'splunkctl (Splunk)', 'gcx (Grafana Cloud)', 'elastic (Elastic)', 'aws (CloudWatch)', 'az (Azure Monitor)'];

const Transport = ({ c }: { c: Conn }) => c.type === 'none' ? <span className="muted small">links only</span> : (
  <div><span className="badge">{c.type === 'mcp' ? 'MCP server' : 'CLI'}</span>
    <div className="small mono" style={{ marginTop: 4 }}>{c.type === 'mcp' ? c.endpoint : `${c.endpoint} ${c.version}`}</div></div>
);

export function ConnectorsSettings() {
  const { toast } = useDemo();
  const [edit, setEdit] = useState<string | null>(null);
  const [kind, setKind] = useState<'mcp' | 'cli'>('cli');
  const [checked, setChecked] = useState<string | null>(null);
  const conn = CONNS.find((c) => c.tool === edit);
  const open = (c: Conn) => { setEdit(c.tool); setKind(c.type === 'mcp' ? 'mcp' : 'cli'); setChecked(null); };
  return (
    <>
      <div className="card stack"><h2>Secret store</h2>
        <p className="muted small" style={{ margin: 0 }}>Flowark never stores tokens, keys or passwords. It keeps only a reference and reads the secret from your organization's store each time it calls a tool; nothing is cached on disk.</p>
        <dl className="kv"><dt>Store</dt><dd>HashiCorp Vault · <span className="mono">https://vault.acme.internal</span></dd><dt>Flowark signs in with</dt><dd>Kubernetes service account <span className="mono">flowark</span> (role <span className="mono">flowark-readonly</span>)</dd><dt>Also supported</dt><dd>AWS Secrets Manager, Azure Key Vault, Google Secret Manager, CyberArk</dd></dl>
        <p className="small muted" style={{ margin: 0 }}>Set at install time (Deployment); shown here so Flowark Admins know where the references point.</p>
      </div>
      <div className="card stack"><div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>How Flowark reads your tools</h2><button className="small primary" onClick={() => open(CONNS[0])}>+ Add connection</button></div>
        <p className="muted small" style={{ margin: 0 }}>For each tool, choose the way the agents read it: the tool's <b>MCP server</b> or its <b>official command-line tool</b>. Either way Flowark only calls the read operations ticked here; anything else is refused before it runs. A tool without a connection still gets links, as in the MVP. The tools themselves are defined in Organizations.</p>
        <div className="table-scroll"><table>
          <thead><tr><th>Tool</th><th>Connected by</th><th>Secret reference</th><th>Expires</th><th>Can do</th><th>State</th><th /></tr></thead>
          <tbody>{CONNS.map((c) => (
            <tr key={c.tool}><td><b>{c.tool}</b></td>
              <td><Transport c={c} /></td>
              {c.type === 'none' ? <td colSpan={3} className="muted small">{c.note}</td> : (
                <>
                  <td className="secret">{c.ref}</td><td>{c.expires}</td>
                  <td><div className="srcs" style={{ marginTop: 0 }}>{c.can.map((o) => <span key={o} className="mono">{o}</span>)}</div></td>
                </>)}
              <td className="small">{c.type !== 'none' && (c.breaker === 'open' ? <span className="st err"><i />Skipped since 14:20</span> : <span className="st ok"><i />Reading</span>)}</td>
              <td className="row-actions">{c.type !== 'none' && <button className="small" onClick={() => toast(`Check: ${c.test} Not stored.`)}>Check</button>}
                {c.tool !== 'Internal Log Portal' && <button className="small" onClick={() => open(c)}>Edit</button>}</td></tr>))}</tbody>
        </table></div>
        <p className="small muted" style={{ margin: 0 }}>Expiry is read from the secret store or the tool when the page opens. A check shows its result once and does not keep it. The state is Flowark's circuit breaker: after repeated failures a tool is skipped for the rest of that investigation and its rows show links only.</p>
      </div>
      <div className="card stack"><h2>Sending messages <span className="badge">off</span></h2>
        <p className="muted small" style={{ margin: 0 }}>These let Flowark send messages outside Flowark, so they are off until a Flowark Admin turns each one on. They never write to the systems being investigated.</p>
        <table><tbody>
          <tr><td><b>Slack</b></td><td className="small muted">post Flow Pulse e-mails to a channel</td><td><button className="small" onClick={() => toast("Turning on Slack asks for the workspace and channel, and an admin's confirmation.")}>Turn on</button></td></tr>
          <tr><td><b>PagerDuty</b></td><td className="small muted">open an incident when Flow Pulse turns red</td><td><button className="small" onClick={() => toast('Turning on PagerDuty asks for an integration key and an admin\'s confirmation.')}>Turn on</button></td></tr>
        </tbody></table>
      </div>
      <Rules label="Read-only">Flowark checks every credential when it is saved and on every check: if it can write, delete or change anything, Flowark refuses it and asks for a read-only one. Write operations of an MCP server or CLI (apply, delete, create…) are never callable, whatever the credential allows.</Rules>
      {conn && (
        <>
          <div className="drawer-backdrop" onClick={() => setEdit(null)} />
          <aside className="drawer stack" aria-label={`${conn.tool}: connection`}>
            <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0, fontSize: 16 }}>{conn.tool}: connection</h2><button className="icon-btn" onClick={() => setEdit(null)} title="Close">✕</button></div>
            {conn.breaker === 'open' && <div className="alert err" style={{ margin: 0 }}><b>{conn.note}</b> Rotate the token in Vault under the same path; Flowark picks it up on its next call.
              <div style={{ marginTop: 6 }}><button className="small" onClick={() => toast('Circuit breaker reset: Splunk is read again on the next investigation.')}>Reset and try again</button></div></div>}
            <label className="field">Address<input readOnly defaultValue={`from Organizations → Tools (${conn.tool})`} /></label>
            <div className="radio-cards" style={{ margin: 0 }}>
              <label className={`radio-card${kind === 'mcp' ? ' selected' : ''}`}><input type="radio" name="kind" checked={kind === 'mcp'} onChange={() => setKind('mcp')} /><span><b>MCP server</b><small>The tool's (or your own) MCP server. Flowark calls only its read tools.</small></span></label>
              <label className={`radio-card${kind === 'cli' ? ' selected' : ''}`}><input type="radio" name="kind" checked={kind === 'cli'} onChange={() => setKind('cli')} /><span><b>Official CLI</b><small>The vendor's command-line tool, bundled in the agent image at a fixed version.</small></span></label>
            </div>
            {kind === 'mcp'
              ? <label className="field">MCP server address<input className="secret" defaultValue={conn.type === 'mcp' ? conn.endpoint : `https://${conn.tool.toLowerCase()}-mcp.acme.internal`} /></label>
              : <div className="grid"><label className="field">Command<select defaultValue={CLIS.find((c) => c.startsWith(conn.endpoint ?? '')) ?? CLIS[0]}>{CLIS.map((c) => <option key={c}>{c}</option>)}</select></label>
                <label className="field">Pinned version<input className="secret" defaultValue={conn.version ?? ''} /></label></div>}
            <label className="field">Secret reference<input className="secret" defaultValue={conn.ref} /></label>
            <p className="small muted" style={{ margin: 0 }}>A path in your secret store. The token itself is never typed into or stored by Flowark. Expires: {conn.expires ?? 'no expiry'}.</p>
            <div><b className="small">What Flowark may do</b>
              <div className="stack" style={{ marginTop: 6, gap: 4 }}>{OPS.map(([o, label]) => {
                const sup = conn.supports.includes(o);
                return <label key={o} className="inline-check"><input type="checkbox" defaultChecked={conn.can.includes(o)} disabled={!sup} /> {label} <span className="mono small muted">{o}</span>{!sup && <span className="badge">not offered by {conn.tool}</span>}</label>;
              })}</div>
              <p className="small muted" style={{ margin: '6px 0 0' }}>Reading a dashboard and running its panel queries is how Flowark explains things like consumer lag; without them a dashboard stays a link.</p>
            </div>
            <label className="field">Rate limit<select><option>tool default</option><option>60 calls a minute</option></select></label>
            <p className="small muted" style={{ margin: 0 }}>An optional cap, so Flowark's reads do not use up the quota your own teams' searches share. Retries, backoff and concurrency are set in the agent service's configuration, with tested defaults.</p>
            <div className="note"><b>Check</b> runs now and is not saved: a read, and a write attempt that must be refused.</div>
            {checked && <div className={`alert${checked.startsWith('401') ? ' err' : ' ok'}`} style={{ margin: 0 }}>{checked}</div>}
            <div className="row"><button onClick={() => setChecked(conn.test ?? '')}>Check</button><span style={{ flex: 1 }} /><button onClick={() => setEdit(null)}>Cancel</button><button className="primary" onClick={() => { setEdit(null); toast('Saved. Recorded in the audit log.'); }}>Save</button></div>
          </aside>
        </>
      )}
    </>
  );
}
