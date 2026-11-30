import type { ConfigurationPlan } from '../api/types';

const BADGE: Record<string, string> = { create: 'ok', update: 'info', unchanged: '', delete: 'err' };

/** Shows the result of validating or applying a product definition: changes, errors and warnings. */
export function PlanViewer({ plan }: { plan: ConfigurationPlan }) {
  const counts = plan.changes.reduce<Record<string, number>>((acc, c) => ({ ...acc, [c.action]: (acc[c.action] ?? 0) + 1 }), {});
  return (
    <div className="stack" data-testid="plan">
      <div className="row">
        <span className={`badge ${plan.valid ? 'ok' : 'err'}`}>{plan.valid ? 'Valid' : 'Not valid'}</span>
        <span className="badge">{plan.mode}</span>
        {plan.dryRun && <span className="badge warn">dry run</span>}
        {plan.applied && <span className="badge ok">applied</span>}
        {Object.entries(counts).map(([action, n]) => (
          <span key={action} className={`badge ${BADGE[action]}`}>{n} {action}</span>
        ))}
      </div>
      {plan.errors.length > 0 && (
        <div className="alert err" role="alert">
          <strong>{plan.errors.length} problem{plan.errors.length > 1 ? 's' : ''}</strong>
          <ul>
            {plan.errors.map((e, i) => (
              <li key={i}>
                <span className="mono">{e.pointer || '/'}</span> — {e.message}
                {e.suggestion && <em> {e.suggestion}</em>}
              </li>
            ))}
          </ul>
        </div>
      )}
      {plan.warnings.length > 0 && (
        <div className="alert warn">
          <ul>{plan.warnings.map((w, i) => <li key={i}>{w}</li>)}</ul>
        </div>
      )}
      {plan.changes.length > 0 && (
        <table>
          <thead><tr><th>Action</th><th>Kind</th><th>Name</th></tr></thead>
          <tbody>
            {plan.changes.map((c, i) => (
              <tr key={i}>
                <td><span className={`badge ${BADGE[c.action]}`}>{c.action}</span></td>
                <td>{c.kind}</td>
                <td>{c.name}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  );
}
