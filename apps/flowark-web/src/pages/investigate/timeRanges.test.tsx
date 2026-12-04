import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { TimeframePicker } from './TimeframePicker';
import { DEFAULT_TIMEFRAME, TIME_RANGES, resolveTimeframe, type Timeframe } from './timeRanges';

describe('timeframes', () => {
  it('shouldOfferTheRequestedPresets', () => {
    expect(TIME_RANGES.map((t) => t.minutes)).toEqual([15, 30, 60, 120, 360, 720, 1440, 2880, 4320, 7200, 10080]);
  });

  it('shouldResolveLastNMinutes', () => {
    const now = new Date('2026-12-02T12:00:00');
    const r = resolveTimeframe({ kind: 'last', minutes: 15 }, now);
    expect(r).toMatchObject({ minutes: 15 });
  });

  it('shouldResolveYesterdayAsMidnightToMidnight', () => {
    const r = resolveTimeframe({ kind: 'yesterday' }, new Date('2026-12-02T12:00:00'));
    if ('error' in r) throw new Error(r.error);
    expect(r.minutes).toBe(1440);
    expect(r.from.getDate()).toBe(1);
    expect(r.to.getDate()).toBe(2);
  });

  it('shouldRejectBadCustomRanges', () => {
    const now = new Date('2026-12-02T12:00:00');
    expect(resolveTimeframe({ kind: 'custom', from: '', to: '' }, now)).toHaveProperty('error');
    expect(resolveTimeframe({ kind: 'custom', from: '2026-12-02T10:00', to: '2026-12-02T09:00' }, now)).toHaveProperty('error');
    expect(resolveTimeframe({ kind: 'custom', from: '2026-12-02T10:00', to: '2026-12-03T10:00' }, now)).toHaveProperty('error');
    expect(resolveTimeframe({ kind: 'custom', from: '2026-12-02T09:00', to: '2026-12-02T11:30' }, now)).toMatchObject({ minutes: 150 });
  });

  it('shouldShowFromAndToWhenCustomIsChosen', () => {
    function Host() {
      const [t, setT] = useState<Timeframe>(DEFAULT_TIMEFRAME);
      return <TimeframePicker value={t} onChange={setT} />;
    }
    render(<Host />);
    expect(screen.queryByLabelText('From')).toBeNull();
    fireEvent.change(screen.getByLabelText('Time range'), { target: { value: 'custom' } });
    expect(screen.getByLabelText('From')).toBeTruthy();
    expect(screen.getByLabelText('To')).toBeTruthy();
    fireEvent.change(screen.getByLabelText('Time range'), { target: { value: 'yesterday' } });
    expect(screen.queryByLabelText('From')).toBeNull();
  });
});
