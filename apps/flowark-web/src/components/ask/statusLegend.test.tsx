import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { StatusLegend } from './StatusLegend';

describe('StatusLegend', () => {
  it('shouldExplainEveryStatusAndEveryConfidenceLabel', async () => {
    render(<StatusLegend />);
    const legend = screen.getByTestId('status-legend');
    await userEvent.click(within(legend).getByText('What do the statuses and confidence labels mean?'));
    for (const label of ['OK', 'Failed', 'Affected', 'Unknown', 'Not read', 'Not reached / Not checked', 'Confirmed', 'Inferred']) {
      expect(within(legend).getAllByText(label).length).toBeGreaterThan(0);
    }
    expect(legend).toHaveTextContent('Concluded from related evidence');
    expect(legend).toHaveTextContent('Explicit evidence');
    expect(legend).toHaveTextContent('Attach a system dashboard');
  });
});
