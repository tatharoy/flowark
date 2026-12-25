import { useState } from 'react';
import { Link } from 'react-router-dom';
import type { EnvironmentDto, SystemDto } from '../../api/types';
import { ErrorAlert, Field } from '../../components/common';
import { CHECK_BADGE, WINDOWS, checkText, isProblem, type CheckRow } from './checks';

/**
 * Every system of the product with what the check found for it: the one list of the Attributes & Tools page. "Check all
 * systems" runs each system's own log search in the tools Flowark may read; a row opens the system below.
 */
export function SystemList({
  systems, environments, environmentId, onEnvironment, windowMinutes, onWindow, rows, running, reads, onCheckAll, onStop, selected, onSelect,
}: {
  systems: SystemDto[];
  environments: EnvironmentDto[];
  environmentId?: number;
  onEnvironment: (id: number) => void;
  windowMinutes: number;
  onWindow: (minutes: number) => void;
  rows: Record<number, CheckRow>;
  running: boolean;
  /** False for a Links-Only product: Flowark reads no tool, so nothing can be checked. */
  reads: boolean;
  onCheckAll: () => void;
  onStop: () => void;
  selected: number | 'common';
  onSelect: (id: number | 'common') => void;
}) {
  const [onlyProblems, setOnlyProblems] = useState(false);
  const started = Object.keys(rows).length > 0;
  const done = Object.values(rows).filter((r) => r.state === 'done');
  const all = done.flatMap((r) => r.result?.checks ?? []);
  const tally = (s: string) => all.filter((c) => c.status === s).length;
  const shown = onlyProblems ? systems.filter((s) => isProblem(rows[s.id])) : systems;

  return (
    <div className="card stack" data-testid="system-list">
      <div className="grid">
        <Field label="Environment">
          <select aria-label="Environment" value={environmentId ?? ''} onChange={(e) => onEnvironment(Number(e.target.value))}>
            {environments.map((e) => <option key={e.id} value={e.id}>{e.label || e.name}</option>)}
          </select>
        </Field>
        {reads && (
          <Field label="Look back">
            <select aria-label="Look back" value={windowMinutes} onChange={(e) => onWindow(Number(e.target.value))}>
              {WINDOWS.map(([m, label]) => <option key={m} value={m}>{label}</option>)}
            </select>
          </Field>
        )}
      </div>
      {reads ? (
        <div className="row">
          <button className="primary" onClick={onCheckAll} disabled={running || !environmentId || systems.length === 0}>
            {running ? 'Checking…' : started ? 'Check again' : `Check all ${systems.length} systems`}
          </button>
          {running && <button onClick={onStop}>Stop</button>}
          {started ? (
            <span className="small muted" role="status" data-testid="check-summary">
              {done.length} of {systems.length} systems checked: {tally('found')} found, {tally('none')} nothing found, {tally('failed')} failed,{' '}
              {tally('not_checked')} not checked
            </span>
          ) : (
            <span className="small muted">
              Flowark runs each system&apos;s search in your log tool (Dynatrace, Datadog, Splunk), read-only, and shows where nothing comes back.
            </span>
          )}
          <span style={{ flex: 1 }} />
          {started && (
            <label className="inline-check small">
              <input type="checkbox" checked={onlyProblems} onChange={(e) => setOnlyProblems(e.target.checked)} /> Only problems
            </label>
          )}
        </div>
      ) : (
        <div className="alert" role="note">
          This product is in Links-Only mode, so Flowark reads no tool and cannot check the attributes for you. Switch it to AI Assisted in{' '}
          <Link to="/setup">Setup</Link>, step 3, or paste a sample log for a system below.
        </div>
      )}
      {/* a long list scrolls inside its card, so the open system stays in view below it */}
      <div className="table-scroll" style={{ maxHeight: 300, overflowY: 'auto' }}>
        <table>
          <thead style={{ position: 'sticky', top: 0, background: 'var(--surface)' }}><tr><th>System</th><th>{reads ? 'Does Flowark find its logs?' : 'Type'}</th><th /></tr></thead>
          <tbody>
            <tr className={selected === 'common' ? 'selected' : ''} data-testid="row-common" onClick={() => onSelect('common')} style={{ cursor: 'pointer' }}>
              <td style={{ fontWeight: 600 }}>Common to every system</td>
              <td className="muted small">Values set on the product, its environments, platforms and tools</td>
              <td style={{ textAlign: 'right' }}><button className="small" onClick={(e) => { e.stopPropagation(); onSelect('common'); }}>Open</button></td>
            </tr>
            {shown.map((s) => {
              const row = rows[s.id];
              const checks = row?.result?.checks ?? [];
              const problem = isProblem(row);
              return (
                <tr key={s.id} className={selected === s.id ? 'selected' : ''} data-testid={`row-${s.name}`} onClick={() => onSelect(s.id)} style={{ cursor: 'pointer' }}>
                  <td style={{ fontWeight: 600 }}>{s.name}{reads && <div className="small muted" style={{ fontWeight: 400 }}>{s.type}</div>}</td>
                  <td>
                    {!reads && <span className="muted small">{s.type}</span>}
                    {reads && !row && <span className="muted small">Not checked yet</span>}
                    {row?.state === 'waiting' && <span className="muted small">Waiting…</span>}
                    {row?.state === 'checking' && <span className="muted small">Checking…</span>}
                    {row?.state === 'error' && <ErrorAlert error={row.error} />}
                    {row?.state === 'done' && checks.length === 0 && <span className="muted small">{row.result?.message}</span>}
                    {row?.state === 'done' && checks.map((c) => (
                      <span key={c.toolId} style={{ display: 'inline-block', marginRight: 12 }} title={c.message}>
                        <span className={`badge ${CHECK_BADGE[c.status]}`}>{checkText(c)}</span> {c.toolName}
                      </span>
                    ))}
                  </td>
                  <td style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>
                    <button className={problem ? 'small primary' : 'small'} onClick={(e) => { e.stopPropagation(); onSelect(s.id); }}>{problem ? 'Fix' : 'Open'}</button>
                  </td>
                </tr>
              );
            })}
            {shown.length === 0 && <tr><td colSpan={3} className="empty">{onlyProblems ? 'No system has a problem.' : 'This product has no systems yet.'}</td></tr>}
          </tbody>
        </table>
      </div>
    </div>
  );
}
