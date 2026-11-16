/** Post-MVP mock: the Settings sections that were greyed out (plus Flow Pulse). Demo data only; nothing is saved. */
import { useState } from 'react';
import { useEnvironments } from '../api/hooks';
import { useProduct } from '../product';
import { NotAllowed, Rules, canAdminInstallation, canAdminProduct, useDemo } from './demo';

export type PostSection = 'pulse' | 'connectors' | 'pii' | 'ai' | 'deployment';

const Save = ({ label = 'Saved. Recorded in the audit log.' }: { label?: string }) => {
  const { toast } = useDemo();
  return <div className="actions"><button onClick={() => toast(label)}>Save</button></div>;
};

function PulseSettings() {
  const { productId } = useProduct();
  const { toast } = useDemo();
  const envs = (useEnvironments(productId).data ?? []).map((e) => e.name);
  const [rows, setRows] = useState<Array<[string, string]>>([['production', 'every 30 min'], ['staging', 'every hour']]);
  const free = envs.filter((e) => !rows.some(([n]) => n === e));
  const INTERVALS = ['every 5 min', 'every 15 min', 'every 30 min', 'every hour'];
  return (
    <>
      <div className="card stack"><h2>How often</h2>
        <p className="muted small" style={{ margin: 0 }}>Add a row for each environment Flow Pulse should check. Environments without a row are not checked.</p>
        <div>
          {rows.map(([env, every], i) => (
            <div className="envrow" key={env}>
              <select aria-label={`Environment ${i + 1}`} value={env} onChange={(e) => setRows(rows.map((r, j) => (j === i ? [e.target.value, r[1]] : r)))}>
                {[env, ...free].map((n) => <option key={n}>{n}</option>)}
              </select>
              <select aria-label={`Interval ${i + 1}`} value={every} onChange={(e) => setRows(rows.map((r, j) => (j === i ? [r[0], e.target.value] : r)))}>
                {INTERVALS.map((n) => <option key={n}>{n}</option>)}
              </select>
              <button className="icon-btn" title="Remove" onClick={() => setRows(rows.filter((_, j) => j !== i))}>✕</button>
            </div>
          ))}
          <button className="small" disabled={free.length === 0} onClick={() => setRows([...rows, [free[0], 'every hour']])}>+ Add environment</button>
        </div>
        <p className="small muted" style={{ margin: 0 }}>Each check looks back over the same period (every 30 min = the last 30 minutes). About 650 read calls per hour across 4 tools, within their rate limits.</p>
      </div>
      <div className="card stack"><h2>Business hours</h2>
        <div className="grid">
          <label className="field">Days<select><option>Monday to Friday</option><option>Every day</option></select></label>
          <label className="field">From<input defaultValue="07:00" /></label><label className="field">To<input defaultValue="20:00" /></label>
          <label className="field">Time zone<select><option>Europe/London</option></select></label>
        </div>
        <p className="small muted" style={{ margin: 0 }}>A step with no success messages is red in business hours and amber outside them. Workflows that run on a schedule use their own run window instead (set on the workflow: Nightly Settlement Report, 02:00-03:00).</p>
      </div>
      <div className="card stack"><h2>Red, amber and green</h2>
        <p className="small" style={{ margin: 0 }}>Flowark does not set thresholds. Dashboards are red or amber when their own panels or alerts say so in your tools; message flow is red when a step logged no success message in the period.</p>
      </div>
      <div className="card stack"><h2>Who is told</h2>
        <label className="inline-check"><input type="checkbox" defaultChecked /> E-mail the team that owns the system (Teams) when something turns red</label>
        <label className="inline-check"><input type="checkbox" defaultChecked /> E-mail a weekly coverage summary to the owners</label>
        <label className="inline-check"><input type="checkbox" disabled /> Post to Slack <span className="badge">connector off</span></label>
        <p className="small muted" style={{ margin: 0 }}>Your tools keep their own alerts. Flowark's e-mail adds the one-line health of every related workflow and dashboard.</p>
      </div>
      <div className="actions"><button onClick={() => toast('Saved. Recorded in the audit log.')}>Save</button></div>
    </>
  );
}

