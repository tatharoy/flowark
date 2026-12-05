/** Post-MVP mock: the pieces of the app shell that differ (menu, ribbon, demo state). Loaded only in the mock-post build. */
import type { ReactNode } from 'react';
import { NavLink } from 'react-router-dom';
import { DemoBar, DemoProvider, canAdminProduct, useDemo } from './demo';

export function PostFrame({ children }: { children: ReactNode }) {
  return <DemoProvider>{children}</DemoProvider>;
}

/** The Monitor and Account sections of the menu. `icon` draws the shared nav icons of App.tsx. */
export function PostMonitorNav({ icon, link }: { icon: (name: string) => ReactNode; link: (s: { isActive: boolean }) => string }) {
  return (
    <>
      <div className="nav-section">Monitor</div>
      <NavLink to="/pulse" className={link}>{icon('pulse')}Flow Pulse</NavLink>
    </>
  );
}

export function PostAccountNav({ icon, link }: { icon: (name: string) => ReactNode; link: (s: { isActive: boolean }) => string }) {
  const { role } = useDemo();
  return (
    <>
      {canAdminProduct(role) && <NavLink to="/access" className={link}>{icon('access')}Sign-in &amp; roles</NavLink>}
      {canAdminProduct(role) && <NavLink to="/audit" className={link}>{icon('audit')}Audit log</NavLink>}
    </>
  );
}

export function PostRibbon() {
  const { signIn } = useDemo();
  return (
    <>
      <div className="mock-ribbon">
        Next-level mock of the Flowark app · demo data in your browser · designed, not built: there is no backend for the new screens yet
        <DemoBar />
      </div>
      {signIn === 'none' && (
        <div className="danger-banner" style={{ margin: '-8px 0 16px' }}>
          Sign-in is not set up: everyone is a Flowark Admin. Not for production. <a href="#/access" style={{ color: 'inherit', fontWeight: 700 }}>Set up sign-in</a>
        </div>
      )}
    </>
  );
}
