import { useMemo, useState, type ReactNode } from 'react';
import { Ico } from './ui';

export interface Column<T> {
  id: string;
  header: string;
  /** Starting width in pixels; the user can drag the column edge to change it. */
  width?: number;
  /** Text used for sorting and searching; omit for a column that is neither (such as actions). */
  value?: (row: T) => string | number;
  cell: (row: T) => ReactNode;
}

type Sort = { id: string; dir: 'asc' | 'desc' } | null;

function loadWidths(key?: string): Record<string, number> {
  if (!key) return {};
  try {
    return JSON.parse(window.localStorage.getItem(`flowark.cols.${key}`) ?? '{}') as Record<string, number>;
  } catch {
    return {};
  }
}

/** A table with a search box, click-to-sort headers and draggable column edges. */
export function DataTable<T>({ rows, columns, rowKey, storageKey, placeholder = 'Search…', empty }: {
  rows: T[];
  columns: Array<Column<T>>;
  rowKey: (row: T) => string | number;
  /** When set, column widths are remembered in this browser. */
  storageKey?: string;
  placeholder?: string;
  empty?: ReactNode;
}) {
  const [query, setQuery] = useState('');
  const [sort, setSort] = useState<Sort>(null);
  const [widths, setWidths] = useState<Record<string, number>>(() => loadWidths(storageKey));
  const widthOf = (c: Column<T>) => widths[c.id] ?? c.width ?? 140;

  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    let list = q
      ? rows.filter((r) => columns.some((c) => c.value && String(c.value(r)).toLowerCase().includes(q)))
      : [...rows];
    if (sort) {
      const col = columns.find((c) => c.id === sort.id);
      if (col?.value) {
        const v = col.value;
        list = list.sort((a, b) => {
          const x = v(a);
          const y = v(b);
          const cmp = typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y), undefined, { numeric: true, sensitivity: 'base' });
          return sort.dir === 'asc' ? cmp : -cmp;
        });
      }
    }
    return list;
  }, [rows, columns, query, sort]);

  const toggleSort = (id: string) =>
    setSort((cur) => (cur?.id !== id ? { id, dir: 'asc' } : cur.dir === 'asc' ? { id, dir: 'desc' } : null));

  const startResize = (e: React.MouseEvent, c: Column<T>) => {
    e.preventDefault();
    e.stopPropagation();
    const startX = e.clientX;
    const startW = widthOf(c);
    let latest = startW;
    const move = (ev: MouseEvent) => {
      latest = Math.max(60, startW + ev.clientX - startX);
      setWidths((w) => ({ ...w, [c.id]: latest }));
    };
    const up = () => {
      document.removeEventListener('mousemove', move);
      document.removeEventListener('mouseup', up);
      if (storageKey) {
        try {
          window.localStorage.setItem(`flowark.cols.${storageKey}`, JSON.stringify({ ...widths, [c.id]: latest }));
        } catch {
          /* storage unavailable: the width is just not remembered */
        }
      }
    };
    document.addEventListener('mousemove', move);
    document.addEventListener('mouseup', up);
  };

  const total = columns.reduce((sum, c) => sum + widthOf(c), 0);
  return (
    <div className="data-table">
      <div className="row" style={{ marginBottom: 10 }}>
        <div className="search-box">
          <Ico name="search" size={14} />
          <input aria-label="Search" placeholder={placeholder} value={query} onChange={(e) => setQuery(e.target.value)} />
        </div>
        <span className="muted small">{shown.length} of {rows.length}</span>
      </div>
      <div className="table-scroll">
        <table style={{ tableLayout: 'fixed', width: Math.max(total, 0) }}>
          <colgroup>{columns.map((c) => <col key={c.id} style={{ width: widthOf(c) }} />)}</colgroup>
          <thead>
            <tr>
              {columns.map((c) => {
                const active = sort?.id === c.id;
                return (
                  <th key={c.id} aria-sort={active ? (sort!.dir === 'asc' ? 'ascending' : 'descending') : undefined} style={{ position: 'relative' }}>
                    {c.value ? (
                      <button className="th-sort" onClick={() => toggleSort(c.id)} aria-label={`Sort by ${c.header}`}>
                        {c.header}
                        {active && <Ico name={sort!.dir === 'asc' ? 'up' : 'down'} size={12} />}
                      </button>
                    ) : c.header}
                    <span className="col-resize" role="separator" aria-label={`Resize ${c.header}`} onMouseDown={(e) => startResize(e, c)} />
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody>
            {shown.map((r) => (
              <tr key={rowKey(r)}>
                {columns.map((c) => <td key={c.id} style={{ overflow: 'hidden', wordBreak: 'break-word' }}>{c.cell(r)}</td>)}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {shown.length === 0 && <div className="empty">{empty ?? 'Nothing matches.'}</div>}
    </div>
  );
}
