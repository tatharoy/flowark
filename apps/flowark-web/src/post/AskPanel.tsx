/**
 * Post-MVP mock: ask Investigate in plain words. The answers are canned demo data (no AI or backend exists yet); the
 * topology, links and per-system table below the answer are the real Investigate results of the MVP app.
 */
import { useEffect, useRef, useState } from 'react';
import { useEnvironments, useInvestigate, useWorkflows } from '../api/hooks';
import type { InvestigationRequest } from '../api/types';
import { useProduct } from '../product';
import { InvestigationResults, type Finding, type RequestView } from '../pages/investigate/InvestigationResults';
import { NotAllowed, Rules, St, canAdminProduct, useDemo } from './demo';

type Id = 'failed' | 'created' | 'region' | 'lag';
interface Row { name: string; meta: string; f: Finding }
interface Scenario {
  id: Id; workflow?: string; identifier?: string; chips: string[];
  headline: string; tone: 'err' | 'ok' | 'warn'; counts: Array<['err' | 'warn' | 'ok' | 'unk', string]>; took: string;
  body: string; cause?: Array<[string, string]>; usage: string; usageBy?: Array<[string, string]>; run?: string; rows: Row[]; followups: string[];
  /** No single identifier: the answer is the status table only, not the real per-system results. */
  table?: boolean;
  incident?: { title: string; text: string };
}

/** A dashboard finding: the panel, its value, the baseline and where the verdict comes from. */
function DashFinding({ panel, tool, value, baseline, verdict, points }: { panel: string; tool: string; value: string; baseline: string; verdict: string; points: number[] }) {
  const max = Math.max(...points);
  const d = points.map((p, i) => `${(i / (points.length - 1)) * 120},${28 - (p / max) * 26}`).join(' ');
  return (
    <div className="dashfind" data-testid="dashboard-finding">
      <svg width="120" height="30" viewBox="0 0 120 30" aria-hidden="true"><polyline points={d} fill="none" stroke="var(--warning)" strokeWidth="2" /></svg>
      <div><b>{panel}</b> <span className="muted">({tool} panel)</span>
        <div className="small">{value}</div>
        <div className="small muted">Compared with: {baseline}</div>
        <div className="small"><b>Verdict:</b> {verdict}</div></div>
    </div>
  );
}

/** An external system: only our side is read; the owner is named. */
function ContactBlock({ team, who, channel, docs, sla, status, from }: { team: string; who: string; channel: string; docs: string; sla: string; status?: string; from: string }) {
  return (
    <div className="contact" data-testid="contact-block">
      <b>Handed over to {team}</b>
      <dl className="kv"><dt>Point of contact</dt><dd>{who}</dd><dt>Escalate</dt><dd>{channel}</dd><dt>Docs</dt><dd>{docs}</dd><dt>SLA</dt><dd>{sla}</dd>{status && <><dt>Status page</dt><dd>{status}</dd></>}</dl>
      <div className="small muted">Seen from {from}. Flowark stops at that call: it does not read this system's own logs, traces or dashboards.</div>
    </div>
  );
}