const TOOLS: Array<{ tool: string; ref?: string; read?: string; expires?: React.ReactNode; test?: string; none?: string }> = [
  { tool: 'Splunk', ref: 'secret/flowark/splunk#token', read: 'search (indexes payments, lambda)', expires: <span className="badge err">expired 12 Nov</span>, test: '401, the token in Vault has expired.' },
  { tool: 'Datadog', ref: 'secret/flowark/datadog#api_key, #app_key', read: 'logs, APM, monitors, dashboards (read)', expires: 'no expiry', test: 'OK, write refused.' },
  { tool: 'Grafana', ref: 'secret/flowark/grafana#token', read: 'dashboards and panel queries (Viewer)', expires: <span className="badge warn">in 106 days</span>, test: 'OK.' },
  { tool: 'CloudWatch', ref: 'IAM role flowark-readonly (no secret)', read: 'Logs Insights, metrics, alarms (read)', expires: 'no expiry', test: 'OK.' },
  { tool: 'Kibana', ref: 'secret/flowark/kibana#password', read: 'index kafka-*', expires: 'no expiry', test: 'index kafka-* OK, index msk-* 403.' },
  { tool: 'Dynatrace', none: 'No read access: links only.' },
  { tool: 'Internal Log Portal', none: 'No API: links only.' },
];

function ConnectorsSettings() {
  const { toast } = useDemo();
  const [edit, setEdit] = useState<string | null>(null);
  return (
    <>
      <div className="card stack"><h2>Secret store</h2>
        <p className="muted small" style={{ margin: 0 }}>Flowark never stores tokens, keys or passwords. It keeps only a reference and reads the secret from your organization's store each time it calls a tool; nothing is cached on disk.</p>
        <dl className="kv"><dt>Store</dt><dd>HashiCorp Vault · <span className="mono">https://vault.acme.internal</span></dd><dt>Flowark signs in with</dt><dd>Kubernetes service account <span className="mono">flowark</span> (role <span className="mono">flowark-readonly</span>)</dd><dt>Also supported</dt><dd>AWS Secrets Manager, Azure Key Vault, Google Secret Manager, CyberArk</dd></dl>
        <p className="small muted" style={{ margin: 0 }}>Set at install time (Deployment); shown here so Flowark Admins know where the references point.</p>
      </div>
      <div className="card stack"><div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Read access to your tools</h2><button className="small primary" onClick={() => setEdit('Splunk')}>+ Add read access</button></div>
        <p className="muted small" style={{ margin: 0 }}>What Flowark may read when it checks systems (Investigate) and runs Flow Pulse. Without read access a tool still gets links, as in the MVP. The tools themselves are defined in Organizations.</p>
        <div className="table-scroll"><table>
          <thead><tr><th>Tool</th><th>Secret reference</th><th>Can read</th><th>Expires</th><th /></tr></thead>
          <tbody>{TOOLS.map((t) => (
            <tr key={t.tool}><td><b>{t.tool}</b></td>
              {t.none ? <td colSpan={3} className="muted small">{t.none}</td> : <><td className="secret">{t.ref}</td><td className="small">{t.read}</td><td>{t.expires}</td></>}
              <td className="row-actions">{!t.none && <button className="small" onClick={() => toast(`Test read: ${t.test} Not stored.`)}>Test</button>}
                {t.tool !== 'Internal Log Portal' && <button className="small" onClick={() => setEdit(t.tool)}>{t.none ? 'Add' : 'Edit'}</button>}</td></tr>))}</tbody>
        </table></div>
        <p className="small muted" style={{ margin: 0 }}>Expiry is read from the secret store or the tool when the page opens. Test results are shown once and not kept; failed reads during Investigate or Flow Pulse show up there.</p>
      </div>
      <div className="card stack"><h2>Sending messages <span className="badge">off</span></h2>
        <p className="muted small" style={{ margin: 0 }}>These let Flowark send messages outside Flowark, so they are off until a Flowark Admin turns each one on. They never write to the systems being investigated.</p>
        <table><tbody>
          <tr><td><b>Slack</b></td><td className="small muted">post Flow Pulse e-mails to a channel</td><td><button className="small" onClick={() => toast("Turning on Slack asks for the workspace and channel, and an admin's confirmation.")}>Turn on</button></td></tr>
          <tr><td><b>PagerDuty</b></td><td className="small muted">open an incident when Flow Pulse turns red</td><td><button className="small" onClick={() => toast("Turning on PagerDuty asks for an integration key and an admin's confirmation.")}>Turn on</button></td></tr>
        </tbody></table>
      </div>
      <Rules label="Read-only">Flowark checks every credential when it is saved and on every test: if it can write, delete or change anything, Flowark refuses it and asks for a read-only one.</Rules>
      {edit && (
        <>
          <div className="drawer-backdrop" onClick={() => setEdit(null)} />
          <aside className="drawer stack" aria-label={`${edit}: read access`}>
            <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0, fontSize: 16 }}>{edit}: read access</h2><button className="icon-btn" onClick={() => setEdit(null)} title="Close">✕</button></div>
            {edit === 'Splunk' && <div className="alert err" style={{ margin: 0 }}><b>The token in Vault expired on 12 Nov.</b> Rotate it in Vault under the same path; Flowark picks up the new one on its next call. Links still work meanwhile.</div>}
            <label className="field">Address<input readOnly defaultValue={`from Organizations → Tools (${edit})`} /></label>
            <label className="field">Kind of access<select><option>Token of a read-only user</option><option>Username and password</option></select></label>
            <label className="field">Secret reference<input className="secret" defaultValue={`secret/flowark/${edit.toLowerCase().replace(/\s+/g, '-')}#token`} /></label>
            <p className="small muted" style={{ margin: 0 }}>A path in your secret store (HashiCorp Vault). The token itself is never typed into or stored by Flowark.</p>
            <details><summary className="small" style={{ cursor: 'pointer' }}>Limit how hard Flowark reads (optional)</summary>
              <div className="stack" style={{ marginTop: 8 }}>
                <label className="field">At most<select><option>tool default</option><option>5 searches at a time</option></select></label>
                <p className="small muted" style={{ margin: 0 }}>Flowark shares the tool's API limits with your own users, dashboards and alerts. A cap keeps Flow Pulse and investigations from using up the quota of the read-only user, so your teams' own searches are never queued behind Flowark's.</p>
              </div></details>
            <div className="note"><b>Test read</b> runs now and is not saved: a search, and a write attempt that must be refused.</div>
            <div className="row"><button onClick={() => toast('Test read: 401, the token in Vault has expired. Nothing was saved.')}>Test read</button><span style={{ flex: 1 }} /><button onClick={() => setEdit(null)}>Cancel</button><button className="primary" onClick={() => { setEdit(null); toast('Saved. Recorded in the audit log.'); }}>Save</button></div>
          </aside>
        </>
      )}
    </>
  );
}

