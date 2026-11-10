import { TOOL_CATEGORIES, type AttributeEntry, type AttributeField, type EnvironmentDto, type ToolCategory, type ToolDto } from '../api/types';

interface Props {
  value: AttributeEntry[];
  onChange: (next: AttributeEntry[]) => void;
  tools: ToolDto[];
  environments: EnvironmentDto[];
  title?: string;
}

/** Edits typed attribute entries: which tool (or tool type) they are for and the fields per environment and region. */
export function AttributesEditor({ value, onChange, tools, environments, title = 'Attributes' }: Props) {
  const updateEntry = (index: number, patch: Partial<AttributeEntry>) =>
    onChange(value.map((e, i) => (i === index ? { ...e, ...patch } : e)));
  const updateField = (entryIndex: number, fieldIndex: number, patch: Partial<AttributeField>) =>
    updateEntry(entryIndex, {
      fields: (value[entryIndex].fields ?? []).map((f, i) => (i === fieldIndex ? { ...f, ...patch } : f)),
    });

  return (
    <div className="editor" aria-label={title}>
      <div className="editor-title">{title}</div>
      {value.length === 0 && <div className="muted small">No attribute entries.</div>}
      {value.map((entry, ei) => (
        <div className="entry" key={ei} data-testid={`attribute-entry-${ei}`}>
          <div className="row">
            <label className="field">
              Type
              <select
                aria-label={`Entry ${ei + 1} type`}
                value={entry.type ?? ''}
                onChange={(e) => updateEntry(ei, { type: (e.target.value || null) as ToolCategory | null })}
              >
                <option value="">any</option>
                {TOOL_CATEGORIES.map((c) => (
                  <option key={c} value={c}>{c}</option>
                ))}
              </select>
            </label>
            <label className="field">
              Tool
              <select
                aria-label={`Entry ${ei + 1} tool`}
                value={entry.toolId ?? ''}
                onChange={(e) => updateEntry(ei, { toolId: e.target.value ? Number(e.target.value) : null, tool: null })}
              >
                <option value="">any tool of the type</option>
                {tools.map((t) => (
                  <option key={t.id} value={t.id}>{t.name}</option>
                ))}
              </select>
            </label>
            <span style={{ flex: 1 }} />
            <button className="danger small" onClick={() => onChange(value.filter((_, i) => i !== ei))}>
              Remove entry {ei + 1}
            </button>
          </div>
          {(entry.fields ?? []).map((f, fi) => (
            <div className="row" key={fi} style={{ marginTop: 6 }}>
              <select
                aria-label={`Entry ${ei + 1} field ${fi + 1} environment`}
                value={f.environmentId ?? ''}
                onChange={(e) => updateField(ei, fi, { environmentId: e.target.value ? Number(e.target.value) : null, environment: null })}
              >
                <option value="">all environments</option>
                {environments.map((env) => (
                  <option key={env.id} value={env.id}>{env.name}</option>
                ))}
              </select>
              <input
                aria-label={`Entry ${ei + 1} field ${fi + 1} region`}
                placeholder="region (multi-region only)"
                value={f.region ?? ''}
                onChange={(e) => updateField(ei, fi, { region: e.target.value || null })}
                style={{ maxWidth: 180 }}
              />
              <input
                aria-label={`Entry ${ei + 1} field ${fi + 1} name`}
                placeholder="name, e.g. kubernetes.cluster"
                value={f.name}
                onChange={(e) => updateField(ei, fi, { name: e.target.value })}
              />
              <input
                aria-label={`Entry ${ei + 1} field ${fi + 1} value`}
                placeholder="value"
                value={f.value}
                onChange={(e) => updateField(ei, fi, { value: e.target.value })}
              />
              <button
                className="danger small"
                aria-label={`Remove entry ${ei + 1} field ${fi + 1}`}
                onClick={() => updateEntry(ei, { fields: (entry.fields ?? []).filter((_, i) => i !== fi) })}
              >
                ×
              </button>
            </div>
          ))}
          <button
            className="small"
            style={{ marginTop: 6 }}
            onClick={() => updateEntry(ei, { fields: [...(entry.fields ?? []), { name: '', value: '' }] })}
          >
            + Field
          </button>
        </div>
      ))}
      <button className="small" onClick={() => onChange([...value, { type: null, toolId: null, fields: [{ name: '', value: '' }] }])}>
        + Attribute entry
      </button>
    </div>
  );
}

/** Drops empty rows before sending to the API. */
export function cleanAttributes(entries: AttributeEntry[]): AttributeEntry[] {
  return entries
    .map((e) => ({
      ...(e.type ? { type: e.type } : {}),
      ...(e.toolId ? { toolId: e.toolId } : {}),
      fields: (e.fields ?? [])
        .filter((f) => f.name.trim() && f.value !== '')
        .map((f) => ({
          name: f.name.trim(),
          value: f.value,
          ...(f.environmentId ? { environmentId: f.environmentId } : {}),
          ...(f.region ? { region: f.region } : {}),
        })),
    }))
    .filter((e) => (e.fields?.length ?? 0) > 0 || e.toolId);
}
