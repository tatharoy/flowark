/** Post-MVP mock: Flow Pulse. Health of the product (messages flowing + what the teams' dashboards say) and Coverage suggestions. */
import { Fragment, useState } from 'react';
import { useEnvironments, useSystems } from '../api/hooks';
import { ICONS, Icon, SystemIcon } from '../icons';
import { PageHead, Tabs } from '../components/common';
import { useProduct } from '../product';
import { Rules, St, useDemo } from './demo';

type S = 'ok' | 'warn' | 'err' | 'unk';
type Tab = 'health' | 'coverage';
type View = 'live' | 'empty' | 'errors';

const TOOLS: Record<string, string> = { Datadog: 'datadog', Grafana: 'grafana', Dynatrace: 'dynatrace', CloudWatch: 'cloudwatch', Kibana: 'kibana', Splunk: 'splunk' };
const ToolIcon = ({ tool }: { tool: string }) => (ICONS[TOOLS[tool]] ? <Icon icon={{ kind: 'brand', key: TOOLS[tool], icon: ICONS[TOOLS[tool]] }} size={14} /> : null);
const RAG: Record<S, string> = { ok: 'Green', warn: 'Amber', err: 'Red', unk: 'Broken link' };

interface Step { sys: string; msg: string; n: string; st?: S }
const FLOW: Array<{ wf: string; st: S; label: string; steps: Step[]; src: string }> = [
  { wf: 'Place Order', st: 'err', label: 'Stopped at Warehouse Consumer', src: 'Splunk, Kibana, Datadog APM', steps: [
    { sys: 'Order API', msg: 'Order accepted', n: '342' }, { sys: 'Orders DB', msg: 'order row written (APM)', n: '342' },
    { sys: 'Kafka Order Events', msg: 'order.created published', n: '342' }, { sys: 'Warehouse Consumer', msg: 'Received order event', n: '0 since 13:58', st: 'err' }] },
  { wf: 'Settle Payment', st: 'err', label: '212 failed at Payments DB', src: 'Datadog, Splunk, Kibana', steps: [
    { sys: 'API Gateway', msg: 'POST /payments/settle 2xx', n: '1,204' }, { sys: 'Payment API', msg: 'Payment settled', n: '986 of 1,198', st: 'err' },
    { sys: 'Kafka Order Events', msg: 'payments.settled published', n: '986' }, { sys: 'Notification Service', msg: 'Settlement mail sent', n: '980' }] },
  { wf: 'Create Payment', st: 'warn', label: 'Slower, all flowing', src: 'Datadog, Splunk, CloudWatch', steps: [
    { sys: 'API Gateway', msg: 'POST /payments 2xx', n: '2,410' }, { sys: 'Payment API', msg: 'Payment created', n: '2,402', st: 'warn' }, { sys: 'Fraud Check Lambda', msg: 'Fraud decision', n: '2,402' }] },
  { wf: 'Refund Payment', st: 'ok', label: 'Flowing', src: 'Splunk', steps: [{ sys: 'Payment API', msg: 'Refund accepted', n: '41' }, { sys: 'Stripe API', msg: 'refund.created (webhook log)', n: '41' }] },
  { wf: 'Payment History', st: 'ok', label: 'Flowing', src: 'Splunk, Datadog APM', steps: [{ sys: 'Payment API', msg: 'History served', n: '5,120' }, { sys: 'Redis Cache', msg: 'cache hit ratio (APM)', n: '94%' }] },
  { wf: 'Nightly Settlement Report', st: 'unk', label: 'Not expected now (runs 02:00)', src: 'Internal Log Portal', steps: [{ sys: 'Integration Hub', msg: 'Report export started', n: '—', st: 'unk' }] },
];

