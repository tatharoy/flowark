import { Link } from 'react-router-dom';
import type { AgentAnswer, AgentCheck, CheckKind } from '../../api/askTypes';
import type { InvestigationResult, SystemLink } from '../../api/types';
import { statusOf } from './askState';

const COLUMNS: Array<[CheckKind, string, string]> = [
  ['response_time', 'Response time (p95)', 'service'], ['errors', 'Error logs', 'log_search'], ['problems', 'Problems', 'problems'], ['dashboard', 'Dashboards', ''],
];

function Cell({ check, url }: { check?: AgentCheck; url?: string }) {
  if (!check) return <td className="none">—</td>;
  const value = check.value || statusOf(check.status).label;
  const read = check.status === 'ok' || check.status === 'failed' || check.status === 'affected';
  const note = check.note && <small>{check.note}</small>;
  if (!read) {
    // nothing attached is the one gap the person can fill themselves
    const attach = check.kind === 'dashboard' && check.status === 'not_applicable';
    return <td><span className="none">{value}</span>{note}{attach && <small><Link to="/systems">Attach one</Link></small>}</td>;
  }
  const tone = check.status === 'failed' ? 'bad' : check.status === 'affected' ? 'warn' : undefined;
  const href = check.url || url;
  return (
    <td>
      {href ? <a className={tone} href={href} target="_blank" rel="noreferrer">{value}</a> : <b className={`v ${tone ?? ''}`}>{value}</b>}
      {note}
    </td>
  );
}

/** The answer to a question that names several checks, one row per system and one column per check. */
export function ChecksTable({ answer, links }: { answer: AgentAnswer; links?: InvestigationResult }) {
  const rows = answer.systems;
  const shown = COLUMNS.filter(([kind]) => rows.some((r) => r.checks?.some((c) => c.kind === kind)));
  const linkOf = (systemId: number, kind: string) => (links?.links ?? []).find((l: SystemLink) => l.systemId === systemId && l.kind === kind)?.url;
  return (
    <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
      <table className="checks" data-testid="checks-table">
        <thead><tr><th>System</th><th>Status</th>{shown.map(([k, label]) => <th key={k}>{label}</th>)}</tr></thead>
        <tbody>
          {rows.map((r) => {
            const s = statusOf(r.status);
            return (
              <tr key={r.systemId}>
                <td><b>{r.systemName}</b></td>
                <td><span className={`st ${s.st}`}><i />{s.label}</span></td>
                {shown.map(([k, , link]) => <Cell key={k} check={r.checks?.find((c) => c.kind === k)} url={linkOf(r.systemId, link)} />)}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
