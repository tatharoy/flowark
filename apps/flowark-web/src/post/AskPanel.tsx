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

type Id = 'failed' | 'created' | 'region';
interface Row { name: string; meta: string; f: Finding }
interface Scenario {
  id: Id; workflow?: string; identifier?: string; chips: string[];
  headline: string; tone: 'err' | 'ok' | 'warn'; counts: Array<['err' | 'warn' | 'ok' | 'unk', string]>; took: string;
  body: string; cause?: Array<[string, string]>; usage: string; rows: Row[]; followups: string[];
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
    usage: 'AI: 18,240 tokens in · 1,180 out · $0.11',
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
    id: 'region', chips: ['Production', 'region us-east-1', 'last 1 h', 'all workflows', 'no identifier'],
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
};

const EXAMPLES: Array<[string, string]> = [
  ['What happened to payment PAY-20261109-4829?', 'failed'], ['Was order ORD-88213 created in every system?', 'created'],
  ['Is something wrong in us-east-1?', 'region'], ['Payment PAY-20261109-4829 is stuck in pending, why?', 'failed'],
  ['Are settlements slow right now?', 'clarify'], ['Did anything fail in Create Payment in the last hour?', 'region'],
];

function decide(q: string): Id | 'clarify' | 'unknown' {
  const t = q.toLowerCase();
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
  const { toast } = useDemo();
  const [text, setText] = useState('');
  const [phase, setPhase] = useState<'idle' | 'working' | 'answer' | 'clarify' | 'unknown'>('idle');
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
  const findings = sc ? Object.fromEntries(sc.rows.map((r) => [r.name, r.f])) : undefined;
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

      {sc && phase !== 'idle' && phase !== 'clarify' && phase !== 'unknown' && (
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
                  <span style={{ flex: 1 }} /><span className="usage" title="Reported by the AI model or your AI gateway">{sc.usage}</span>
                </div>
                <h2 style={{ marginTop: 8 }}>{sc.headline}</h2>
                <p>{sc.body}</p>
                {sc.cause && <dl className="cause">{sc.cause.map(([k, v]) => <><dt key={k}>{k}</dt><dd key={`${k}v`}>{v}</dd></>)}</dl>}
                <div className="followups">
                  {sc.id === 'failed' && <button onClick={() => setSummary(true)}>Incident summary</button>}
                  {sc.followups.map((f) => <button key={f} onClick={() => toast(`Asking: ${f}`)}>{f}</button>)}
                  {sc.id === 'failed' && <button onClick={() => toast('Flow Pulse is already watching Payments DB.')}>Watch with Flow Pulse</button>}
                </div>
              </div>
              {sc.id === 'region' && (
                <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
                  <table className="dr-res">
                    <thead><tr><th>System</th><th>Status</th></tr></thead>
                    <tbody>{sc.rows.map((r) => (
                      <tr key={r.name}><td className="keep"><b>{r.name}</b><div className="dr-sysmeta">{r.meta}</div></td>
                        <td className="stc"><St s={r.f.st} label={r.f.label} /> {r.f.conf && <span className={`conf ${r.f.conf}`}>{{ c: 'Confirmed', i: 'Inferred', u: 'Unknown' }[r.f.conf]}</span>}<div>{r.f.txt}</div>
                          <div className="srcs">{(r.f.src ?? []).map((s) => <span key={s}>{s}</span>)}</div></td></tr>))}</tbody>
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
            <label className="field">Title<input defaultValue="Payments failing: Payments DB overloaded by report export" /></label>
            <label className="field">Summary
              <textarea style={{ fontFamily: 'var(--font-body)', fontSize: 13, minHeight: 260 }} defaultValue={`Impact: since 13:57 UTC, 212 payments in Settle Payment failed with 503 (production, us-east-1). Nothing was written, so they can be retried.\n\nWhat failed: Payment API could not get a connection to Payments DB (HikariPool timeout after 30 s). Fraud Check and API Gateway are healthy.\n\nLikely cause (inferred): Payments DB runs at 97% CPU with 200 of 200 connections in use. The Nightly Settlement Report export started late at 13:55 and is the top query.\n\nEvidence: Splunk (212 errors in payment-api), Datadog APM (30 s spans), Payments DB dashboard (CPU, connections, top queries).\n\nNext: stop or move the report export, then retry failed payments.`} />
            </label>
            <div className="row"><button onClick={() => toast('Copied as Markdown.')}>Copy</button><button onClick={() => toast('Downloaded incident-summary.md.')}>Download</button><span style={{ flex: 1 }} /><button className="primary" onClick={() => setSummary(false)}>Done</button></div>
            <p className="small muted" style={{ margin: 0 }}>Flowark does not post it anywhere. Posting to Slack or ServiceNow would be a write, so it is a separate connector that is off by default.</p>
          </aside>
        </>
      )}
    </div>
  );
}
