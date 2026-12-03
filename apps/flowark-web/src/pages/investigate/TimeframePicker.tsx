import { DEFAULT_TIMEFRAME, TIME_RANGES, timeframeValue, type Timeframe } from './timeRanges';

const pad = (n: number) => String(n).padStart(2, '0');
const local = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;

/**
 * Time frame choice: the last 15 min to 7 days, yesterday, or a custom From and To. The select keeps the label "Time range";
 * choosing Custom shows two date-time fields (From, To) filled with the last hour.
 */
export function TimeframePicker({ value, onChange, label = 'Time range' }: { value: Timeframe; onChange: (t: Timeframe) => void; label?: string }) {
  const choose = (v: string) => {
    if (v === 'yesterday') onChange({ kind: 'yesterday' });
    else if (v === 'custom') {
      const to = new Date();
      onChange({ kind: 'custom', from: local(new Date(to.getTime() - 3_600_000)), to: local(to) });
    } else onChange({ kind: 'last', minutes: Number(v) });
  };
  return (
    <span className="timeframe" style={{ display: 'inline-flex', gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
      <select aria-label={label} value={timeframeValue(value)} onChange={(e) => choose(e.target.value)}>
        {TIME_RANGES.map((t) => <option key={t.minutes} value={t.minutes}>{t.label}</option>)}
        <option value="yesterday">Yesterday</option>
        <option value="custom">Custom range…</option>
      </select>
      {value.kind === 'custom' && (
        <>
          <input type="datetime-local" aria-label="From" value={value.from} max={value.to || undefined}
            onChange={(e) => onChange({ ...value, from: e.target.value })} />
          <span aria-hidden="true">→</span>
          <input type="datetime-local" aria-label="To" value={value.to} min={value.from || undefined} max={local(new Date())}
            onChange={(e) => onChange({ ...value, to: e.target.value })} />
        </>
      )}
    </span>
  );
}

export { DEFAULT_TIMEFRAME };