const SCENARIOS: Record<Id, Scenario> = {
  failed: {
    id: 'failed', workflow: 'Settle Payment', identifier: 'PAY-20261109-4829', chips: ['Production', 'last 1 h', 'Settle Payment', 'payment id', 'PAY-20261109-4829'],
    headline: 'The payment was not saved: Payments DB is overloaded and Payment API could not get a connection.', tone: 'err',
    counts: [['err', '2 with problems'], ['ok', '2 OK'], ['unk', '2 not reached']], took: 'checked 14:31 in 9 s',
    body: 'Payment API received the payment at 14:02:09, Fraud Check approved it, and then the write to Payments DB waited 30 s for a free connection and failed. Since 13:57 the database runs at 97% CPU with all 200 connections in use. The heaviest query is the Nightly Settlement Report export, which started late at 13:55 and is still running.',
    cause: [['Stopped at', 'Payment API → Payments DB (write payments)'], ['Error', 'HikariPool-1 - Connection is not available, request timed out after 30000ms'],
      ['Likely cause', 'Database server overloaded by the report export (inferred from the Payments DB dashboard: CPU, connections, top queries)'],
      ['Impact', '212 payments failed since 13:57, the caller got 503. The payment was never written, so it can be retried safely.']],
    usage: 'AI: 18,240 tokens in · 1,180 out · $0.11', run: 'fwk-7c1e',
    usageBy: [['Orchestrator (sonnet)', '8,730 in · 800 out'], ['Log agents ×4 (haiku)', '7,340 in · 270 out'], ['Health agent (haiku)', '2,170 in · 110 out'], ['Cost from', 'your AI gateway']],
    incident: { title: 'Payments failing: Payments DB overloaded by report export', text: 'Impact: since 13:57 UTC, 212 payments in Settle Payment failed with 503 (production, us-east-1). Nothing was written, so they can be retried.\n\nWhat failed: Payment API could not get a connection to Payments DB (HikariPool timeout after 30 s). Fraud Check and API Gateway are healthy.\n\nLikely cause (inferred): Payments DB runs at 97% CPU with 200 of 200 connections in use. The Nightly Settlement Report export started late at 13:55 and is the top query.\n\nEvidence: Splunk (212 errors in payment-api), Datadog APM (30 s spans), Payments DB dashboard (CPU, connections, top queries).\n\nNext: stop or move the report export, then retry failed payments.' },
    followups: ['Which other payments failed?', 'Is the report still running?'],
    rows: [
      { name: 'API Gateway', meta: '', f: { st: 'warn', label: 'Affected', txt: 'Returned 503 to the client at 14:02:39. The error came from Payment API.', src: ['Datadog logs'], conf: 'c' } },
      { name: 'Payment API', meta: '', f: { st: 'err', label: 'Failed', txt: 'Could not get a database connection to write the payment; gave up after 30 s.', src: ['Splunk · 212 errors since 13:57', 'Datadog APM · 30 s span'], conf: 'c',
        ev: '14:02:39.118 payment-api ERROR corr=PAY-20261109-4829\nHikariPool-1 - Connection is not available, request timed out after 30000ms\n  at com.acme.payment.PaymentRepository.save(PaymentRepository.java:57)' } },
      { name: 'Fraud Check Lambda', meta: '', f: { st: 'ok', txt: 'Approved, risk 0.12, 240 ms.', src: ['CloudWatch'], conf: 'c' } },
      { name: 'Payments DB', meta: '', f: { st: 'err', label: 'Overloaded', txt: 'CPU 97%, 200 of 200 connections in use since 13:57. Top query: the Nightly Settlement Report export (since 13:55).', src: ['Payments DB dashboard', 'Datadog APM'], conf: 'i',
        ev: 'top queries, last 15 min (Datadog DBM)\n1. SELECT … FROM payments p JOIN ledger l … (report export)   92% of load\n2. INSERT INTO payments …                                       3%' } },
      { name: 'Kafka Order Events', meta: '', f: { st: 'unk', label: 'Not reached', txt: 'No order event for this payment. Expected: the payment was never written.', src: ['Kibana'], conf: 'u' } },
      { name: 'Notification Service', meta: '', f: { st: 'unk', label: 'Not reached', txt: 'Not reached for this payment.', conf: 'u' } },
    ],
  },
  created: {
    id: 'created', workflow: 'Place Order', identifier: 'ORD-88213', chips: ['Production', 'last 24 h', 'Place Order', 'order id', 'ORD-88213'],
    headline: 'Yes. ORD-88213 was created and reached the warehouse.', tone: 'ok', counts: [['ok', 'Created everywhere']], took: '4 systems · checked in 6 s',
    body: 'Order API accepted it at 09:14:02, Orders DB has the row (status CONFIRMED), the order event was published to Kafka and Warehouse Consumer picked it up 1.2 s later.',
    usage: 'AI: 9,410 tokens in · 520 out · $0.05', followups: ['Which systems did it touch?'],
    rows: [
      { name: 'Order API', meta: '', f: { st: 'ok', label: 'Created', txt: 'Accepted POST /orders → 201 at 09:14:02.', src: ['Splunk'], conf: 'c' } },
      { name: 'Orders DB', meta: '', f: { st: 'ok', label: 'Row found', txt: 'Row in orders, status CONFIRMED, written 09:14:02.', src: ['Datadog APM · db span'], conf: 'c' } },
      { name: 'Kafka Order Events', meta: '', f: { st: 'ok', label: 'Published', txt: 'Event order.created on order-events, partition 4.', src: ['Kibana'], conf: 'c' } },
      { name: 'Warehouse Consumer', meta: '', f: { st: 'ok', label: 'Consumed', txt: 'Picked up 1.2 s later, pick list created.', src: ['Internal Log Portal'], conf: 'c' } },
    ],
  },
  region: {
    id: 'region', table: true, chips: ['Production', 'region us-east-1', 'last 1 h', 'all workflows', 'no identifier'],
    headline: 'AWS Lambda is degraded in us-east-1. Fraud Check Lambda is slow; everything else is fine.', tone: 'warn', counts: [['warn', '1 degraded'], ['ok', '8 OK']], took: '9 systems in us-east-1 · 2 external',
    body: 'The AWS Health dashboard reports "Increased invocation latency, AWS Lambda, US-EAST-1" since 13:40. Fraud Check Lambda p95 went from 240 ms to 2.1 s and 3% of calls time out, so Create Payment and Settle Payment are slower but still succeed. Stripe API and the other external services report no incident.',
    usage: 'AI: 26,900 tokens in · 1,640 out · $0.16', followups: ['Which workflows are slower?'],
    rows: [
      { name: 'Fraud Check Lambda', meta: 'application · AWS Lambda · us-east-1', f: { st: 'warn', label: 'Degraded', txt: 'p95 2.1 s (normally 240 ms), 3% timeouts since 13:40. Matches the AWS Lambda incident.', src: ['CloudWatch metrics', 'AWS Health dashboard'], conf: 'c' } },
      { name: 'AWS (provider)', meta: 'cloud · us-east-1', f: { st: 'warn', label: 'Incident', txt: '"Increased invocation latency, AWS Lambda, US-EAST-1", open since 13:40.', src: ['AWS Health dashboard'], conf: 'c' } },
      { name: 'Stripe API', meta: 'external SaaS', f: { st: 'ok', txt: 'Status page: all systems operational.', src: ['Status page'], conf: 'c' } },
      { name: 'Payment API', meta: 'application · AWS EKS cluster', f: { st: 'ok', txt: 'Slower (p95 +1.8 s, waits on Fraud Check), no errors.', src: ['Datadog APM'], conf: 'c' } },
      { name: 'Payments DB', meta: 'database · AWS data services', f: { st: 'ok', txt: 'CPU 22%, connections 31%.', src: ['Datadog'], conf: 'c' } },
    ],
  },
  lag: {
    id: 'lag', table: true, workflow: 'Place Order', chips: ['Production', 'last 1 h', 'Place Order', 'no identifier'],
    headline: 'Orders are slow because Warehouse Consumer fell behind: lag on orders.created was high from 13:00 to 13:20.', tone: 'warn',
    counts: [['warn', '2 affected'], ['err', '1 failed (external)'], ['ok', '1 OK'], ['unk', '1 not checked']], took: 'checked 13:41, stopped at the 30 s limit',
    body: "The Kafka lag dashboard (Grafana) shows consumer lag on orders.created at 48,200 messages, above the panel's own threshold of 10,000, so Warehouse Consumer processed orders up to 20 minutes late. Order API itself is healthy. Separately, Order API's calls to Customer API (Customer 360) answered 503; that system belongs to another team, so Flowark stops at our side of the call.",
    cause: [['Where it slowed', 'Kafka Order Events → Warehouse Consumer (topic orders.created)'], ['Likely cause', "Warehouse Consumer behind on orders.created (inferred from the lag panel, not from the consumer's logs)"],
      ['Handed over to', "Customer 360 team (#cust-360-oncall): Order API's call to Customer API failed with 503 after 30 s"]],
    usage: 'AI: 23,870 tokens in · 1,420 out · $0.09 (price list)', run: 'fwk-7c2b',
    usageBy: [['Orchestrator (sonnet)', '11,020 in · 920 out'], ['Log agent (haiku)', '6,310 in · 190 out'], ['Health agent (haiku)', '6,540 in · 310 out'], ['Cost from', 'price list (the gateway sent none)']],
    incident: { title: 'Orders delayed: Warehouse Consumer lag on orders.created', text: "Impact: between 13:00 and 13:20 UTC orders reached the warehouse up to 20 minutes late (production).\n\nWhat we saw: consumer lag on orders.created peaked at 48,200 messages, above the Kafka lag panel's threshold (10,000). Yesterday at this hour it was 1,100.\n\nLikely cause (inferred): Warehouse Consumer fell behind. Its own logs were not read.\n\nHanded over to: Customer 360 team (#cust-360-oncall). Order API's calls to Customer API answered 503 after 30 s. Flowark did not look inside Customer API.\n\nNot checked: Notification Service (time limit)." },
    followups: ['Keep checking the rest', 'Is the lag back to normal?'],
    rows: [
      { name: 'Order API', meta: 'application · Kubernetes', f: { st: 'ok', txt: 'Accepting orders, p95 210 ms, no errors of its own.', src: ['Datadog APM'], conf: 'c' } },
      { name: 'Kafka Order Events', meta: 'messaging · Kafka', f: { st: 'warn', label: 'Affected', txt: 'Messages were published normally, but consumers on orders.created were behind from 13:00 to 13:20.', src: ['Kafka lag dashboard (Grafana)'], conf: 'c',
        extra: <DashFinding panel="Consumer lag by topic" tool="Grafana" value="orders.created: 48,200 messages at 13:12 (peak), back under 1,000 at 13:24" baseline="the panel's own threshold of 10,000 (red); yesterday at this hour: 1,100" verdict="high (Confirmed: above the threshold set on the panel)" points={[1, 2, 6, 18, 41, 48, 30, 9, 2, 1]} /> } },
      { name: 'Warehouse Consumer', meta: 'application · Kubernetes', f: { st: 'warn', label: 'Affected', txt: 'Processed orders up to 20 minutes late while the lag lasted. Likely cause: consumers behind on orders.created.', src: ['Kafka lag dashboard (Grafana)'], conf: 'i' } },
      { name: 'Customer API', meta: 'external · Customer 360 team', f: { st: 'err', label: 'Failed', txt: "Order API's call to Customer API answered 503 after 30 s (14 calls since 13:05).", src: ['Order API logs (Splunk)', 'Order API client span (Datadog APM)'], conf: 'c',
        extra: <ContactBlock team="the Customer 360 team" who="Dana Whitfield · dana.whitfield@acme.com" channel="#cust-360-oncall" docs="wiki.acme.internal/customer-360" sla="99.9% · response within 15 min" status="status.customer360.acme.internal" from="Order API" /> } },
      { name: 'Notification Service', meta: 'application · Kubernetes', f: { st: 'unk', label: 'Not checked', txt: 'The 30 s time limit was reached before this system was read. Its links are below.', conf: 'u' } },
    ],
  },
};

