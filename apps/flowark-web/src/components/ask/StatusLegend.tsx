const STATUSES: Array<[string, string, string]> = [
  ['ok', 'OK', 'The system answered and no error was found in what Flowark read.'],
  ['err', 'Failed', 'An error was found: a failing log line, a failed span, a panel over its own threshold or an open problem.'],
  ['warn', 'Affected', 'The system itself shows no error, but another system it depends on failed.'],
  ['unk', 'Unknown', 'The system should have evidence (an application with logs) but none was found for this id and window.'],
  ['na', 'Not read', 'A database, broker or other system that does not log here. Attach a system dashboard to see its health.'],
  ['unk', 'Not reached / Not checked', 'An external system the caller never reached, or the time, reads or tool limit was hit before it was read.'],
];

const CONFIDENCE: Array<[string, string, string]> = [
  ['c', 'Confirmed', 'Explicit evidence: an error line, a success message or status code the workflow defines, a panel threshold or an open problem.'],
  ['i', 'Inferred', "Concluded from related evidence, for example lines were found and none had an error, or a value is above the same window yesterday."],
  ['u', 'Unknown', 'Not enough evidence to say.'],
];

/** What the status and confidence labels in an answer mean. Collapsed by default; it explains every label the rows can show. */
export function StatusLegend() {
  return (
    <details className="legend" data-testid="status-legend">
      <summary>What do the statuses and confidence labels mean?</summary>
      <div className="legend-grid">
        <div>
          <h3>Status</h3>
          <dl>{STATUSES.map(([cls, label, text]) => (
            <div key={label}><dt><span className={`st ${cls}`}><i />{label}</span></dt><dd>{text}</dd></div>
          ))}</dl>
        </div>
        <div>
          <h3>Confidence</h3>
          <dl>{CONFIDENCE.map(([cls, label, text]) => (
            <div key={label}><dt><span className={`conf ${cls}`}>{label}</span></dt><dd>{text}</dd></div>
          ))}</dl>
        </div>
      </div>
    </details>
  );
}
