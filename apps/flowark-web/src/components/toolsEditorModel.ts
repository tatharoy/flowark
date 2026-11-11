// Pure data shaping for the tool editor (table + per-tool configuration), shared by the Setup wizard's Tools step
// and the Organization's Tools tab. No JSX and no API calls here, so both callers can reuse it without a cycle.
import type { DialectInfo, EnvironmentDto, LinkKind, ToolCategory, ToolDto } from '../api/types';

/** Used only while the vendor list from the dialects is not loaded. */
export const VENDORS = ['splunk', 'datadog', 'elk', 'dynatrace', 'grafana', 'cloudwatch'];

/** What a tool entry is for: its category and the links it produces. A vendor offers a purpose when its dialect has those links. */
export interface Purpose { id: string; label: string; category: ToolCategory; links: LinkKind[] }
export const PURPOSES: Purpose[] = [
  { id: 'logs', label: 'Log aggregator', category: 'logging', links: ['log_search'] },
  { id: 'apm', label: 'Monitoring (APM) only', category: 'apm', links: ['service', 'problems'] },
  { id: 'apm-traces', label: 'APM and traces', category: 'apm', links: ['service', 'trace', 'problems'] },
  { id: 'traces', label: 'Traces only', category: 'tracing', links: ['trace'] },
  { id: 'metrics', label: 'Metrics / dashboards', category: 'metrics', links: [] },
  { id: 'other', label: 'Other', category: 'other', links: [] },
];

/** The purpose a saved tool stands for (its links, or the default of its category when it has none). */
export function purposeOf(category: ToolCategory, links: LinkKind[] = []): Purpose {
  const same = (a: LinkKind[], b: LinkKind[]) => a.length === b.length && a.every((x) => b.includes(x));
  const exact = PURPOSES.find((x) => x.category === category && links.length > 0 && same(x.links, links));
  if (exact) return exact;
  if (links.length > 0) {
    // a combination the choices do not name, for example an APM entry that is also used for logs: keep it as it is
    return { id: 'custom', label: `Custom: ${links.join(', ').replace('log_search', 'logs')}`, category, links };
  }
  return PURPOSES.find((x) => x.category === category && x.id !== 'apm-traces') ?? PURPOSES.find((x) => x.category === category) ?? PURPOSES[0];
}

/** The purposes a vendor can offer: log search always (an unknown vendor opens the tool), the others when its dialect has the links. */
export function purposesFor(vendor: string, dialects: DialectInfo[] | undefined): Purpose[] {
  const known = dialects?.find((d) => d.vendor === vendor || (d.aliases ?? []).includes(vendor));
  return PURPOSES.filter((x) => x.links.length === 0 || x.id === 'logs' || (known && x.links.every((k) => known.links.includes(k))));
}

export const CATEGORY_LABELS: Record<ToolCategory, string> = {
  logging: 'Log aggregator',
  apm: 'Monitoring (APM)',
  metrics: 'Metrics',
  tracing: 'Tracing',
  other: 'Dashboards / Other',
};

export const PRESETS: Array<{ name: string; vendor: string; category: ToolCategory }> = [
  { name: 'Splunk', vendor: 'splunk', category: 'logging' },
  { name: 'Datadog', vendor: 'datadog', category: 'apm' },
  { name: 'Grafana', vendor: 'grafana', category: 'other' },
  { name: 'Dynatrace', vendor: 'dynatrace', category: 'apm' },
  { name: 'Kibana (ELK)', vendor: 'elk', category: 'logging' },
  { name: 'AWS CloudWatch', vendor: 'cloudwatch', category: 'logging' },
];

export type AddressMode = 'same' | 'split' | 'per';

export interface ToolRow {
  key: string;
  id?: number;
  enabled: boolean;
  name: string;
  vendor: string;
  category: ToolCategory;
  /** The link kinds the tool produces; empty means the default of its category. */
  links?: LinkKind[];
  baseUrl: string;
  mode: AddressMode;
  /** Address per environment id ('per' mode); for 'split' the keys are 'prod' and 'nonprod'. */
  urls: Record<string, string>;
  template: string;
  status: string;
  /** The tool's metadata, kept so saving a row does not drop keys other parts of Flowark wrote. */
  metadata?: Record<string, unknown> | null;
}

export const isProd = (e: EnvironmentDto) => /prod/i.test(e.name) || /prod/i.test(e.label ?? '');

/** Rows for the wizard: the known tools first, then any other registered tool. */
export function buildRows(tools: ToolDto[], envs: EnvironmentDto[] = []): ToolRow[] {
  const used = new Set<number>();
  const rows: ToolRow[] = PRESETS.map((p) => {
    const found = tools.find((t) => t.name.toLowerCase() === p.name.toLowerCase() || t.vendor === p.vendor && !used.has(t.id));
    if (found) used.add(found.id);
    return toRow(p, found, envs);
  });
  tools.filter((t) => !used.has(t.id)).forEach((t) => rows.push(toRow({ name: t.name, vendor: t.vendor, category: t.category }, t, envs)));
  return rows;
}