const PII = [['E-mail addresses', 'built-in', '[email]', true], ['Card numbers', 'built-in, checks the Luhn digit', '[card ••4242]', true], ['Phone numbers', 'built-in', '[phone]', true], ['IBAN', 'built-in', '[iban]', true], ['Customer id', 'CUST-[0-9]{6}', '[customer]', true], ['Names', 'built-in, may hide some product names', '[name]', false]] as const;
function PiiSettings() {
  const { toast } = useDemo();
  const [on, setOn] = useState<Record<string, boolean>>(Object.fromEntries(PII.map(([n, , , c]) => [n, c])));
  const raw = 'corr=PAY-20261109-4829 customer=CUST-008841 email=j.doe@example.com card=4242424242424242 Connection is not available';
  const masked = (
    <>corr=PAY-20261109-4829 customer={on['Customer id'] ? <span className="mask">[customer]</span> : 'CUST-008841'} email={on['E-mail addresses'] ? <span className="mask">[email]</span> : 'j.doe@example.com'} card={on['Card numbers'] ? <span className="mask">[card ••4242]</span> : '4242424242424242'} Connection is not available</>
  );
  return (
    <>
      <div className="card stack"><h2>What is masked</h2>
        <p className="muted small" style={{ margin: 0 }}>Masking runs on anything Flowark reads before it goes to the AI model, and on the evidence lines shown in answers and e-mails. Links into your tools are not changed: people with access to the tool still see the real data there.</p>
        <div>{PII.map(([n, how, to]) => (
          <div className="rule" key={n}><input type="checkbox" checked={on[n]} onChange={(e) => setOn({ ...on, [n]: e.target.checked })} aria-label={n} /><b>{n}</b><span className="small muted">{how}</span><span className="small">→ <span className="mask">{to}</span></span></div>))}</div>
        <button className="small" onClick={() => toast('Adds a custom pattern with a name and a replacement.')}>+ Add pattern</button>
      </div>
      <div className="card stack"><h2>Try it on a log line</h2>
        <textarea style={{ minHeight: 60 }} defaultValue={`14:02:39 payment-api ERROR ${raw}`} aria-label="Sample log line" />
        <div className="dr-code">14:02:39 payment-api ERROR {masked}</div>
        <p className="small muted" style={{ margin: 0 }}>Identifiers used to investigate (payment, order, correlation ids) are kept so the answer still points at the right record.</p>
      </div>
      <Save />
    </>
  );
}

