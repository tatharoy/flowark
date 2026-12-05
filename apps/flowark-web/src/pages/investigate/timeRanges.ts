export const TIME_RANGES: Array<{ label: string; minutes: number }> = [
  { label: 'Last 15 min', minutes: 15 },
  { label: 'Last 30 min', minutes: 30 },
  { label: 'Last 1 hr', minutes: 60 },
  { label: 'Last 2 hrs', minutes: 120 },
  { label: 'Last 6 hrs', minutes: 360 },
  { label: 'Last 12 hrs', minutes: 720 },
  { label: 'Last 24 hrs', minutes: 1440 },
  { label: 'Last 2 days', minutes: 2880 },
  { label: 'Last 3 days', minutes: 4320 },
  { label: 'Last 5 days', minutes: 7200 },
  { label: 'Last 7 days', minutes: 10080 },
];

/** A chosen time frame: the last N minutes, yesterday (midnight to midnight, local time), or a from/to the user typed. */
export type Timeframe =
  | { kind: 'last'; minutes: number }
  | { kind: 'yesterday' }
  | { kind: 'custom'; from: string; to: string }; // datetime-local values ("2026-12-02T09:30")

export const DEFAULT_TIMEFRAME: Timeframe = { kind: 'last', minutes: 60 };

/** The select value of a time frame: minutes as text, `yesterday` or `custom`. */
export const timeframeValue = (t: Timeframe): string => (t.kind === 'last' ? String(t.minutes) : t.kind);

/** Result of resolving a time frame at a moment: the range, or why it is not valid. */
export type ResolvedRange = { from: Date; to: Date; minutes: number } | { error: string };

export function resolveTimeframe(t: Timeframe, now: Date = new Date()): ResolvedRange {
  let from: Date;
  let to: Date;
  if (t.kind === 'last') {
    to = now;
    from = new Date(now.getTime() - t.minutes * 60_000);
  } else if (t.kind === 'yesterday') {
    to = new Date(now.getFullYear(), now.getMonth(), now.getDate());
    from = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  } else {
    from = new Date(t.from);
    to = new Date(t.to);
    if (Number.isNaN(from.getTime()) || Number.isNaN(to.getTime())) return { error: 'Choose both a from and a to time.' };
    if (from >= to) return { error: 'The from time must be before the to time.' };
    if (to.getTime() > now.getTime() + 60_000) return { error: 'The to time cannot be in the future.' };
  }
  return { from, to, minutes: Math.max(1, Math.round((to.getTime() - from.getTime()) / 60_000)) };
}