/** Rows for the organization's own Tools tab: only tools that already exist, in the order given. */
export function buildExistingRows(tools: ToolDto[], envs: EnvironmentDto[] = []): ToolRow[] {
  return tools.map((t) => toRow({ name: t.name, vendor: t.vendor, category: t.category }, t, envs));
}

export function blankRow(key: string): ToolRow {
  return { key, enabled: true, name: '', vendor: 'custom', category: 'logging', links: [], baseUrl: '', mode: 'same', urls: {}, template: '', status: 'Not saved' };
}

/** Works out how a saved tool's addresses were entered, so reopening shows the same choice. */
export function modeOf(t: ToolDto | undefined, envs: EnvironmentDto[]): { mode: AddressMode; urls: Record<string, string> } {
  const own = Object.fromEntries((t?.environments ?? []).map((e) => [String(e.environmentId), e.baseUrl]));
  // The choice made on screen is stored with the tool; the addresses alone cannot tell "per environment" from
  // "production and non-production" when a product has only one production and one other environment.
  const chosen = t?.metadata?.addressMode;
  if (chosen === 'per') return { mode: 'per', urls: own };
  if (chosen === 'same') return { mode: 'same', urls: {} };
  const base = t?.baseUrl ?? t?.environments?.[0]?.baseUrl ?? '';
  const effective = (e: EnvironmentDto) => own[String(e.id)] ?? base;
  const differing = envs.filter((e) => own[String(e.id)] !== undefined && own[String(e.id)] !== base);
  if (Object.keys(own).length === 0 || differing.length === 0) return { mode: 'same', urls: {} };
  const prod = envs.filter(isProd);
  const other = envs.filter((e) => !isProd(e));
  const prodSet = new Set(prod.map(effective));
  const otherSet = new Set(other.map(effective));
  if (chosen !== 'split' && Object.keys(own).length === 0) return { mode: 'same', urls: {} };
  if (prod.length > 0 && other.length > 0 && prodSet.size === 1 && otherSet.size === 1) {
    return { mode: 'split', urls: { prod: [...prodSet][0], nonprod: [...otherSet][0] } };
  }
  return { mode: 'per', urls: own };
}

function toRow(p: { name: string; vendor: string; category: ToolCategory }, t: ToolDto | undefined, envs: EnvironmentDto[]): ToolRow {
  const { mode, urls } = modeOf(t, envs);
  return {
    key: t ? `t${t.id}` : `p-${p.vendor}-${p.name}`,
    id: t?.id,
    enabled: !!t,
    name: t?.name ?? p.name,
    vendor: t?.vendor ?? p.vendor,
    category: t?.category ?? p.category,
    links: t?.links ?? [],
    baseUrl: t?.baseUrl ?? t?.environments?.[0]?.baseUrl ?? '',
    mode,
    urls,
    template: t?.searchUrlTemplate ?? '',
    status: t ? 'Saved' : 'Off',
    metadata: t?.metadata ?? null,
  };
}

/** Per-environment addresses a row stands for; empty entries are left out so the default address applies. */
export function environmentUrls(row: ToolRow, envs: EnvironmentDto[]): Array<{ environmentId: number; baseUrl: string }> {
  if (row.mode === 'same') return [];
  const out: Array<{ environmentId: number; baseUrl: string }> = [];
  for (const e of envs) {
    const url = row.mode === 'split' ? (isProd(e) ? row.urls.prod : row.urls.nonprod) : row.urls[String(e.id)];
    if (url && url.trim()) out.push({ environmentId: e.id, baseUrl: url.trim() });
  }
  return out;
}

export const TOKENS = ['{{base_url}}', '{{correlation_id}}', '{{identifier_field}}', '{{index}}', '{{filters}}', '{{time_from}}', '{{time_to}}', '{{environment}}', '{{system_name}}'];

/** Sample values used for the live preview of a link template. */
export function previewTemplate(template: string, base: string): string {
  const sample: Record<string, string> = {
    base_url: base, correlation_id: 'PAY-20261027-4829', identifier_field: 'correlationId', index: 'payments',
    filters: 'index=payments ', time_from: '2026-10-27T14:00:00Z', time_to: '2026-10-27T14:30:00Z',
    environment: 'prod', system_name: 'payment-svc',
  };
  return template.replace(/\{\{([a-z_.]+)\}\}/g, (_, k: string) =>
    k === 'base_url' ? base : encodeURIComponent(sample[k] ?? `{{${k}}}`).replace(/%20/g, '+'));
}
