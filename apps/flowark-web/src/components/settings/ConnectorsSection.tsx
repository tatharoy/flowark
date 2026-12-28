import { useState } from 'react';
import type { ConnectorDto, ConnectorOp, ConnectorRequest, ConnectorTransport } from '../../api/agentSettingsTypes';
import { useConnectors, useDeleteConnector, useOrgTools, useSaveConnector, useTestConnector } from '../../api/hooks';
import { useProduct } from '../../product';
import { readsTools } from '../../utils/investigationMode';
import { ErrorAlert } from '../common';
import { useConfirm } from '../ConfirmDialog';
import { SwitchModeNote } from './AiModelSection';
import { dynatraceMcpUrl, guideOf } from './connectorGuides';

export const OPS: Array<[ConnectorOp, string]> = [
  ['search_logs', 'Search logs'],
  ['get_trace', 'Read a trace'],
  ['list_problems', 'List problems and alerts'],
  ['service_health', 'Service health'],
  ['get_dashboard', 'Read a dashboard'],
  ['run_panel_query', 'Run a dashboard panel query'],
];
const ALL = OPS.map(([o]) => o);

/** What a tool's vendor can be asked to read, as the starting point of a new connection: every read its adapter supports. */
export function defaultCapabilities(vendor?: string | null): ConnectorOp[] {
  const guide = guideOf(vendor);
  return guide ? ALL.filter((o) => o in guide.reads) : ['search_logs'];
}

const CLI_OF: Record<string, string> = { dynatrace: 'dtctl', datadog: 'pup', splunk: 'splunkctl', grafana: 'gcx', elastic: 'elastic', cloudwatch: 'aws' };
/** Vendors whose CLI is not generally available: Flowark's reads of them are experimental until it is. */
export const EXPERIMENTAL: Record<string, string> = {
  splunk: 'Splunk is read through splunkctl, which Splunk has not released as generally available (GA). The Splunk reads of Flowark are experimental, and answers that use them say so, until it is.',
};
const EXAMPLE_REF = 'env:FLOWARK_TOKEN';

interface Draft {
  transport: ConnectorTransport;
  cliVersion: string;
  mcpUrl: string;
  secretRef: string;
  capabilities: ConnectorOp[];
  rate: string;
  concurrent: string;
}

const toDraft = (c: ConnectorDto, mcpDefault?: string): Draft => ({
  transport: c.transport ?? 'cli',
  cliVersion: c.cliVersion ?? '',
  mcpUrl: c.mcpUrl ?? mcpDefault ?? '',
  secretRef: c.secretRef ?? '',
  capabilities: c.configured ? c.capabilities : defaultCapabilities(c.vendor),
  rate: c.rateLimitPerMinute != null ? String(c.rateLimitPerMinute) : '',
  concurrent: c.maxConcurrent != null ? String(c.maxConcurrent) : '',
});

const num = (s: string) => (s.trim() === '' ? null : Number(s));

