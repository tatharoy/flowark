/**
 * Post-MVP mock only: the demo state a real installation would get from sign-in (who you are, which role you have)
 * and a toast for buttons that would act. Nothing here talks to a backend: none exists for these screens yet.
 */
import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from 'react';
import './post.css';

export type Role = 'flowark_admin' | 'product_admin' | 'product_investigator';
export type SignIn = 'sso' | 'basic' | 'none';

export const ROLE_LABEL: Record<Role, string> = {
  flowark_admin: 'Flowark Admin', product_admin: 'Product Admin', product_investigator: 'Product Investigator',
};

interface Demo {
  role: Role; setRole: (r: Role) => void;
  signIn: SignIn; setSignIn: (s: SignIn) => void;
  /** Demo state of the AI: when down, Investigate shows the fallback ("AI query failed, check directly") with the MVP links. */
  ai: 'up' | 'down'; setAi: (a: 'up' | 'down') => void;
  toast: (message: string) => void;
}

const Ctx = createContext<Demo | null>(null);

export function DemoProvider({ children }: { children: ReactNode }) {
  const [role, setRole] = useState<Role>('flowark_admin');
  const [signIn, setSignIn] = useState<SignIn>('sso');
  const [ai, setAi] = useState<'up' | 'down'>('up');
  const [message, setMessage] = useState<string | null>(null);
  const timer = useRef<number>();
  const toast = useCallback((m: string) => {
    setMessage(m);
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => setMessage(null), 3200);
  }, []);
  const value = useMemo(() => ({ role, setRole, signIn, setSignIn, ai, setAi, toast }), [role, signIn, ai, toast]);
  return (
    <Ctx.Provider value={value}>
      {children}
      {message && <div className="toast" role="status">{message}</div>}
    </Ctx.Provider>
  );
}

export function useDemo(): Demo {
  const v = useContext(Ctx);
  if (!v) throw new Error('useDemo must be used inside DemoProvider');
  return v;
}

/** The mock ribbon's picker: pretend to be another role or an installation without sign-in. */
export function DemoBar() {
  const { role, setRole, signIn, setSignIn, ai, setAi } = useDemo();
  return (
    <span className="demo-bar">
      Demo as
      <select aria-label="Demo role" value={role} onChange={(e) => setRole(e.target.value as Role)}>
        {(Object.keys(ROLE_LABEL) as Role[]).map((r) => <option key={r} value={r}>{ROLE_LABEL[r]}</option>)}
      </select>
      Sign-in
      <select aria-label="Demo sign-in" value={signIn} onChange={(e) => setSignIn(e.target.value as SignIn)}>
        <option value="sso">SSO (Okta)</option>
        <option value="basic">Username and password</option>
        <option value="none">Not set up</option>
      </select>
      AI
      <select aria-label="Demo AI" value={ai} onChange={(e) => setAi(e.target.value as 'up' | 'down')}>
        <option value="up">Working</option>
        <option value="down">Unavailable</option>
      </select>
    </span>
  );
}

/** Whole-installation settings and the whole audit log: Flowark Admin only. Product settings: Product Admin and up. */
export const canAdminInstallation = (r: Role) => r === 'flowark_admin';
export const canAdminProduct = (r: Role) => r === 'flowark_admin' || r === 'product_admin';

export function NotAllowed({ title, children }: { title: string; children: ReactNode }) {
  return <div className="card" style={{ maxWidth: 680 }}><h2>{title}</h2><p className="muted small" style={{ margin: 0 }}>{children}</p></div>;
}

export const Rules = ({ label, children }: { label: string; children: ReactNode }) => (
  <div className="rules"><b>{label}</b><span>{children}</span></div>
);

export const St = ({ s, label }: { s: 'ok' | 'warn' | 'err' | 'unk' | 'na' | 'run'; label?: string }) => (
  <span className={`st ${s}`}><i />{label ?? { ok: 'OK', warn: 'Degraded', err: 'Failed', unk: 'No data', na: 'Not read', run: 'Checking…' }[s]}</span>
);