interface Dash { tool: string; name: string; st: S; says: string; shared?: boolean; note?: string }
const DASH: Array<{ group: string; sys?: string; dashes: Dash[]; none?: string }> = [
  { group: 'Product (shared)', dashes: [{ tool: 'Datadog', name: 'API SLOs (all services)', st: 'warn', says: 'api-gateway: 99.4% this month, error budget 12% left. Other 3 services within SLO.' }] },
  { group: 'AWS EKS cluster', dashes: [{ tool: 'Dynatrace', name: 'EKS cluster overview', st: 'ok', says: 'Nodes 12/12 ready, CPU 54%, no pods restarting.' }] },
  { group: '', sys: 'Payment API', dashes: [{ tool: 'Grafana', name: 'JVM metrics', st: 'err', says: '38 threads blocked waiting for DB connections; heap normal. Since 13:57.' }, { tool: 'Datadog', name: 'API SLOs (all services)', st: 'unk', says: 'payment-api is not on this dashboard.', shared: true }] },
  { group: '', sys: 'API Gateway', dashes: [{ tool: 'Datadog', name: 'API SLOs (all services)', st: 'warn', says: 'Availability 99.4% (objective 99.9%), 5xx at 6% since 13:57.', shared: true }] },
  { group: '', sys: 'Notification Service', dashes: [{ tool: 'Grafana', name: 'Mail queue', st: 'unk', says: 'Link broken (404).' }] },
  { group: 'AWS Lambda', dashes: [{ tool: 'CloudWatch', name: 'Lambda account overview', st: 'ok', says: 'Concurrency 18%, no throttles.' }] },
  { group: '', sys: 'Fraud Check Lambda', dashes: [{ tool: 'CloudWatch', name: 'Fraud Check: invocations', st: 'ok', says: 'p95 240 ms, errors 0.', note: 'No alert on errors' }] },
  { group: 'AWS data services', dashes: [] },
  { group: '', sys: 'Payments DB', dashes: [{ tool: 'Datadog', name: 'Payments DB: CPU and connections', st: 'err', says: 'CPU 97% (alert at 80%), connections 200/200, one query 92% of load.' }] },
  { group: 'AWS MSK', dashes: [{ tool: 'Datadog', name: 'MSK broker health', st: 'ok', says: 'Brokers 3/3, disk 41%.' }] },
  { group: '', sys: 'Kafka Order Events', dashes: [], none: 'No message-flow view: see suggestion' },
  { group: 'External', dashes: [] },
  { group: '', sys: 'Stripe API', dashes: [], none: 'No status page link: see suggestion' },
];

interface Sugg { sev: 'h' | 'm' | 'l'; title: string; text: string; act?: string; toast?: string; drawer?: boolean }
const SUGG: Sugg[] = [
  { sev: 'h', title: 'Warehouse Consumer has no success message defined', text: 'Flowark cannot tell whether it receives orders, so Place Order\'s flow check stops at Kafka. Its logs contain "Received order event" 40 times an hour; that looks like the one to use.', act: 'Define it in the workflow', toast: 'Opens Workflows → Place Order → Kafka Order Events → Warehouse Consumer (log hints).' },
  { sev: 'h', title: 'Kafka Order Events has no message-flow view', text: 'No dashboard shows messages in and out of order-events or the consumer lag, so a stuck consumer is found only through missing orders.', act: 'What it could show', drawer: true },
  { sev: 'h', title: 'Payment API is not on any SLO or SLA dashboard', text: 'The shared "API SLOs" dashboard covers 4 services, but not payment-api, the entry point of 3 workflows.', act: 'What it could show', drawer: true },
  { sev: 'h', title: 'Stripe API (external SaaS) has no health link', text: 'When Stripe has an outage nobody here sees it. Its public status page is https://status.stripe.com; add it to the system and Flowark reads it with every check.', act: 'Add it to the system', toast: 'Opens Systems → Stripe API.' },
  { sev: 'm', title: 'Fraud Check Lambda has no alert on errors or throttles', text: 'No CloudWatch alarm or Datadog monitor covers it, so a spike shows only here.' },
  { sev: 'l', title: 'The "Deadlocks" panel on Payments DB has had no data since 2 Nov', text: 'The metric may have been renamed in the last agent upgrade.', act: 'Open dashboard ↗', toast: 'Would open the dashboard in Datadog.' },
  { sev: 'l', title: 'Notification Service: the "Mail queue" dashboard link is broken (404)', text: 'The dashboard was deleted or moved.', act: 'Fix the link', toast: 'Opens Systems → Notification Service → Dashboards.' },
];

