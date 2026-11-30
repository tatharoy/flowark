import { useState } from 'react';

/** Wireframe-style chips with remove buttons and an inline "+ Add" input. */
export function TagList({ label, items, onAdd, onRemove, extra, addLabel }: {
  label: string;
  items: Array<{ key: string | number; text: string; hint?: string }>;
  onAdd: (name: string, extra?: boolean) => void;
  onRemove: (key: string | number) => void;
  /** When set, the add row shows a checkbox with this label (for example "multi-region"). */
  extra?: string;
  addLabel: string;
}) {
  const [adding, setAdding] = useState(false);
  const [name, setName] = useState('');
  const [flag, setFlag] = useState(false);
  const commit = () => {
    const trimmed = name.trim();
    if (!trimmed) return;
    onAdd(trimmed, flag);
    setName('');
    setFlag(false);
    setAdding(false);
  };
  return (
    <div>
      <span className="wiz-label">{label}</span>
      <div>
        {items.map((i) => (
          <span className="tag" key={i.key}>
            {i.text}
            {i.hint && <span className="muted small">{i.hint}</span>}
            <button aria-label={`Remove ${i.text}`} onClick={() => onRemove(i.key)}>×</button>
          </span>
        ))}
        {!adding && <button className="tag add" onClick={() => setAdding(true)}>{addLabel}</button>}
      </div>
      {adding && (
        <div className="tag-input">
          <input
            aria-label={`New ${label.toLowerCase()} name`}
            autoFocus
            value={name}
            onChange={(e) => setName(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter') commit(); }}
          />
          {extra && (
            <label className="inline-check"><input type="checkbox" checked={flag} onChange={(e) => setFlag(e.target.checked)} /> {extra}</label>
          )}
          <button className="small primary" disabled={!name.trim()} onClick={commit}>Add</button>
          <button className="small" onClick={() => setAdding(false)}>Cancel</button>
        </div>
      )}
    </div>
  );
}