function ConnectionDrawer({ organizationId, connector, mcpDefault, twin, onClose }: {
  organizationId: number; connector: ConnectorDto;
  /** The address of the vendor's own MCP server, from the tool's address. */
  mcpDefault?: string;
  /** The other Dynatrace entry (Logs and APM), which can take the same connection. */
  twin?: ConnectorDto;
  onClose: () => void;
}) {
  const confirm = useConfirm();
  const save = useSaveConnector(organizationId);
  const remove = useDeleteConnector(organizationId);
  const test = useTestConnector(organizationId);
  const [draft, setDraft] = useState<Draft>(() => toDraft(connector, mcpDefault));
  const set = (patch: Partial<Draft>) => setDraft((d) => ({ ...d, ...patch }));
  const toggle = (op: ConnectorOp) => set({ capabilities: draft.capabilities.includes(op) ? draft.capabilities.filter((x) => x !== op) : [...draft.capabilities, op] });
  const [shared, setShared] = useState(true);
  const cli = CLI_OF[(connector.vendor ?? '').toLowerCase()];
  const experimental = EXPERIMENTAL[(connector.vendor ?? '').toLowerCase()];
  const guide = guideOf(connector.vendor);
  const offered = guide ? OPS.filter(([o]) => o in guide.reads) : OPS;  // only the reads this vendor's adapter can do

  const problems: string[] = [];
  if (draft.capabilities.length === 0) problems.push('Tick at least one thing Flowark may read.');
  if (!draft.secretRef.trim()) problems.push('Enter the secret reference.');
  if (draft.transport === 'mcp' && !draft.mcpUrl.trim()) problems.push('Enter the MCP server address.');
  const rate = num(draft.rate);
  const concurrent = num(draft.concurrent);
  if ((rate !== null && !(rate >= 1)) || (concurrent !== null && !(concurrent >= 1))) problems.push('The rate cap and searches at a time must be 1 or more.');

  const submit = () => {
    const body: ConnectorRequest = {
      transport: draft.transport,
      capabilities: draft.capabilities,
      secretRef: draft.secretRef.trim(),
      ...(draft.transport === 'cli' && draft.cliVersion.trim() ? { cliVersion: draft.cliVersion.trim() } : {}),
      ...(draft.transport === 'mcp' ? { mcpUrl: draft.mcpUrl.trim() } : {}),
      ...(rate !== null ? { rateLimitPerMinute: rate } : {}),
      ...(concurrent !== null ? { maxConcurrent: concurrent } : {}),
    };
    save.mutate({ toolId: connector.toolId, body }, {
      onSuccess: () => { if (twin && shared) save.mutate({ toolId: twin.toolId, body }, { onSuccess: onClose }); else onClose(); },
    });
  };

  return (
    <>
      <div className="drawer-backdrop" onClick={onClose} />
      <aside className="drawer stack" aria-label={`${connector.toolName}: connection`}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0, fontSize: 16 }}>{connector.toolName}: connection</h2>
          <button className="icon-btn" onClick={onClose} title="Close">✕</button>
        </div>
        <div className="radio-cards" style={{ margin: 0 }}>
          <label className={`radio-card${draft.transport === 'mcp' ? ' selected' : ''}`}>
            <input type="radio" name="transport" aria-label="MCP server" checked={draft.transport === 'mcp'} onChange={() => set({ transport: 'mcp' })} />
            <span><b>MCP server</b><small>The tool&apos;s (or your own) MCP server. Flowark calls only its read tools.</small></span>
          </label>
          <label className={`radio-card${draft.transport === 'cli' ? ' selected' : ''}`}>
            <input type="radio" name="transport" aria-label="Official CLI" checked={draft.transport === 'cli'} onChange={() => set({ transport: 'cli' })} />
            <span><b>Official CLI</b><small>The vendor&apos;s command-line tool{cli ? ` (${cli})` : ''}, bundled in the agent image at a fixed version.</small></span>
          </label>
        </div>
        {experimental && <div className="alert" role="note" data-testid="experimental-note"><b>Experimental.</b> {experimental}</div>}
        {draft.transport === 'mcp' ? (
          <label className="field">MCP server address
            <input aria-label="MCP server address" value={draft.mcpUrl} onChange={(e) => set({ mcpUrl: e.target.value })} placeholder="https://dynatrace-mcp.example.internal" />
            {mcpDefault && draft.mcpUrl === mcpDefault && <span className="small muted" style={{ display: 'block', fontWeight: 400, marginTop: 4 }}>Filled in from this tool&apos;s address. Change it only if your company runs its own server.</span>}
          </label>
        ) : (
          <label className="field">Pinned CLI version (optional)
            <input aria-label="CLI version" value={draft.cliVersion} onChange={(e) => set({ cliVersion: e.target.value })} placeholder="0.40.0" />
          </label>
        )}
        <label className="field">Secret reference
          <input aria-label="Secret reference" value={draft.secretRef} onChange={(e) => set({ secretRef: e.target.value })} placeholder={guide?.refExample ?? EXAMPLE_REF} />
        </label>
        <p className="small muted" style={{ margin: 0 }}>
          Flowark stores only a reference into your secret store, never the token. Examples: <code>{guide?.refExample ?? 'env:FLOWARK_TOKEN'}</code>,{' '}
          <code>file:/run/secrets/tool-read</code>, <code>vault:secret/flowark/tool-ro</code>. Flowark refuses anything that looks like a real
          token, and the credential must be read-only.
        </p>
        {guide && (
          <details className="guide" data-testid="credential-guide" open={!connector.configured}>
            <summary><b>How to create the {guide.name} credential</b></summary>
            <ol className="small" style={{ margin: '8px 0 0', paddingLeft: 20 }}>{guide.steps.map((step) => <li key={step}>{step}</li>)}
              {connector.vendor?.toLowerCase() === 'dynatrace' && draft.transport === 'mcp' && <li>For the MCP server also tick <code>mcp-gateway:servers:read</code> and <code>mcp-gateway:servers:invoke</code>.</li>}</ol>
            <div className="small" style={{ marginTop: 8 }}>
              <b>Settings of the agent service that go with it</b>
              <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>{guide.agentSettings.map((line) => <li key={line}><code>{line.split(':')[0]}</code>{line.slice(line.indexOf(':'))}</li>)}</ul>
            </div>
          </details>
        )}
        <div>
          <b className="small">What Flowark may do</b>
          <div className="stack" style={{ marginTop: 6, gap: 4 }}>
            {offered.map(([o, label]) => (
              <label key={o} className="inline-check" style={{ alignItems: 'flex-start' }}>
                <input type="checkbox" checked={draft.capabilities.includes(o)} onChange={() => toggle(o)} />
                <span>{label} <span className="mono small muted">{o}</span>
                  {guide?.reads[o] && <span className="small muted" data-testid={`needs-${o}`} style={{ display: 'block' }}>Needs: {guide.reads[o]}</span>}
                </span>
              </label>
            ))}
          </div>
          {guide?.notRead && <p className="small muted" style={{ margin: '6px 0 0' }}>{guide.notRead}</p>}
          <p className="small muted" style={{ margin: '6px 0 0' }}>
            Reading a dashboard and running its panel queries is how Flowark explains things like consumer lag; without them a dashboard stays a link.
          </p>
        </div>
        {twin && <label className="inline-check"><input type="checkbox" checked={shared} onChange={(e) => setShared(e.target.checked)} /> Use the same connection for {twin.toolName}</label>}
        <div className="grid">
          <label className="field">Rate cap (calls a minute, optional)
            <input aria-label="Rate cap" inputMode="numeric" value={draft.rate} onChange={(e) => set({ rate: e.target.value })} placeholder="tool default" />
          </label>
          <label className="field">Searches at a time (optional)
            <input aria-label="Searches at a time" inputMode="numeric" value={draft.concurrent} onChange={(e) => set({ concurrent: e.target.value })} placeholder="tool default" />
          </label>
        </div>
        <p className="small muted" style={{ margin: 0 }}>
          Retries, backoff and the circuit breaker are agent-service configuration with tested defaults.
        </p>
        <div className="note"><b>Test read</b> saves nothing: it runs one read through the saved connection now and shows the result once. It proves the address and the token work and that the log search is allowed; the other reads need the scopes listed above. Save first after a change.</div>
        {test.data && (
          <div className={`alert ${test.data.ok ? 'ok' : 'err'}`} role="status" data-testid="test-result" style={{ margin: 0 }}>
            <b>{test.data.ok ? 'Read worked' : 'Read failed'}</b>: {test.data.message} <span className="muted small">({test.data.durationMs} ms, not stored)</span>
            {!test.data.ok && guide && /not allowed|permission|scope|forbidden|40[13]/i.test(test.data.message) && (
              <div className="small" data-testid="scope-hint" style={{ marginTop: 4 }}>The credential is missing a permission. Compare it with the <b>Needs</b> lines above and the steps under "How to create the {guide.name} credential".</div>
            )}
          </div>
        )}
        <ErrorAlert error={test.error} />
        {problems.length > 0 && <div className="small muted" data-testid="connector-problems">{problems.join(' ')}</div>}
        <ErrorAlert error={save.error ?? remove.error} />
        <div className="row">
          <button onClick={() => { test.reset(); test.mutate(connector.toolId); }} disabled={!connector.configured || test.isPending}
            title={connector.configured ? undefined : 'Save the connection first'}>{test.isPending ? 'Testing…' : 'Test read'}</button>
          {connector.configured && (
            <button onClick={async () => {
              if (await confirm({ title: `Remove the connection of ${connector.toolName}?`, body: 'The tool keeps its links; Flowark stops reading it.', confirmLabel: 'Remove connection', danger: true })) {
                remove.mutate(connector.toolId, { onSuccess: onClose });
              }
            }}>Remove</button>
          )}
          <span style={{ flex: 1 }} />
          <button onClick={onClose}>Cancel</button>
          <button className="primary" onClick={submit} disabled={save.isPending || problems.length > 0}>Save</button>
        </div>
      </aside>
    </>
  );
}

