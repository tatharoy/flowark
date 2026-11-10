import type { Dashboard, EnvironmentDto, ToolDto } from '../api/types';

interface Props {
  value: Dashboard[];
  onChange: (next: Dashboard[]) => void;
  tools: ToolDto[];
  environments: EnvironmentDto[];
  title?: string;
}

/** Edits static dashboards: name, address and the tool, environment and region they belong to. */
export function DashboardsEditor({ value, onChange, tools, environments, title = 'Dashboards' }: Props) {
  const update = (index: number, patch: Partial<Dashboard>) =>
    onChange(value.map((d, i) => (i === index ? { ...d, ...patch } : d)));
  return (
    <div className="editor" aria-label={title}>
      <div className="editor-title">{title}</div>
      {value.length === 0 && <div className="muted small">No dashboards.</div>}
      {value.map((d, i) => (
        <div className="row" key={i} style={{ marginBottom: 6 }}>
          <input aria-label={`Dashboard ${i + 1} name`} placeholder="name" value={d.name} onChange={(e) => update(i, { name: e.target.value })} />
          <input aria-label={`Dashboard ${i + 1} url`} placeholder="https://…" value={d.url} onChange={(e) => update(i, { url: e.target.value })} />
          <select
            aria-label={`Dashboard ${i + 1} tool`}
            value={d.toolId ?? ''}
            onChange={(e) => update(i, { toolId: e.target.value ? Number(e.target.value) : null, tool: null })}
            style={{ maxWidth: 150 }}
          >
            <option value="">any tool</option>
            {tools.map((t) => (
              <option key={t.id} value={t.id}>{t.name}</option>
            ))}
          </select>
          <select
            aria-label={`Dashboard ${i + 1} environment`}
            value={d.environmentId ?? ''}
            onChange={(e) => update(i, { environmentId: e.target.value ? Number(e.target.value) : null, environment: null })}
            style={{ maxWidth: 150 }}
          >
            <option value="">all environments</option>
            {environments.map((env) => (
              <option key={env.id} value={env.id}>{env.name}</option>
            ))}
          </select>
          <input aria-label={`Dashboard ${i + 1} region`} placeholder="region" value={d.region ?? ''} onChange={(e) => update(i, { region: e.target.value || null })} style={{ maxWidth: 120 }} />
          <button className="danger small" aria-label={`Remove dashboard ${i + 1}`} onClick={() => onChange(value.filter((_, x) => x !== i))}>×</button>
        </div>
      ))}
      <button className="small" onClick={() => onChange([...value, { name: '', url: '' }])}>+ Dashboard</button>
    </div>
  );
}

export function cleanDashboards(items: Dashboard[]): Dashboard[] {
  return items
    .filter((d) => d.name.trim() && d.url.trim())
    .map((d) => ({
      name: d.name.trim(),
      url: d.url.trim(),
      ...(d.toolId ? { toolId: d.toolId } : {}),
      ...(d.environmentId ? { environmentId: d.environmentId } : {}),
      ...(d.region ? { region: d.region } : {}),
      ...(d.workflow ? { workflow: d.workflow } : {}),
    }));
}