const USAGE: Array<[string, string, string, string, string, string, string, string]> = [
  ['14:31', 'Tatha R.', 'Flowark Demo', 'What happened to payment PAY-20261109-4829?', '18,240', '1,180', '$0.11', 'fwk-7c1e'],
  ['14:30', 'Flow Pulse', 'Flowark Demo', 'summary of the 14:30 check', '6,020', '310', '$0.03', 'fwk-7c1d'],
  ['13:02', 'Sam Okoro', 'Flowark Demo', 'Was order ORD-88213 created in every system?', '9,410', '520', '$0.05', 'fwk-7c2a'],
];
function AiSettings() {
  const { toast } = useDemo();
  const [route, setRoute] = useState<'direct' | 'gw'>('gw');
  return (
    <>
      <div className="card stack"><h2>How Flowark reaches the model</h2>
        <div className="radio-cards" style={{ margin: 0 }}>
          <label className={`radio-card${route === 'direct' ? ' selected' : ''}`}><input type="radio" name="route" checked={route === 'direct'} onChange={() => setRoute('direct')} /><span><b>Directly</b><small>Flowark calls the provider (Anthropic, Amazon Bedrock, Google Vertex AI, Azure OpenAI, OpenAI).</small></span></label>
          <label className={`radio-card${route === 'gw' ? ' selected' : ''}`}><input type="radio" name="route" checked={route === 'gw'} onChange={() => setRoute('gw')} /><span><b>Through your AI gateway</b><small>Every call goes to your company's AI proxy (for example LiteLLM, Portkey, Kong or an in-house gateway), which logs, meters and routes it.</small></span></label>
        </div>
        {route === 'direct' ? (
          <div className="grid">
            <label className="field">Provider<select><option>Anthropic</option><option>Amazon Bedrock</option><option>Google Vertex AI</option><option>Azure OpenAI</option><option>OpenAI</option></select></label>
            <label className="field">Model<select><option>claude-opus-5-5</option><option>claude-sonnet-5-5</option></select></label>
            <label className="field">API key (secret reference)<input className="secret" defaultValue="secret/flowark/anthropic#api_key" /></label>
            <label className="field">Data region<select><option>EU</option><option>US</option></select></label>
          </div>
        ) : (
          <>
            <div className="grid">
              <label className="field">Gateway URL<input className="secret" defaultValue="https://ai-gateway.acme.internal/v1" /></label>
              <label className="field">API style<select><option>OpenAI-compatible</option><option>Anthropic Messages</option><option>Amazon Bedrock</option></select></label>
              <label className="field">Model name at the gateway<input className="secret" defaultValue="claude-opus-5-5" /></label>
              <label className="field">Gateway key (secret reference)<input className="secret" defaultValue="secret/flowark/ai-gateway#key" /></label>
            </div>
            <label className="field">Extra headers for the gateway<input className="secret" defaultValue="X-Team: flowark, X-Cost-Center: sre-platform" /></label>
            <p className="small muted" style={{ margin: 0 }}>Flowark adds an <span className="mono">X-Flowark-Request</span> id to each call, so the gateway's logs and the audit log can be matched. Data region and model choice are then the gateway's job.</p>
          </>
        )}
        <div className="row"><button className="small" onClick={() => toast(route === 'gw' ? 'Test: the gateway answered with claude-opus-5-5 in 1.4 s. Not saved.' : 'Test: the model answered in 1.2 s. Not saved.')}>Test</button></div>
      </div>
      <div className="card stack"><h2>Where AI may be used</h2>
        <table><thead><tr><th>Environment</th><th>Questions in Investigate</th><th>Explain Flow Pulse alerts</th></tr></thead><tbody>
          <tr><td>production</td><td><input type="checkbox" defaultChecked /></td><td><input type="checkbox" defaultChecked /></td></tr>
          <tr><td>staging</td><td><input type="checkbox" defaultChecked /></td><td><input type="checkbox" defaultChecked /></td></tr>
          <tr><td>dev</td><td><input type="checkbox" defaultChecked /></td><td><input type="checkbox" /></td></tr>
        </tbody></table></div>
      <div className="card stack"><h2>Limits</h2>
        <div className="grid"><label className="field">Time per investigation<select><option>30 s</option><option>60 s</option></select></label><label className="field">Reads per investigation<select><option>40</option></select></label><label className="field">Spend per month<input defaultValue="$400" /></label></div>
        <p className="small muted" style={{ margin: 0 }}>This month: 1,240 investigations, 24.1 M tokens in, 1.6 M out, $212 of $400.</p>
      </div>
      <div className="card stack"><div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0 }}>Usage per investigation</h2><button className="small" onClick={() => toast('Downloaded ai-usage-2026-11.csv.')}>Export CSV</button></div>
        <p className="muted small" style={{ margin: 0 }}>Tokens for every investigation, as reported by the model or your AI gateway. The same numbers are shown under each answer in Investigate.</p>
        <div className="table-scroll"><table><thead><tr><th>When</th><th>Who</th><th>Product</th><th>Question</th><th>Tokens in</th><th>Tokens out</th><th>Cost</th><th>Request id</th></tr></thead>
          <tbody>{USAGE.map((u) => <tr key={u[7]}>{u.map((c, i) => <td key={i} className={i === 7 ? 'mono' : i === 3 || i === 0 ? 'small' : undefined}>{c}</td>)}</tr>)}</tbody></table></div>
      </div>
      <div className="note"><b>What is sent to the model:</b> the question, the workflow and systems, and short evidence lines after PII masking. Never whole logs, never credentials. Log text is passed as quoted data, never as instructions.</div>
      <Save />
    </>
  );
}

