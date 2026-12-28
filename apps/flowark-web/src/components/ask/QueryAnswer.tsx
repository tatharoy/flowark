import { useState } from 'react';
import type { AgentFinding } from '../../api/askTypes';
import type { InvestigationResult } from '../../api/types';
import { QueryDrawer } from './QueryDrawer';

/**
 * The result of a prompt made from a query. Plain words and the usual link; no rows, and no status, since Flowark cannot know which
 * result is good. The query itself is one click away, to debug or fix it.
 */
export function QueryAnswer({ productId, rows, links, systems, environmentId }: {
  productId: number; rows: AgentFinding[]; links?: InvestigationResult; systems: string[]; environmentId?: number;
}) {
  const [open, setOpen] = useState<{ edit: boolean } | null>(null);
  const [saved, setSaved] = useState(false);
  const run = rows.find((r) => r.run)?.run;
  const linkOf = (systemId: number) => (links?.links ?? []).find((l) => l.systemId === systemId && (l.kind ?? 'log_search') === 'log_search' && l.url);
  return (
    <div data-testid="query-answer">
      {run?.error ? <div className="alert err" role="alert" style={{ marginTop: 0 }}><b>The saved query didn’t work.</b> {run.error} Nothing was concluded from it.</div> : (
        <div className="card" style={{ padding: 0, overflowX: 'auto' }}>
          <table className="dr-res">
            <thead><tr><th>System</th><th>Answer</th><th>Check it yourself</th></tr></thead>
            <tbody>
              {rows.map((r) => {
                const link = linkOf(r.systemId);
                return <tr key={r.systemId}><td><b>{r.systemName}</b></td><td>{r.summary}</td><td>{link ? <a href={link.url} target="_blank" rel="noreferrer">{link.toolName}</a> : '—'}</td></tr>;
              })}
            </tbody>
          </table>
        </div>
      )}
      {run && (
        <div className="row" style={{ marginTop: 10 }}>
          <button type="button" className="small" onClick={() => setOpen({ edit: false })}>Show query</button>
          {run.error && <button type="button" className="small" onClick={() => setOpen({ edit: true })}>Edit query</button>}
          {saved && <span className="small prompt-saved" role="status">Query saved. Press Ask to run it again.</span>}
        </div>
      )}
      {open && run && <QueryDrawer productId={productId} promptKey={run.promptKey} run={run} link={linkOf(rows[0].systemId)?.url} systems={systems} environmentId={environmentId} edit={open.edit} onClose={(done) => { setOpen(null); if (done) setSaved(true); }} />}
    </div>
  );
}