const EXAMPLES: Array<[string, string]> = [
  ['What happened to payment PAY-20261109-4829?', 'failed'], ['Was order ORD-88213 created in every system?', 'created'],
  ['Is something wrong in us-east-1?', 'region'], ['Payment PAY-20261109-4829 is stuck in pending, why?', 'failed'],
  ['Why is order processing slow?', 'lag'], ['Are settlements slow right now?', 'clarify'], ['Did anything fail in Create Payment in the last hour?', 'region'],
];

function decide(q: string): Id | 'clarify' | 'unknown' {
  const t = q.toLowerCase();
  if (/order processing|lag|kafka|warehouse/.test(t)) return 'lag';
  if (/slow|degrad|settlements/.test(t) && !/pay-\d/.test(t)) return 'clarify';
  if (/ord-\d|created|order/.test(t)) return 'created';
  if (/region|us-east|eu-west|outage|aws|cloud|anything fail|wrong in/.test(t)) return 'region';
  if (/pay-\d|payment|stuck|happened|why|failed|wrong/.test(t)) return 'failed';
  return 'unknown';
}

const Chips = ({ chips }: { chips: string[] }) => (
  <div className="dr-sum">
    <span className="understood">Flowark understood:</span>
    {chips.map((c, i) => <span key={c} className={i === chips.length - 1 && /\d/.test(c) ? 'mono' : 'badge'}>{c}</span>)}
  </div>
);

