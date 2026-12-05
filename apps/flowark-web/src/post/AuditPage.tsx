/** Post-MVP mock: the audit log of configuration changes (not sign-ins or investigations). Demo data only. */
import { useState } from 'react';
import { PageHead } from '../components/common';
import { NotAllowed, canAdminProduct, useDemo } from './demo';

interface Entry { when: string; who: string; kind: string; verb: string; what: string; scope?: string; details: string; detail?: boolean }
const ENTRIES: Entry[] = [
  { when: 'today 14:12', who: 'Priya Nair', kind: 'Workflow', verb: 'Changed', what: 'Settle Payment', scope: 'Flowark Demo', details: 'success message added for Warehouse Consumer', detail: true },
  { when: 'today 11:05', who: 'Priya Nair', kind: 'Settings', verb: 'Changed', what: 'Flow Pulse', scope: 'Flowark Demo', details: 'production: every 15 min → every 30 min' },
  { when: 'today 09:02', who: 'Ana Silva', kind: 'Connector', verb: 'Changed', what: 'Grafana', details: 'secret reference changed' },
  { when: 'Fri 16:40', who: 'Ana Silva', kind: 'Platform', verb: 'Added', what: 'AWS MSK', scope: 'shared', details: 'environments production, staging; region us-east-1' },
  { when: 'Fri 15:10', who: 'Priya Nair', kind: 'System', verb: 'Restricted', what: 'Payments DB', scope: 'Flowark Demo', details: 'details visible to: everyone → payments-oncall, payments-leads' },
  { when: 'Thu 10:30', who: 'Sam Okoro', kind: 'System', verb: 'Changed', what: 'Stripe API', scope: 'Flowark Demo', details: 'status link added: https://status.stripe.com' },
  { when: 'Wed 09:00', who: 'Ana Silva', kind: 'Sign-in', verb: 'Changed', what: 'Groups and roles', details: 'group payments-leads → Product Admin, Flowark Demo' },
  { when: '2 Nov', who: 'Ana Silva', kind: 'Organization', verb: 'Added', what: 'Default organization', details: 'created with 3 environments, 7 tools' },
];

export function AuditPage() {
  const { role, toast, signIn } = useDemo();
  const [open, setOpen] = useState(false);
  const [kind, setKind] = useState('Everything');
  if (!canAdminProduct(role)) return <div><PageHead title="Audit log" /><NotAllowed title="The audit log is for admins">Flowark Admins see every change; Product Admins see the changes to their own products. You are a Product Investigator.</NotAllowed></div>;
  const list = ENTRIES.filter((e) => (role === 'flowark_admin' || e.scope === 'Flowark Demo') && (kind === 'Everything' || e.kind === kind));
  return (
    <div>
      <PageHead title="Audit log"><button onClick={() => toast('Downloaded audit-2026-11-15.csv (filtered rows).')}>Export CSV</button></PageHead>
      <p className="lead">Every change to how Flowark is set up: organizations, products, environments, tools, platforms, systems, workflows, attributes and settings. Who changed it, when, and what it was before. Sign-ins and investigations are not recorded here.</p>
      {signIn === 'none' && <div className="alert warn">Sign-in is not set up, so Flowark cannot tell who made a change: entries are recorded as "anonymous".</div>}
      <div className="filters">
        <select aria-label="Period"><option>Last 30 days</option><option>Last 7 days</option><option>Last year</option></select>
        <select aria-label="Kind" value={kind} onChange={(e) => setKind(e.target.value)}>
          {['Everything', 'Organization', 'Platform', 'System', 'Workflow', 'Settings', 'Connector', 'Sign-in'].map((k) => <option key={k}>{k}</option>)}
        </select>
        <select aria-label="Product"><option>All products</option><option>Flowark Demo</option><option>Logistics Platform</option></select>
      </div>
      <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
        {list.length === 0 ? <div className="empty">No changes match these filters in the last 30 days.</div> : (
          <table className="dr-res">
            <thead><tr><th>When</th><th>Who</th><th>Change</th><th>What</th><th>Details</th></tr></thead>
            <tbody>{list.map((e) => (
              <tr key={e.when + e.what} className={e.detail ? 'click' : undefined} onClick={() => e.detail && setOpen(true)} style={e.detail ? { cursor: 'pointer' } : undefined}>
                <td className="small">{e.when}</td><td>{signIn === 'none' ? 'anonymous' : e.who}</td><td><span className="kind">{e.kind}</span><div>{e.verb}</div></td>
                <td>{e.what}{e.scope && <span className="dr-sysmeta"> {e.scope}</span>}</td><td className="small">{e.details}</td></tr>))}</tbody>
          </table>
        )}
      </div>
      <div className="rules"><b>Kept</b><span>Entries cannot be changed or deleted and are kept for 1 year (Settings → Deployment). Secret values never appear: a changed secret reference shows only that it changed.</span></div>
      {open && (
        <>
          <div className="drawer-backdrop" onClick={() => setOpen(false)} />
          <aside className="drawer stack" aria-label="Audit entry">
            <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0, fontSize: 16 }}>Workflow Settle Payment changed</h2><button className="icon-btn" onClick={() => setOpen(false)} title="Close">✕</button></div>
            <dl className="kv"><dt>Who</dt><dd>Priya Nair (Product Admin, Flowark Demo, via group payments-leads)</dd><dt>When</dt><dd>15 Nov 2026, 14:12:31</dd><dt>Where</dt><dd>Workflows → Settle Payment → Kafka Order Events → Warehouse Consumer</dd><dt>How</dt><dd>web app</dd></dl>
            <div className="diff">
              <div className="ctx">  connection: Kafka Order Events → Warehouse Consumer (kafka · async)</div>
              <div className="del">- logHints.success: (none)</div>
              <div className="add">+ logHints.success: "Received order event"</div>
            </div>
            <div className="row"><span style={{ flex: 1 }} /><button onClick={() => toast('Copied the entry as JSON.')}>Copy as JSON</button></div>
          </aside>
        </>
      )}
    </div>
  );
}