/** Settings → Connectors: per tool, how the agents read it (the vendor's CLI or an MCP server), with a reference to the secret. */
export function ConnectorsSection() {
  const { product } = useProduct();
  const organizationId = product.organizationId ?? 0;
  const connectors = useConnectors(organizationId);
  const [editing, setEditing] = useState<number | null>(null);
  const tools = useOrgTools(organizationId);

  if (!readsTools(product.investigationModeDefault)) return <SwitchModeNote />;
  if (connectors.isError) return <ErrorAlert error={connectors.error} />;
  if (!connectors.data) return <div className="empty">Loading…</div>;
  const list = connectors.data;
  const current = list.find((c) => c.toolId === editing);
  const dynatrace = current?.vendor?.toLowerCase() === 'dynatrace';
  const tool = tools.data?.find((t) => t.id === current?.toolId);
  const mcpDefault = dynatrace ? dynatraceMcpUrl(tool?.baseUrl || tool?.environments?.[0]?.baseUrl) : undefined;

  return (
    <>
      <div className="card stack">
        <h2>Secret store</h2>
        <p className="muted small" style={{ margin: 0 }}>
          Flowark never stores tokens, keys or passwords. It keeps only a reference and reads the secret from your organization&apos;s store each time
          it calls a tool; nothing is cached on disk.
        </p>
      </div>
      <div className="card stack">
        <h2 style={{ margin: 0 }}>How Flowark reads your tools</h2>
        <p className="muted small" style={{ margin: 0 }}>
          For each tool, choose the way the agents read it: the tool&apos;s <b>MCP server</b> or its <b>official command-line tool</b>. Either way Flowark
          only calls the read operations ticked here; anything else is refused before it runs. A tool without a connection still gets links. The tools
          themselves are defined in Organizations.
        </p>
        {list.length === 0 ? <div className="empty">This organization has no tools yet. Add them in Organizations.</div> : (
          <div className="table-scroll">
            <table>
              <thead><tr><th>Tool</th><th>Connected by</th><th>Secret reference</th><th>Can do</th><th /></tr></thead>
              <tbody>
                {list.map((c) => (
                  <tr key={c.toolId} data-testid={`connector-${c.toolName}`}>
                    <td><b>{c.toolName}</b>{c.vendor && <div className="small muted">{c.vendor}{EXPERIMENTAL[c.vendor.toLowerCase()] && <> · <span className="badge warn" title={EXPERIMENTAL[c.vendor.toLowerCase()]}>Experimental</span></>}</div>}</td>
                    <td>{c.configured && c.transport ? (
                      <div><span className="badge">{c.transport === 'mcp' ? 'MCP server' : 'CLI'}</span>
                        <div className="small mono" style={{ marginTop: 4 }}>{c.transport === 'mcp' ? c.mcpUrl : c.cliVersion ?? ''}</div></div>
                    ) : <span className="muted small">Not set up (links only)</span>}</td>
                    <td className="secret">{c.configured ? c.secretRef : ''}</td>
                    <td><div className="srcs" style={{ marginTop: 0 }}>{c.configured ? c.capabilities.map((o) => <span key={o} className="mono">{o}</span>) : null}</div></td>
                    <td className="row-actions"><button className="small" onClick={() => setEditing(c.toolId)}>{c.configured ? 'Edit' : 'Set up'}</button></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <p className="small muted" style={{ margin: 0 }}>
          A test shows its result once and does not keep it.
        </p>
      </div>
      <div className="rules"><b>Read-only</b> Flowark only makes read and query calls with a read-only credential per tool. Write operations of an MCP server or CLI (apply, delete, create…) are never callable, whatever the credential allows.</div>
      {current && !tools.isLoading && <ConnectionDrawer key={current.toolId} organizationId={organizationId} connector={current} mcpDefault={mcpDefault}
        twin={dynatrace ? list.find((c) => c.toolId !== current.toolId && c.vendor === current.vendor) : undefined} onClose={() => setEditing(null)} />}
    </>
  );
}
