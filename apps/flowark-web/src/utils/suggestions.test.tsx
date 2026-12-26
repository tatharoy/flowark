import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { installSuggestionKeys, suggestionFrom } from './suggestions';

function Box({ placeholder }: { placeholder: string }) {
  const [v, setV] = useState('');
  return <input aria-label="box" value={v} placeholder={placeholder} onChange={(e) => setV(e.target.value)} />;
}

let stop: () => void;
beforeEach(() => { stop = installSuggestionKeys(); });
afterEach(() => stop());

describe('suggestions', () => {
  it('shouldTakeThePlaceholderWithTabInAnEmptyBox', () => {
    render(<Box placeholder="env:FLOWARK_DT_READ_TOKEN" />);
    const box = screen.getByLabelText('box') as HTMLInputElement;
    fireEvent.keyDown(box, { key: 'Tab' });
    expect(box.value).toBe('env:FLOWARK_DT_READ_TOKEN');
  });
  it('shouldTakeItWithSpaceToo', () => {
    render(<Box placeholder="0.40.0" />);
    const box = screen.getByLabelText('box') as HTMLInputElement;
    fireEvent.keyDown(box, { key: ' ' });
    expect(box.value).toBe('0.40.0');
  });
  it('shouldLeaveATypedValueAlone', () => {
    render(<Box placeholder="0.40.0" />);
    const box = screen.getByLabelText('box') as HTMLInputElement;
    fireEvent.change(box, { target: { value: 'mine' } });
    fireEvent.keyDown(box, { key: 'Tab' });
    expect(box.value).toBe('mine');
  });
  it('shouldNotFillAHintThatIsNotAValue', () => {
    render(<Box placeholder="tool default" />);
    const box = screen.getByLabelText('box') as HTMLInputElement;
    fireEvent.keyDown(box, { key: 'Tab' });
    expect(box.value).toBe('');
  });
  it('shouldTellValuesFromHints', () => {
    expect(suggestionFrom('e.g. Java')).toBe('Java');
    expect(suggestionFrom('name, e.g. eastus')).toBe('eastus');
    expect(suggestionFrom('Payments')).toBe('Payments');
    for (const hint of ['name', 'value', 'Search systems…', 'no cap', 'region (multi-region only)', '']) expect(suggestionFrom(hint)).toBeUndefined();
  });
});
