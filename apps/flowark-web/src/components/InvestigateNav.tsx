import type { ReactNode } from 'react';
import { NavLink, useLocation } from 'react-router-dom';

interface Props {
  /** Whether the product may ask in plain words (AI Assisted); a Links-Only product only has Manual search. */
  aiAssist: boolean;
  icon: (name: string) => ReactNode;
}

/**
 * The Investigate entries of the left navigation: **AI Assist** (only for a product in AI Assisted mode) and **Manual search**
 * (every product). They are two views of one page, told apart by `?mode=fields`; the results below the form are the same.
 */
export function InvestigateNav({ aiAssist, icon }: Props) {
  const location = useLocation();
  const onInvestigate = location.pathname === '/investigate';
  const manual = new URLSearchParams(location.search).get('mode') === 'fields';
  const cls = (active: boolean) => `nav-link${active ? ' active' : ''}`;
  return (
    <>
      <div className="nav-section">Investigate</div>
      {aiAssist && (
        <NavLink to="/investigate" className={() => cls(onInvestigate && !manual)} data-testid="nav-ai-assist">
          {icon('assist')}AI Assist
        </NavLink>
      )}
      <NavLink to="/investigate?mode=fields" className={() => cls(onInvestigate && (manual || !aiAssist))} data-testid="nav-manual-search">
        {icon('investigate')}Manual search
      </NavLink>
    </>
  );
}
