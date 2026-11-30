// Pure data shaping for the tool editor (table + per-tool configuration), shared by the Setup wizard's Tools step
// and the Organization's Tools tab. No JSX and no API calls here, so both callers can reuse it without a cycle.
import type { DialectExample, DialectInfo, EnvironmentDto, HostingInfo, LinkKind, ToolCategory, ToolDto } from '../api/types';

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

/**
 * The purpose a saved tool stands for. Always one of the six choices: the exact link set when it matches one, otherwise
 * the closest choice of its category (an APM entry that also traces is "APM and traces", an entry with only a log link is a log aggregator).
 */
export function purposeOf(category: ToolCategory, links: LinkKind[] = []): Purpose {
  const same = (a: LinkKind[], b: LinkKind[]) => a.length === b.length && a.every((x) => b.includes(x));
  const exact = PURPOSES.find((x) => x.category === category && links.length > 0 && same(x.links, links));
  if (exact) return exact;
  if (category === 'apm' && links.includes('trace')) return PURPOSES.find((x) => x.id === 'apm-traces')!;
  return PURPOSES.find((x) => x.category === category && x.id !== 'apm-traces') ?? PURPOSES[0];
}

/** The built-in dialect of a vendor key (or alias), when there is one. */
export function dialectOf(vendor: string, dialects: DialectInfo[] | undefined): DialectInfo | undefined {
  return dialects?.find((d) => d.vendor === vendor || (d.aliases ?? []).includes(vendor));
}

/**
 * How a tool is hosted, recognised from its address with the same rule the API uses to pick its links: the first
 * hosting (newest dialect file first) with a pattern found in the address, else the vendor's default hosting. Undefined
 * for a vendor whose links do not depend on hosting. A pattern the browser cannot compile is skipped.
 */
export function detectHosting(vendor: string, address: string, dialects: DialectInfo[] | undefined): HostingInfo | undefined {
  const hostings = dialectOf(vendor, dialects)?.hostings ?? [];
  const text = address.trim();
  const matches = (pattern: string) => {
    try {
      return new RegExp(pattern, 'i').test(text);
    } catch {
      return false;
    }
  };
  return (text ? hostings.find((h) => h.addressPatterns.some(matches)) : undefined) ?? hostings.find((h) => h.defaultHosting);
}

/** The example links to show for a tool: those of its detected hosting, else the vendor's own. */
export function examplesFor(vendor: string, address: string, dialects: DialectInfo[] | undefined): DialectExample[] {
  return detectHosting(vendor, address, dialects)?.examples ?? dialectOf(vendor, dialects)?.examples ?? [];
}

/**
 * The purposes a tool can be given. A built-in vendor offers log search and the kinds its dialect has links for; a
 * vendor Flowark does not know (custom) can be given any of the six, because its link comes from the template.
 */
export function purposesFor(vendor: string, dialects: DialectInfo[] | undefined): Purpose[] {
  const known = dialectOf(vendor, dialects);
  if (!known) return PURPOSES;
  return PURPOSES.filter((x) => x.links.length === 0 || x.id === 'logs' || x.links.every((k) => known.links.includes(k)));
}

/** A link template to start from for a vendor without a built-in dialect, by what the tool is for. */
export function defaultTemplate(purposeId: string): string {
  switch (purposeId) {
    case 'logs': return '{{base_url}}/search?q={{correlation_id}}';
    case 'apm': return '{{base_url}}/services/{{system_name}}';
    case 'apm-traces': return '{{base_url}}/services/{{system_name}}?trace={{correlation_id}}';
    case 'traces': return '{{base_url}}/traces?q={{correlation_id}}';
    default: return '{{base_url}}';
  }
}

/** Every template this editor would have filled in itself, so a changed purpose may replace one but never the user's own. */
const generatedTemplates = new Set(PURPOSES.map((x) => defaultTemplate(x.id)));
export const isGeneratedTemplate = (t: string) => !t.trim() || generatedTemplates.has(t.trim());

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
  /** A saved tool is read only until Edit is pressed on its row; a tool that is not saved yet is always editable. */
  editing?: boolean;
}

export const isEditable = (r: ToolRow) => !r.id || !!r.editing;

export const KIND_LABELS: Record<LinkKind, string> = {
  log_search: 'Log search', service: 'Service health', trace: 'Trace', problems: 'Problems',
};

/** An example link of a dialect, rebuilt on the address the user entered (the example's own address when none is entered yet). */
export function exampleUrl(example: DialectExample, address: string): string {
  const base = address.trim().replace(/\/+$/, '');
  if (!base || !example.url.startsWith(example.address)) return example.url;
  return base + example.url.slice(example.address.replace(/\/+$/, '').length);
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
  return { key, enabled: true, name: '', vendor: 'custom', category: 'logging', links: ['log_search'], baseUrl: '', mode: 'same', urls: {}, template: defaultTemplate('logs'), status: 'Not saved' };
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
