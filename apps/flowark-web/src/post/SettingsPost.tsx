/** Post-MVP mock: the Settings sections that were greyed out (plus Flow Pulse). Demo data only; nothing is saved. */
import { useState } from 'react';
import { useEnvironments } from '../api/hooks';
import { useProduct } from '../product';
import { AiSettings } from './AiModelPost';
import { ConnectorsSettings } from './ConnectorsPost';
import { NotAllowed, canAdminInstallation, canAdminProduct, useDemo } from './demo';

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
