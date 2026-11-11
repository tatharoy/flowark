import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';

export interface ConfirmOptions {
  title: string;
  body?: ReactNode;
  /** Label of the confirming button; defaults to OK. */
  confirmLabel?: string;
  /** Styles the confirming button as destructive. */
  danger?: boolean;
  /** Only an OK button: the action is not possible (for example systems still use the platform). */
  blocked?: boolean;
}

type Confirm = (options: ConfirmOptions) => Promise<boolean>;

// Without a provider (a bare component in a test) the browser's own box is used, so nothing can be skipped by accident.
const ConfirmContext = createContext<Confirm>(async (o) => window.confirm(o.title));

/** Asks before something is deleted or removed. Resolves true when the person confirms. Every delete in the app uses it. */
export const useConfirm = () => useContext(ConfirmContext);

interface Pending { options: ConfirmOptions; resolve: (ok: boolean) => void }

/** Renders the in-app confirmation dialog for `useConfirm`. Mount once near the root. */
export function ConfirmProvider({ children }: { children: ReactNode }) {
  const [pending, setPending] = useState<Pending | null>(null);
  const confirm = useCallback<Confirm>((options) => new Promise<boolean>((resolve) => setPending({ options, resolve })), []);
  const done = (ok: boolean) => { pending?.resolve(ok); setPending(null); };
  const button = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!pending) return undefined;
    button.current?.focus();
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') { pending.resolve(false); setPending(null); } };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [pending]);

  const o = pending?.options;
  return (
    <ConfirmContext.Provider value={confirm}>
      {children}
      {o && (
        <>
          <div className="dialog-backdrop" onClick={() => done(false)} />
          <div className="dialog" role="dialog" aria-modal="true" aria-label={o.title}>
            <h3>{o.title}</h3>
            {o.body && <div className="dialog-body">{o.body}</div>}
            <div className="actions">
              {!o.blocked && <button onClick={() => done(false)}>Cancel</button>}
              <button ref={button} className={o.danger && !o.blocked ? 'danger-btn' : 'primary'} onClick={() => done(!o.blocked)}>
                {o.blocked ? 'OK' : o.confirmLabel ?? 'OK'}
              </button>
            </div>
          </div>
        </>
      )}
    </ConfirmContext.Provider>
  );
}
