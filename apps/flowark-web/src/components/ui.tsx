import { useEffect, useRef, useState, type ReactNode } from 'react';

const PATHS: Record<string, string> = {
  edit: 'M4 20h4l10.5-10.5a2.1 2.1 0 0 0-3-3L5 17v3zM13.5 7.5l3 3',
  trash: 'M4 7h16M10 11v6M14 11v6M6 7l1 12.5a1 1 0 0 0 1 .9h8a1 1 0 0 0 1-.9L18 7M9 7V4h6v3',
  plus: 'M12 5v14M5 12h14',
  save: 'M5 4h11l3 3v13H5zM8 4v5h7V4M8 20v-6h8v6',
  back: 'M15 6l-6 6 6 6',
  next: 'M9 6l6 6-6 6',
  check: 'M5 12.5l4.5 4.5L19 7.5',
  search: 'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM20 20l-4-4',
  up: 'M7 14l5-5 5 5',
  down: 'M7 10l5 5 5-5',
  code: 'M8 6l-5 6 5 6M16 6l5 6-5 6',
};

/** Small outline icon that takes the colour of its button. */
export function Ico({ name, size = 15 }: { name: keyof typeof PATHS | string; size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" style={{ flex: 'none' }}>
      <path d={PATHS[name] ?? ''} />
    </svg>
  );
}

/** A compact button with an icon. The label is the accessible name and the tooltip; `text` shows it next to the icon. */
export function IconButton({ icon, label, onClick, danger, primary, text, disabled, title }: {
  icon: string;
  label: string;
  onClick?: () => void;
  danger?: boolean;
  primary?: boolean;
  text?: ReactNode;
  disabled?: boolean;
  title?: string;
}) {
  return (
    <button
      className={`icon-btn${danger ? ' danger' : ''}${primary ? ' primary' : ''}`}
      aria-label={label}
      title={title ?? label}
      onClick={onClick}
      disabled={disabled}
    >
      <Ico name={icon} />
      {text !== undefined && <span>{text}</span>}
    </button>
  );
}

/** The Edit and Remove pair used at the end of table rows: icons only, never wraps. */
export function RowActions({ name, onEdit, onRemove }: { name: string; onEdit?: () => void; onRemove?: () => void }) {
  return (
    <span className="row-actions">
      {onEdit && <IconButton icon="edit" label="Edit" title={`Edit ${name}`} onClick={onEdit} />}
      {onRemove && <IconButton icon="trash" label="Remove" title={`Remove ${name}`} danger onClick={onRemove} />}
    </span>
  );
}

/** The two ways to add items on every configuration page: a form (Manual) or JSON (one object or a list). */
export function AddChoice({ onManual, onJson }: { onManual: () => void; onJson: () => void }) {
  return (
    <span className="row" style={{ gap: 6 }} role="group" aria-label="Add">
      <span className="muted small">Add</span>
      <button className="primary" onClick={onManual}><Ico name="plus" /> Manual</button>
      <button onClick={onJson}><Ico name="code" /> Upload JSON</button>
    </span>
  );
}

export interface RowMenuItem {
  label: string;
  icon: string;
  onClick: () => void;
  danger?: boolean;
  title?: string;
}

/** One "more actions" button per table row; the actions open in a small menu next to it. */
export function RowMenu({ name, items }: { name: string; items: RowMenuItem[] }) {
  const [at, setAt] = useState<{ top?: number; bottom?: number; right: number } | null>(null);
  const button = useRef<HTMLButtonElement>(null);
  const close = () => setAt(null);

  useEffect(() => {
    if (!at) return undefined;
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') { close(); button.current?.focus(); } };
    const opened = Date.now();
    // moving the table to bring the button into view is not a reason to close; a later scroll is
    const onScroll = () => { if (Date.now() - opened > 250) close(); };
    document.addEventListener('keydown', onKey);
    window.addEventListener('scroll', onScroll, true);
    window.addEventListener('resize', onScroll);
    return () => {
      document.removeEventListener('keydown', onKey);
      window.removeEventListener('scroll', onScroll, true);
      window.removeEventListener('resize', onScroll);
    };
  }, [at]);

  const toggle = () => {
    if (at) { close(); return; }
    const r = button.current!.getBoundingClientRect();
    const right = window.innerWidth - r.right;
    // not enough room below: open upward
    setAt(r.bottom + 12 + items.length * 36 > window.innerHeight ? { bottom: window.innerHeight - r.top + 4, right } : { top: r.bottom + 4, right });
  };

  return (
    <span className="row-menu">
      <button ref={button} className="icon-btn" aria-label={`Actions for ${name}`} aria-haspopup="true" aria-expanded={at !== null} onClick={toggle}>
        <svg width="15" height="15" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><circle cx="5" cy="12" r="1.6" /><circle cx="12" cy="12" r="1.6" /><circle cx="19" cy="12" r="1.6" /></svg>
      </button>
      {at && (
        <>
          <div className="menu-backdrop" onClick={close} />
          <div className="menu" role="group" aria-label={`Actions for ${name}`} style={{ top: at.top, bottom: at.bottom, right: at.right }}>
            {items.map((i) => (
              <button key={i.label} className={i.danger ? 'danger' : undefined} title={i.title ?? `${i.label} ${name}`} onClick={() => { close(); i.onClick(); }}>
                <Ico name={i.icon} />{i.label}
              </button>
            ))}
          </div>
        </>
      )}
    </span>
  );
}