export function AskPanel() {
  const { productId, product } = useProduct();
  const { role } = useDemo();
  const envs = useEnvironments(productId);
  const workflows = useWorkflows(productId);
  const investigate = useInvestigate(productId);
  const { toast, ai } = useDemo();
  const [text, setText] = useState('');
  const [phase, setPhase] = useState<'idle' | 'working' | 'answer' | 'clarify' | 'unknown' | 'fallback'>('idle');
  const [sc, setSc] = useState<Scenario | null>(null);
  const [shown, setShown] = useState(0);
  const [summary, setSummary] = useState(false);
  const [errorsOnly, setErrorsOnly] = useState(false);
  const timer = useRef<number>();
  useEffect(() => () => window.clearInterval(timer.current), []);

  const envId = Number(product.defaultEnvironmentId || envs.data?.[0]?.id || 0);
  const envName = envs.data?.find((e) => e.id === envId)?.name;

  const reveal = (s: Scenario) => {
    setShown(0);
    window.clearInterval(timer.current);
    timer.current = window.setInterval(() => setShown((n) => {
      if (n + 1 >= s.rows.length) { window.clearInterval(timer.current); setPhase('answer'); return s.rows.length; }
      return n + 1;
    }), 550);
  };

  const run = (opts: { errors?: boolean } = {}) => {
    const wf = workflows.data?.content.find((w) => w.name === sc?.workflow);
    if (!sc || !wf || !envId) return;
    const to = new Date();
    const body: InvestigationRequest = {
      environmentId: envId, workflowId: wf.id, identifier: sc.identifier, identifierRole: 'object_id',
      ...(opts.errors ?? errorsOnly ? { errorsOnly: true } : {}),
      timeFrom: new Date(to.getTime() - 60 * 60_000).toISOString(), timeTo: to.toISOString(),
    };
    investigate.mutate(body);
  };

  const ask = (q: string, forced?: string) => {
    setText(q);
    setSummary(false);
    investigate.reset();
    const d = (forced as Id | 'clarify' | 'unknown') ?? decide(q);
    if (ai === 'down') {  // the agents are unavailable: show the MVP link results and say so
      const s = d === 'clarify' || d === 'unknown' ? null : SCENARIOS[d];
      setSc(s); setPhase('fallback');
      const wf = workflows.data?.content.find((w) => w.name === s?.workflow);
      if (s && wf && s.identifier && envId) { const to = new Date(); investigate.mutate({ environmentId: envId, workflowId: wf.id, identifier: s.identifier, identifierRole: 'object_id', timeFrom: new Date(to.getTime() - 60 * 60_000).toISOString(), timeTo: to.toISOString() }); }
      return;
    }
    if (d === 'clarify' || d === 'unknown') { setSc(null); setPhase(d); return; }
    const s = SCENARIOS[d];
    setSc(s);
    setPhase('working');
    reveal(s);
    const wf = workflows.data?.content.find((w) => w.name === s.workflow);
    if (wf && envId) {
      const to = new Date();
      investigate.mutate({ environmentId: envId, workflowId: wf.id, identifier: s.identifier, identifierRole: 'object_id', timeFrom: new Date(to.getTime() - 60 * 60_000).toISOString(), timeTo: to.toISOString() });
    }
  };

  const view: RequestView | null = sc?.workflow && sc.identifier
    ? { identifier: sc.identifier, role: 'object_id', workflowId: workflows.data?.content.find((w) => w.name === sc.workflow)?.id, environmentId: envId, environmentName: envName, minutes: 60 } : null;
  const findings = sc && phase !== 'fallback' ? Object.fromEntries(sc.rows.map((r) => [r.name, r.f])) : undefined;
  const mayCheck = canAdminProduct(role) || role === 'product_investigator';

  return (
    <div>
      <div className="card stack">
        <p className="muted small" style={{ margin: 0 }}>
          Ask in your own words, or paste an identifier. Flowark finds the workflow and the systems, reads them with read-only access and tells you what it found. The tool links are still there.
        </p>
        <form className="askbox" onSubmit={(e) => { e.preventDefault(); if (text.trim()) ask(text); }}>
          <input aria-label="Ask Flowark" value={text} onChange={(e) => setText(e.target.value)} placeholder="e.g. What happened to payment PAY-20261109-4829?" />
          <button className="primary" type="submit" disabled={phase === 'working' || !mayCheck}>{phase === 'working' ? 'Investigating…' : 'Investigate'}</button>
        </form>
        <div className="defaults">
          Unless you say otherwise: <span className="badge">{envName ?? 'production'}</span><span className="badge">region: platform default</span><span className="badge">last 1 hr</span>
          <span style={{ flex: 1 }} /><span className="muted">or use the fields below</span>
        </div>
      </div>

      {phase === 'idle' && (
        <div className="card">
          <h2>Try one of these</h2>
          <div className="suggest">{EXAMPLES.map(([q, d]) => <button key={q} onClick={() => ask(q, d)} disabled={!mayCheck}>{q}</button>)}</div>
          <p className="small muted" style={{ margin: '10px 0 0' }}>
            Ask about one identifier (what happened to it, was it created, where did it stop), a workflow or a system (is it healthy, what failed), or a region or cloud (is there an outage).
          </p>
          <Rules label="Read-only">Flowark only queries your tools with the read-only access set per tool in Settings → Connectors. It never writes, restarts or acknowledges anything.</Rules>
        </div>
      )}
      {!mayCheck && <NotAllowed title="You have no role in this product">None of your groups has a role in this product. Ask a Flowark Admin to map one of your groups, for example as Product Investigator.</NotAllowed>}

      {phase === 'clarify' && (
        <div className="alert" style={{ background: 'var(--accent-light)', color: 'var(--fg)' }}>
          <b>Which workflow do you mean?</b> Two workflows settle payments.
          <div className="followups">
            <button className="primary" onClick={() => ask('Are settlements slow right now? (Settle Payment)', 'region')}>Settle Payment</button>
            <button onClick={() => ask('Are settlements slow right now? (Nightly Settlement Report)', 'region')}>Nightly Settlement Report</button>
            <button onClick={() => ask('Are settlements slow right now? (both)', 'region')}>Both</button>
          </div>
        </div>
      )}
      {phase === 'unknown' && (
        <div className="alert warn"><b>I could not find a workflow, system or identifier in "{text}".</b> Name what is broken, or pick from the examples. <button className="small" onClick={() => setPhase('idle')}>See examples</button></div>
      )}

      {phase === 'fallback' && (
        <>
          <div className="alert err" data-testid="ai-fallback"><b>AI query failed, check directly.</b> Flowark could not check the systems automatically; use the links below. Nothing is shown as failed or OK that was not checked.
            <div className="small" style={{ marginTop: 4 }}>Run fwk-7c30 · written to the logs · no tokens used</div></div>
          {sc?.identifier && <Chips chips={sc.chips} />}
          {investigate.isPending && <div className="empty">Loading the systems and links…</div>}
          {investigate.data && view && (
            <InvestigationResults productId={productId} result={investigate.data} request={view} errorsOnly={errorsOnly}
              onErrorsOnly={(v) => { setErrorsOnly(v); run({ errors: v }); }} onShowUndeployed={() => undefined} onPickWorkflow={() => undefined} />
          )}
          {!view && <div className="card"><p className="small muted" style={{ margin: 0 }}>This question has no identifier, so there are no links to build yet. Use <b>Or use the fields</b> below: choose the workflow and the environment.</p></div>}
        </>
      )}

      {sc && phase !== 'idle' && phase !== 'clarify' && phase !== 'unknown' && phase !== 'fallback' && (
        <>
          <Chips chips={sc.chips} />
          {phase === 'working' ? (
            <div className="card">
              <div className="row" style={{ justifyContent: 'space-between' }}><strong>Checking {sc.rows.length} systems</strong><St s="run" label={`Working · ${shown + 1}/${sc.rows.length}`} /></div>
              <div style={{ marginTop: 8 }}>
                {sc.rows.map((r, i) => (
                  <div key={r.name} className="row" style={{ padding: '6px 0', borderBottom: '1px solid var(--border)', opacity: i <= shown ? 1 : 0.4 }}>
                    <strong style={{ width: 180 }}>{r.name}</strong>
                    {i < shown ? <><St s={r.f.st} label={r.f.label} /><span className="small muted">{r.f.txt}</span></> : i === shown ? <St s="run" /> : <span className="small muted">waiting</span>}
                  </div>
                ))}
              </div>
            </div>
          ) : (
            <>
              <div className={`answer${sc.tone === 'ok' ? ' ok' : sc.tone === 'warn' ? ' warn' : ''}`}>
                <div className="meta">
                  {sc.counts.map(([s, l]) => <St key={l} s={s} label={l} />)}<span>· {sc.took}</span>
                  <span style={{ flex: 1 }} /><span className="usage" title={`Reported by the AI model or your AI gateway${sc.run ? ` · run ${sc.run}` : ''}`}>{sc.usage}</span>
                </div>
                {sc.usageBy && (
                  <details className="usage-detail"><summary className="small">What the AI used{sc.run && <span className="mono"> · run {sc.run}</span>}</summary>
                    <dl className="kv">{sc.usageBy.map(([k, v]) => <><dt key={k}>{k}</dt><dd key={`${k}v`}>{v}</dd></>)}</dl>
                    <div className="small muted">Every step of this run is in the application logs under this run id (at the level set in Settings → AI model).</div></details>
                )}
                <h2 style={{ marginTop: 8 }}>{sc.headline}</h2>
                <p>{sc.body}</p>
                {sc.cause && <dl className="cause">{sc.cause.map(([k, v]) => <><dt key={k}>{k}</dt><dd key={`${k}v`}>{v}</dd></>)}</dl>}
                <div className="followups">
                  {sc.incident && <button onClick={() => setSummary(true)}>Incident summary</button>}
                  {sc.followups.map((f) => <button key={f} onClick={() => toast(f === 'Keep checking the rest' ? 'Checking Notification Service… (the 30 s limit applies to this next step only)' : `Asking: ${f}`)}>{f}</button>)}
                  {sc.id === 'failed' && <button onClick={() => toast('Flow Pulse is already watching Payments DB.')}>Watch with Flow Pulse</button>}
                </div>
              </div>
              {sc.table && (
                <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
                  <table className="dr-res">
                    <thead><tr><th>System</th><th>Status</th></tr></thead>
                    <tbody>{sc.rows.map((r) => (
                      <tr key={r.name}><td className="keep"><b>{r.name}</b><div className="dr-sysmeta">{r.meta}</div></td>
                        <td className="stc"><St s={r.f.st} label={r.f.label} /> {r.f.conf && <span className={`conf ${r.f.conf}`}>{{ c: 'Confirmed', i: 'Inferred', u: 'Unknown' }[r.f.conf]}</span>}<div>{r.f.txt}</div>
                          <div className="srcs">{(r.f.src ?? []).map((s) => <span key={s}>{s}</span>)}</div>{r.f.extra}</td></tr>))}</tbody>
                  </table>
                </div>
              )}
              {investigate.isPending && <div className="empty">Loading the systems and links…</div>}
              {investigate.data && view && (
                <InvestigationResults productId={productId} result={investigate.data} request={view} findings={findings} errorsOnly={errorsOnly}
                  onErrorsOnly={(v) => { setErrorsOnly(v); run({ errors: v }); }} onShowUndeployed={() => undefined} onPickWorkflow={() => undefined} />
              )}
            </>
          )}
        </>
      )}

      {summary && (
        <>
          <div className="drawer-backdrop" onClick={() => setSummary(false)} />
          <aside className="drawer stack" aria-label="Incident summary">
            <div className="row" style={{ justifyContent: 'space-between' }}><h2 style={{ margin: 0, fontSize: 16 }}>Incident summary</h2><button className="icon-btn" onClick={() => setSummary(false)} title="Close">✕</button></div>
            <p className="muted small" style={{ margin: 0 }}>Drafted from this investigation. Edit it, then copy it into your incident tool.</p>
            <label className="field">Title<input defaultValue={sc?.incident?.title} key={sc?.id} /></label>
            <label className="field">Summary
              <textarea style={{ fontFamily: 'var(--font-body)', fontSize: 13, minHeight: 260 }} defaultValue={sc?.incident?.text} key={sc?.id} />
            </label>
            <div className="row"><button onClick={() => toast('Copied as Markdown.')}>Copy</button><button onClick={() => toast('Downloaded incident-summary.md.')}>Download</button><span style={{ flex: 1 }} /><button className="primary" onClick={() => setSummary(false)}>Done</button></div>
            <p className="small muted" style={{ margin: 0 }}>Flowark does not post it anywhere. Posting to Slack or ServiceNow would be a write, so it is a separate connector that is off by default.</p>
          </aside>
        </>
      )}
    </div>
  );
}
