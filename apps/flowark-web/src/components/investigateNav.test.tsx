import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it } from 'vitest';
import { InvestigateNav } from './InvestigateNav';

const at = (route: string, aiAssist: boolean) => render(
  <MemoryRouter initialEntries={[route]}><InvestigateNav aiAssist={aiAssist} icon={() => null} /></MemoryRouter>,
);

describe('Investigate navigation', () => {
  it('shouldOfferAiAssistAndManualSearchToAProductInAiAssistedMode', () => {
    at('/investigate', true);
    expect(screen.getByTestId('nav-ai-assist')).toHaveTextContent('AI Assist');
    expect(screen.getByTestId('nav-manual-search')).toHaveTextContent('Manual search');
    expect(screen.getByTestId('nav-ai-assist')).toHaveAttribute('href', '/investigate');
    expect(screen.getByTestId('nav-manual-search')).toHaveAttribute('href', '/investigate?mode=fields');
  });

  it('shouldOfferOnlyManualSearchToALinksOnlyProduct', () => {
    at('/investigate', false);
    expect(screen.queryByTestId('nav-ai-assist')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-manual-search')).toHaveClass('active');  // the only screen is the active one
  });

  it('shouldMarkTheScreenThatIsOpen', () => {
    const first = at('/investigate', true);
    expect(screen.getByTestId('nav-ai-assist')).toHaveClass('active');
    expect(screen.getByTestId('nav-manual-search')).not.toHaveClass('active');
    first.unmount();
    at('/investigate?mode=fields', true);
    expect(screen.getByTestId('nav-manual-search')).toHaveClass('active');
    expect(screen.getByTestId('nav-ai-assist')).not.toHaveClass('active');
  });

  it('shouldMarkNeitherWhenAnotherPageIsOpen', () => {
    at('/settings', true);
    expect(screen.getByTestId('nav-ai-assist')).not.toHaveClass('active');
    expect(screen.getByTestId('nav-manual-search')).not.toHaveClass('active');
  });
});
