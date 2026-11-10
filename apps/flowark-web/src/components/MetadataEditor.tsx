import { useState } from 'react';
import type { Metadata } from '../api/types';

interface Row {
  key: string;
  text: string;
  raw?: unknown;
}

function toRows(value: Metadata): Row[] {
  return Object.entries(value).map(([key, raw]) =>
    typeof raw === 'string' ? { key, text: raw } : { key, text: JSON.stringify(raw), raw },
  );
}

function toMetadata(rows: Row[]): Metadata {
  const out: Metadata = {};
  for (const r of rows) {
    const key = r.key.trim();
    if (!key) continue;
    out[key] = r.raw !== undefined && JSON.stringify(r.raw) === r.text ? r.raw : r.text;
  }
  return out;
}

interface Props {
  value: Metadata;
  onChange: (next: Metadata) => void;
  title?: string;
  suggestions?: string[];
}

/** Free-form key/value editor. Values that are not text (numbers, objects) are kept as they were unless edited. */
export function MetadataEditor({ value, onChange, title = 'Metadata', suggestions = [] }: Props) {
  const [rows, setRows] = useState<Row[]>(() => toRows(value));
  const commit = (next: Row[]) => {
    setRows(next);
    onChange(toMetadata(next));
  };
  const update = (i: number, patch: Partial<Row>) => commit(rows.map((r, x) => (x === i ? { ...r, ...patch } : r)));
  const listId = `metadata-keys-${title.replace(/\s+/g, '-').toLowerCase()}`;
  return (
    <div className="editor" aria-label={title}>
      <div className="editor-title">{title}</div>
      {suggestions.length > 0 && (
        <datalist id={listId}>
          {suggestions.map((s) => (
            <option key={s} value={s} />
          ))}
        </datalist>
      )}
      {rows.length === 0 && <div className="muted small">No metadata.</div>}
      {rows.map((r, i) => (
        <div className="row" key={i} style={{ marginBottom: 6 }}>
          <input aria-label={`${title} ${i + 1} key`} list={suggestions.length ? listId : undefined} placeholder="key" value={r.key} onChange={(e) => update(i, { key: e.target.value })} style={{ maxWidth: 200 }} />
          <input aria-label={`${title} ${i + 1} value`} placeholder="value" value={r.text} onChange={(e) => update(i, { text: e.target.value })} />
          <button className="danger small" aria-label={`Remove ${title} ${i + 1}`} onClick={() => commit(rows.filter((_, x) => x !== i))}>×</button>
        </div>
      ))}
      <button className="small" onClick={() => commit([...rows, { key: '', text: '' }])}>+ Add</button>
    </div>
  );
}

export const SYSTEM_METADATA_KEYS = [
  'owner', 'language', 'framework', 'version', 'repository', 'icon', 'identifierField', 'logIndex', 'boundary',
];