function DeploymentSettings() {
  return (
    <>
      <div className="card stack"><h2>This installation</h2>
        <dl className="kv"><dt>Version</dt><dd>Flowark 1.0.0</dd><dt>Database</dt><dd>PostgreSQL 16 (flowark-db.internal)</dd><dt>Secret store</dt><dd>HashiCorp Vault, Kubernetes auth, path secret/flowark</dd><dt>Outbound calls</dt><dd>only to the tools in Connectors, status pages of your systems and platforms, and the AI model or your AI gateway</dd></dl>
        <p className="small muted" style={{ margin: 0 }}>Read only here: set at install time (Helm values or environment variables).</p></div>
      <div className="card stack"><h2>Keeping data</h2>
        <div className="grid"><label className="field">Answers and evidence lines<select><option>30 days</option><option>90 days</option></select></label><label className="field">Flow Pulse history<select><option>90 days</option></select></label><label className="field">Audit log<select><option>1 year</option></select></label></div>
        <Save />
      </div>
    </>
  );
}

/** One post-MVP settings section, gated by the demo role. */
export function PostSettingsSection({ section }: { section: PostSection }) {
  const { role } = useDemo();
  if (section === 'pulse') {
    return canAdminProduct(role) ? <PulseSettings /> : <NotAllowed title="Settings are read-only for you">You are a Product Investigator. Product Admins change Flow Pulse settings for their product.</NotAllowed>;
  }
  if (!canAdminInstallation(role)) return <NotAllowed title="Only Flowark Admins change this">Connectors, PII masking, the AI model and Deployment belong to the whole installation. You are a {role === 'product_admin' ? 'Product Admin' : 'Product Investigator'}.</NotAllowed>;
  return { connectors: <ConnectorsSettings />, pii: <PiiSettings />, ai: <AiSettings />, deployment: <DeploymentSettings /> }[section];
}