const Y = <span className="y">✓</span>, N = <span className="n">✗</span>, NA = <span className="na">n/a</span>, SH = <span className="sh">✓ shared</span>;
const COV: Array<[string, ...JSX.Element[]]> = [
  ['API Gateway', Y, Y, SH, NA, SH, Y, NA], ['Payment API', Y, Y, Y, NA, N, Y, NA], ['Fraud Check Lambda', Y, Y, Y, NA, NA, N, NA], ['Payments DB', NA, Y, Y, NA, NA, Y, NA],
  ['Kafka Order Events', Y, Y, Y, N, NA, N, NA], ['Warehouse Consumer', Y, N, N, NA, NA, N, NA], ['Notification Service', Y, Y, N, NA, NA, N, NA], ['Stripe API (external)', NA, Y, NA, NA, NA, NA, N],
];

export function PulsePage() {
  const { productId } = useProduct();
  const { toast } = useDemo();
  const systems = useSystems(productId).data?.content ?? [];
  const envs = useEnvironments(productId).data ?? [];
  const [tab, setTab] = useState<Tab>('health');
  const [view, setView] = useState<View>('live');
  const [drawer, setDrawer] = useState(false);
  const sysOf = (n: string) => systems.find((s) => s.name === n);
  const SysCell = ({ name }: { name: string }) => { const s = sysOf(name); return <div className="dr-sysname">{s && <SystemIcon system={s} size={18} />}<span>{name}<div className="dr-sysmeta">{s ? `${s.type}` : 'application · external SaaS'}</div></span></div>; };

  return (
    <div>
      <PageHead title="Flow Pulse">
        <select aria-label="Demo state" style={{ width: 'auto' }} value={view} onChange={(e) => setView(e.target.value as View)}>
          <option value="live">Demo: live</option><option value="empty">Demo: nothing linked yet</option><option value="errors">Demo: cannot read</option>
        </select>
        <select aria-label="Environment" style={{ width: 'auto' }}>{envs.map((e) => <option key={e.id}>{e.name}</option>)}</select>
        <span className="st run" title="How often: Settings → Flow Pulse"><i />Checked 14:00-14:30 · next 15:00</span>
      </PageHead>
      <Tabs<Tab> tabs={[{ id: 'health', label: 'Health of the product' }, { id: 'coverage', label: `Coverage (${SUGG.length})` }]} active={tab} onChange={setTab} />

      {view === 'empty' && (
        <div className="card" style={{ maxWidth: 820 }}>
          <h2 style={{ fontSize: 18 }}>No dashboards linked yet</h2>
          <p className="lead">Flowark looked at the dashboards in your tools (read-only list) and found 5 that match your platforms and systems by name, tags or queries. Link the right ones and Pulse starts reading them. Message-flow checks work already for the steps that have a success message.</p>
          <table><thead><tr><th /><th>Dashboard</th><th>In</th><th>Looks like it belongs to</th></tr></thead><tbody>
            {[['Payments DB: CPU and connections', 'Datadog', 'Payments DB (query on payments-db)', true], ['API SLOs (all services)', 'Datadog', 'product, shared by 4 systems (variable service)', true],
              ['JVM metrics', 'Grafana', 'Payment API (service=payment-api)', true], ['EKS cluster overview', 'Dynatrace', 'platform AWS EKS cluster', true], ['Orders API latency (old)', 'Grafana', 'Order API (not viewed for 8 months)', false]].map(([n, t, b, c]) => (
              <tr key={String(n)}><td><input type="checkbox" defaultChecked={Boolean(c)} /></td><td>{n}</td><td>{t}</td><td>{b}</td></tr>))}
          </tbody></table>
          <div className="actions"><button onClick={() => toast('Opens Systems to link dashboards by hand.')}>Link by hand</button><button className="primary" onClick={() => setView('live')}>Link 4 dashboards</button></div>
        </div>
      )}

      {view !== 'empty' && tab === 'health' && (
        <>
          <p className="lead">On a schedule Flowark checks two things for the whole product, not for one identifier: are messages flowing through every workflow (success messages in the logs), and what do the dashboards your teams built say.</p>
          <div className="answer">
            <div className="meta"><St s="err" label="2 problems" /><St s="warn" label="1 warning" /><St s="ok" label="everything else OK" /><span>· last 30 min · business hours</span></div>
            <h2 style={{ marginTop: 8 }}>Nothing reached the warehouse for 30 minutes, and Payments DB is overloaded.</h2>
            <p style={{ margin: 0 }}><b>Place Order:</b> 342 orders were published to Kafka Order Events, but Warehouse Consumer logged no "Received order event" since 13:58. <b>Settle Payment:</b> 212 of 1,198 payments failed to save; the "Payments DB: CPU and connections" dashboard is red (CPU 97%, all connections in use). <a href="#/investigate">Investigate this</a></p>
          </div>

          <h2 className="sec">Messages flowing, per workflow</h2>
          <p className="muted small" style={{ margin: '0 0 8px' }}>Count of each step's success message in the logs in the last 30 minutes. A step with no messages during business hours is red: nothing is flowing in.</p>
          <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
            <table className="dr-res">
              <thead><tr><th>Workflow</th><th>Status</th><th>Success messages, last 30 min</th><th>From</th></tr></thead>
              <tbody>{FLOW.map((f) => (
                <tr key={f.wf} className={f.st === 'err' ? 'bad' : ''}>
                  <td><b>{f.wf}</b></td><td><St s={f.st} label={f.label} /></td>
                  <td><div className="chain">{f.steps.map((s, i) => (
                    <Fragment key={s.sys + i}>{i > 0 && <span className="to">→</span>}<span className={`step-box ${s.st ?? ''}`} title={`Success message: ${s.msg}`}><b>{s.sys}</b><span className="n">{s.n}</span></span></Fragment>))}</div></td>
                  <td className="small muted">{f.src}</td></tr>))}</tbody>
            </table>
          </div>

          <h2 className="sec">What your dashboards say</h2>
          <p className="muted small" style={{ margin: '0 0 8px' }}>Red and amber come from the thresholds and alert states already set in your tools. Shared dashboards (for example one SLO dashboard for all APIs) are read per service.</p>
          <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
            <table className="dr-res">
              <thead><tr><th>System</th><th>Dashboard</th><th>Status</th><th>What it says</th><th /></tr></thead>
              <tbody>
                {DASH.map((g, gi) => {
                  const rows: JSX.Element[] = [];
                  if (g.group) {
                    rows.push(<tr key={`g${gi}`} className="grp"><td colSpan={5}>{g.group}{g.dashes.length === 0 && <span className="miss"> · no platform dashboard</span>}</td></tr>);
                    g.dashes.forEach((d, i) => rows.push(
                      <tr key={`g${gi}d${i}`} className={d.st === 'warn' ? 'warnrow' : ''}><td className="muted small">{g.group.startsWith('Product') ? 'all APIs' : 'platform'}</td>
                        <td><span className="dash-name"><ToolIcon tool={d.tool} />{d.name}</span><div className="dr-sysmeta">{d.tool}</div></td><td><St s={d.st} label={RAG[d.st]} /></td><td className="small">{d.says}</td>
                        <td><button className="small" onClick={() => toast(`Would open the dashboard in ${d.tool}.`)}>Open ↗</button></td></tr>));
                    return rows;
                  }
                  if (!g.dashes.length) return <tr key={`s${gi}`}><td className="keep"><SysCell name={g.sys!} /></td><td colSpan={4}><span className="miss">No dashboard. <button className="link-btn" onClick={() => setTab('coverage')}>{g.none ?? 'See suggestions'}</button></span></td></tr>;
                  return g.dashes.map((d, i) => (
                    <tr key={`s${gi}d${i}`} className={d.st === 'err' ? 'bad' : d.st === 'warn' ? 'warnrow' : ''}><td className="keep">{i === 0 && <SysCell name={g.sys!} />}</td>
                      <td><span className="dash-name"><ToolIcon tool={d.tool} />{d.name}</span><div className="dr-sysmeta">{d.tool}{d.shared ? ' · shared, read for this service' : ''}</div></td>
                      <td><St s={d.st} label={d.st === 'unk' && d.shared ? 'Not covered' : RAG[d.st]} /></td>
                      <td className="small">{d.says}{d.note && <div className="miss"><button className="link-btn" onClick={() => setTab('coverage')}>{d.note}</button></div>}</td>
                      <td><button className="small" onClick={() => toast(`Would open the dashboard in ${d.tool}.`)}>Open ↗</button></td></tr>));
                })}
              </tbody>
            </table>
          </div>
          {view === 'errors' && (
            <>
              <h2 className="sec">Something cannot be read</h2>
              <div className="card" style={{ padding: 0 }}><table className="dr-res"><tbody>
                <tr><td><b>Place Order</b><div className="dr-sysmeta">message flow · Kibana</div></td><td><St s="unk" label="Cannot check" /></td><td className="small">Kibana returned 403 for the log search of Kafka Order Events. The step is grey, not red: Flowark does not know whether messages flow. <button className="small" onClick={() => toast('Opens Settings → Connectors → Kibana.')}>Fix access</button></td></tr>
                <tr><td><b>EKS cluster overview</b><div className="dr-sysmeta">dashboard · Dynatrace</div></td><td><St s="unk" label="Cannot read" /></td><td className="small">403: the read-only token has no access to this dashboard.</td></tr>
              </tbody></table></div>
              <div className="alert warn"><b>Datadog dashboards were last read 48 min ago</b> (rate limited). Their status is shown faded and is never shown as green.</div>
            </>
          )}
          <Rules label="Read-only">Flowark runs log searches and reads dashboard panels with the read-only access set in Settings → Connectors. It never changes a dashboard or an alert, never sets thresholds of its own and never sends test traffic.</Rules>
        </>
      )}

      {view !== 'empty' && tab === 'coverage' && (
        <>
          <p className="lead">Gaps Flowark noticed while checking: things that would make problems visible sooner. They are suggestions for your teams; a suggestion goes away by itself once the dashboard, alert, link or success message exists.</p>
          <div className="card" style={{ padding: 0 }}>
            {SUGG.map((s) => (
              <div className="sugg" key={s.title}>
                <span className={`sev ${s.sev}`}>{{ h: 'High', m: 'Medium', l: 'Low' }[s.sev]}</span>
                <div><div className="t">{s.title}</div><p>{s.text}</p></div>
                <div className="acts">{s.act && <button className="small" onClick={() => (s.drawer ? setDrawer(true) : toast(s.toast ?? ''))}>{s.act}</button>}</div>
              </div>))}
          </div>
          <div className="card">
            <h2>Coverage by system</h2>
            <p className="muted small">What each kind of system usually has. A shared dashboard counts when it covers the system (for example through a service variable).</p>
            <div className="table-scroll"><table className="cov">
              <thead><tr><th>System</th><th>Logs</th><th>Success message</th><th>Health dashboard</th><th>Message flow</th><th>SLO / SLA</th><th>Alerts</th><th>Status link</th></tr></thead>
              <tbody>{COV.map(([n, ...c]) => <tr key={n}><td><b>{n}</b></td>{c.map((x, i) => <td key={i}>{x}</td>)}</tr>)}</tbody>
            </table></div>
          </div>
        </>
      )}

      {drawer && (
        <>
          <div className="drawer-backdrop" onClick={() => setDrawer(false)} />
          <aside className="drawer stack" aria-label="One suggestion">
            <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0, fontSize: 16 }}>Kafka Order Events has no message-flow view</h2><button className="icon-btn" onClick={() => setDrawer(false)} title="Close">✕</button></div>
            <p className="muted small" style={{ margin: 0 }}>The topic order-events is in Place Order and Settle Payment. Today a stuck consumer is only noticed when orders go missing. Teams in this situation usually watch these signals; how and where to build them is up to your team.</p>
            <table><thead><tr><th>Signal (SLI)</th><th>Why it helps</th><th>Often used objective</th></tr></thead><tbody>
              <tr><td>Messages in per minute</td><td>Shows when producers stop.</td><td>not 0 for 10 min in business hours</td></tr>
              <tr><td>Consumer lag per group</td><td>Shows a slow or stopped consumer before orders are late.</td><td>under 1,000 messages</td></tr>
              <tr><td>Messages out per group</td><td>Confirms each consumer keeps up.</td><td>close to messages in</td></tr>
              <tr><td>Dead-letter messages</td><td>Messages nobody could process.</td><td>0</td></tr>
            </tbody></table>
            <p className="small muted" style={{ margin: 0 }}>When a dashboard with these signals is linked to Kafka Order Events (or a shared Kafka dashboard covers the topic), this suggestion goes away and Flow Pulse starts reading it.</p>
            <div className="row"><span style={{ flex: 1 }} /><button onClick={() => setDrawer(false)}>Close</button></div>
          </aside>
        </>
      )}
    </div>
  );
}
