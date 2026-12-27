// Mock build only (vite --mode mock): answers the app's /api/v1 calls in the browser from data recorded from the real
// API (scripts/record-mock-data.mjs), so every screen works without a backend. Edits are kept in memory until reload.
import recorded from './recorded.json';
import { CLOUD_PROVIDERS, DEPLOYMENT_MODELS, ENTRY_TYPES, HTTP_METHODS, LEGACY_PLATFORM_TYPES, PLATFORM_TYPES, PROTOCOLS } from '../api/types';

type Json = Record<string, unknown>;
type Recorded = { status: number; body: unknown };
type Store = {
  gets: Record<string, unknown>; investigations: Record<string, Recorded>; contexts: Record<string, Recorded>;
  attributes: Record<string, Recorded>; detects: Record<string, unknown>;
};

const data: Store = JSON.parse(JSON.stringify(recorded));
const IDENTIFIER: string = (recorded as { identifier: string }).identifier;
let nextId = 10_000;

// ---- organizations (mock only: the recorded data predates organizations, so one default is synthesised from the
// recorded products' own environments, tools and platforms, de-duplicated by name as the real migration would do). ----
const DEFAULT_ORG_ID = 1;
type Kind = 'environments' | 'tools' | 'platforms';
let orgs: Json[] = [{ id: DEFAULT_ORG_ID, name: 'Default organization', description: null, metadata: {} }];
let nextOrgId = 2;
// Items added straight to the default organization (not through a product): no product uses them yet, so they cannot
// be derived from the recorded products' own lists the way the others are.
let extraDefault: Record<Kind, Json[]> = { environments: [], tools: [], platforms: [] };

/** The recorded Stripe platform is the one platform that belongs to a single product, so the mock shows both kinds. */
function markPrivatePlatforms() {
  list<Json>('/products/1/platforms').forEach((pl) => { if (pl.name === 'Stripe') pl.ownerProductId = 1; });
}

/** One more recorded product with its own organization (app mock only, see src/design/prompts/api.ts). It is listed first. */
export function addRecordedProduct(extra: { organization: unknown } & Partial<Store>) {
  const own = JSON.parse(JSON.stringify(extra)) as { organization: Json } & Store;
  const [product] = own.gets['/products'] as Json[];
  const products = [product, ...list<Json>('/products')];
  Object.assign(data.gets, own.gets, { '/products': products });
  (['investigations', 'contexts', 'attributes'] as const).forEach((k) => Object.assign(data[k], own[k]));
  const orgId = own.organization.id as number;
  orgs.push(own.organization);
  nextOrgId = Math.max(nextOrgId, orgId + 1);
  (['environments', 'tools', 'platforms'] as const).forEach((kind) => {
    data.gets[`/organizations/${orgId}/${kind}`] = (own.gets[`/products/${product.id}/${kind}`] as Json[]).map((x) => ({ ...x, organizationId: orgId, productIds: [product.id] }));
  });
  return product;
}

/** Calls the designed screens make and the real API does not have yet; asked before the recorded data. */
type Extra = (method: string, path: string, body: Json) => Response | undefined;
let extraRoutes: Extra | undefined;
export const setExtraRoutes = (extra?: Extra) => { extraRoutes = extra; };

function productKeys(): string[] {
  return (list<Json>('/products')).map((pr) => `/products/${pr.id}`);
}

const orgOf = (productId: number) => (list<Json>('/products').find((pr) => pr.id === productId)?.organizationId as number | undefined) ?? DEFAULT_ORG_ID;

/** Every environment, tool or shared platform named across the default organization's products, one row per distinct
 * (case-insensitive) name, plus any added straight to the organization. Other organizations keep their own lists. */
function orgItems(kind: Kind, orgId = DEFAULT_ORG_ID): Json[] {
  if (orgId !== DEFAULT_ORG_ID) return list<Json>(`/organizations/${orgId}/${kind}`);
  const byName = new Map<string, Json>();
  const productIds = new Map<string, Set<number>>();
  productKeys().forEach((p) => {
    const productId = Number(p.split('/').pop());
    if (orgOf(productId) !== DEFAULT_ORG_ID) return;
    list<Json>(`${p}/${kind}`).filter((item) => kind !== 'platforms' || item.ownerProductId == null).forEach((item) => {
      const key = String(item.name).toLowerCase();
      if (!byName.has(key)) byName.set(key, { ...item, organizationId: DEFAULT_ORG_ID });
      if (!productIds.has(key)) productIds.set(key, new Set());
      productIds.get(key)!.add(productId);
    });
  });
  extraDefault[kind].forEach((item) => {
    const key = String(item.name).toLowerCase();
    if (!byName.has(key)) { byName.set(key, { organizationId: DEFAULT_ORG_ID, ...item }); productIds.set(key, new Set()); }
  });
  return [...byName.entries()].map(([key, item]) => ({ ...item, productIds: [...(productIds.get(key) ?? [])].sort((a, b) => a - b) }));
}

function organizationDto(org: Json): Json {
  const id = org.id as number;
  const products = list<Json>('/products').filter((pr) => ((pr.organizationId as number | undefined) ?? DEFAULT_ORG_ID) === id);
  return {
    ...org, productCount: products.length, environmentCount: orgItems('environments', id).length,
    toolCount: orgItems('tools', id).length, platformCount: orgItems('platforms', id).length,
  };
}

function scopeDto(productId: number): Json {
  const p = `/products/${productId}`;
  const orgId = orgOf(productId);
  const own = (kind: Kind) => new Set(list<Json>(`${p}/${kind}`).map((x) => String(x.name).toLowerCase()));
  const scoped = (kind: Kind) => {
    const used = own(kind);
    return orgItems(kind, orgId).map((item) => ({
      id: item.id, name: item.name, used: used.has(String(item.name).toLowerCase()),
      attributes: (list<Json>(`${p}/${kind}`).find((x) => String(x.name).toLowerCase() === String(item.name).toLowerCase())?.productAttributes as unknown[] | undefined) ?? (kind === 'platforms' ? [] : item.attributes ?? []),
      productCount: ((item.productIds as number[] | undefined) ?? []).length,
    }));
  };
  const privatePlatforms = list<Json>(`${p}/platforms`).filter((x) => x.ownerProductId === productId)
    .map((x) => ({ id: x.id, name: x.name, used: true, attributes: [], productCount: 1, privateToProduct: true }));
  return {
    productId, organizationId: orgId, environments: scoped('environments'), tools: scoped('tools'),
    platforms: [...scoped('platforms'), ...privatePlatforms],
  };
}

const reply = (body: unknown, status = 200) =>
  body === undefined || status === 204
    ? new Response(null, { status: 204 })
    : new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
const error = (status: number, message: string) => reply({ timestamp: new Date().toISOString(), status, error: 'Mock', message, details: [] }, status);

const list = <T = Json>(key: string): T[] => (data.gets[key] ?? []) as T[];
const page = (key: string): Json[] => ((data.gets[key] as { content?: Json[] })?.content ?? []);
const asPage = (content: Json[], query: URLSearchParams) => {
  const size = Number(query.get('size') ?? 200);
  const number = Number(query.get('page') ?? 0);
  const slice = content.slice(number * size, number * size + size);
  return { content: slice, totalElements: content.length, totalPages: Math.max(1, Math.ceil(content.length / size)), number, size };
};
const byId = (items: Json[], id: number) => items.find((x) => x.id === id);
markPrivatePlatforms();

function systemDto(p: string, body: Json, id: number, existing?: Json): Json {
  const platform = byId(list(`${p}/platforms`), Number(body.platformId)) as Json | undefined;
  const envIds = (platform?.environmentIds as number[] | undefined)?.length ? platform!.environmentIds : list(`${p}/environments`).map((e) => e.id);
  const own = (body.environmentIds as number[] | undefined) ?? [];
  return { ...(existing ?? {}), ...body, id, platformName: platform?.name, ownEnvironmentIds: own, environmentIds: own.length ? own : envIds, workflows: existing?.workflows ?? [] };
}

function workflowDetail(p: string, body: Json, id: number, existing?: Json): Json {
  const systems = page(`${p}/systems`);
  const name = (sid: unknown) => systems.find((s) => s.id === sid)?.name as string | undefined;
  const type = (sid: unknown) => systems.find((s) => s.id === sid)?.type;
  const entry = body.entryPoint as Json;
  return {
    ...(existing ?? {}), ...body, id,
    entrySystemName: name(entry.systemId),
    systems: (body.systemIds as number[]).map((sid) => ({ systemId: sid, name: name(sid), type: type(sid) })),
    connections: ((body.connections as Json[]) ?? []).map((c, i) => ({ ...c, id: id * 100 + i, fromSystemName: name(c.fromSystemId), toSystemName: name(c.toSystemId) })),
  };
}

function saveWorkflow(p: string, detail: Json) {
  data.gets[`${p}/workflows/${detail.id}`] = detail;
  const summary = { id: detail.id, name: detail.name, description: detail.description, entryPoint: detail.entryPoint, entrySystemName: detail.entrySystemName,
    favorite: detail.favorite ?? false, tags: detail.tags ?? [], systemCount: (detail.systems as Json[]).length, connectionCount: (detail.connections as Json[]).length };
  const all = page(`${p}/workflows`);
  const i = all.findIndex((w) => w.id === detail.id);
  if (i >= 0) all[i] = { ...all[i], ...summary }; else all.push(summary);
  data.gets[`${p}/workflows`] = { content: all.sort((a, b) => String(a.name).localeCompare(String(b.name))) };
  data.gets[`${p}/workflows/${detail.id}/topology`] = {
    workflowId: detail.id, workflowName: detail.name,
    nodes: (detail.systems as Json[]).map((s) => ({ systemId: s.systemId, name: s.name, type: s.type, entryPoint: s.systemId === (detail.entryPoint as Json).systemId })),
    edges: (detail.connections as Json[]).map((c) => ({ connectionId: c.id, fromSystemId: c.fromSystemId, toSystemId: c.toSystemId, protocol: c.protocol, mode: c.mode ?? 'sync', label: c.label, hasCorrelationMapping: !!c.correlationMapping })),
  };
  // keep "workflows per system" in step
  page(`${p}/systems`).forEach((s) => {
    const refs = ((s.workflows as Json[]) ?? []).filter((w) => w.id !== detail.id);
    if ((detail.systems as Json[]).some((x) => x.systemId === s.id)) refs.push({ id: detail.id, name: detail.name });
    s.workflows = refs;
  });
}

/** One workflow in the import format (names instead of ids), with everything its calls carry. */
function definitionOf(p: string, detail: Json): Json {
  const systems = page(`${p}/systems`);
  const envs = list<Json>(`${p}/environments`);
  const name = (sid: unknown) => String(systems.find((s) => s.id === sid)?.name ?? sid);
  const entry = detail.entryPoint as Json;
  return {
    name: detail.name,
    ...(detail.description ? { description: detail.description } : {}),
    entryPoint: strip({ system: name(entry.systemId), type: entry.type ?? 'http', method: entry.method ?? undefined, endpoint: entry.endpoint }),
    ...((detail.tags as string[] | undefined)?.length ? { tags: detail.tags } : {}),
    systems: (detail.systems as Json[]).map((x) => name(x.systemId)),
    connections: ((detail.connections as Json[]) ?? []).map((c) => ({
      from: name(c.fromSystemId), to: name(c.toSystemId), protocol: c.protocol, mode: c.mode ?? 'sync',
      ...(c.label ? { label: c.label } : {}),
      ...(c.request ? { request: c.request } : {}),
      ...(c.response ? { response: c.response } : {}),
      ...(c.correlationMapping ? { correlationMapping: c.correlationMapping } : {}),
      ...(c.logHints ? { logHints: c.logHints } : {}),
      ...((c.environmentIds as number[] | undefined)?.length
        ? { environments: (c.environmentIds as number[]).map((id) => String(envs.find((e) => e.id === id)?.name ?? id)) } : {}),
    })),
    ...((detail.attributes as Json[] | undefined)?.length ? { attributes: attrsToJson(detail.attributes, list<Json>(`${p}/tools`)) } : {}),
    ...((detail.dashboards as Json[] | undefined)?.length ? { dashboards: dashToJson(detail.dashboards, list<Json>(`${p}/tools`), envs) } : {}),
    ...(detail.metadata && Object.keys(detail.metadata as Json).length ? { metadata: detail.metadata } : {}),
  };
}

// ---------------------------------------------------------------- JSON definitions (Upload JSON / Edit as JSON)
// One engine for organization platforms, a product's private platforms, systems and workflows. Each item has a
// deterministic JSON form (fixed key order, names instead of ids); uploads accept one object or a list and upsert by
// name; Edit as JSON replaces one item by id. Everything is checked (schema-like rules plus references) before any
// change, and saving goes through the normal routes so the same rules apply.

interface DefKind {
  label: string;
  items(): Json[];
  toJson(x: Json): Json;
  allowed: string[];
  check(def: Json, at: string, errors: string[]): void;
  missingSystems?(def: Json): string[];
  /** Why this name cannot be written here, if it cannot (for example an organization platform from a product). */
  reserved?(name: string): string | null;
  save(def: Json, existing: Json | undefined, opts: Json): Response;
  diff?(before: Json, after: Json): string[];
  /** Sync mode: why this item cannot be deleted, if it cannot. */
  blocked?(x: Json): string | null;
  /** Sync mode: deletes the item through the normal route. */
  remove(x: Json): Response;
}

const lower = (x: unknown) => String(x ?? '').toLowerCase();
const named = (items: Json[], name: unknown) => items.find((x) => lower(x.name) === lower(name));
const strip = <T extends Json>(o: T): T => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== undefined && v !== null && v !== '')) as T;

function attrsToJson(entries: unknown, tools: Json[]): Json[] {
  return ((entries as Json[]) ?? []).map((e) => strip({ type: e.type, tool: e.toolId ? tools.find((t) => t.id === e.toolId)?.name : e.tool, fields: e.fields ?? [] }));
}
function attrsFromJson(entries: unknown, tools: Json[]): Json[] {
  return ((entries as Json[]) ?? []).map(({ tool, ...e }) => strip({ ...e, toolId: tool ? named(tools, tool)?.id : undefined }));
}
function dashToJson(entries: unknown, tools: Json[], envs: Json[]): Json[] {
  return ((entries as Json[]) ?? []).map((d) => strip({
    name: d.name, url: d.url, description: d.description,
    tool: d.toolId ? tools.find((t) => t.id === d.toolId)?.name : d.tool,
    environment: d.environmentId ? envs.find((e) => e.id === d.environmentId)?.name : d.environment,
  }));
}
function dashFromJson(entries: unknown, tools: Json[], envs: Json[]): Json[] {
  return ((entries as Json[]) ?? []).map(({ tool, environment, ...d }) => strip({ ...d, toolId: tool ? named(tools, tool)?.id : undefined, environmentId: environment ? named(envs, environment)?.id : undefined }));
}

/** Rules every kind shares: object, known fields only, name present, references by name exist. */
function common(def: Json, at: string, errors: string[], allowed: string[]) {
  if (!def || typeof def !== 'object' || Array.isArray(def)) { errors.push(`${at}: must be a JSON object`); return false; }
  Object.keys(def).filter((k) => !allowed.includes(k)).forEach((k) => errors.push(`${at}: unknown field '${k}' (allowed: ${allowed.join(', ')})`));
  if (typeof def.name !== 'string' || !def.name.trim()) errors.push(`${at}: 'name' is required and must be text`);
  return true;
}
function oneOf(def: Json, field: string, values: readonly string[], at: string, errors: string[], required = false) {
  const v = def[field];
  if (v === undefined || v === null) { if (required) errors.push(`${at}: '${field}' is required (one of ${values.join(', ')})`); return; }
  if (!values.includes(String(v))) errors.push(`${at}: '${field}' must be one of ${values.join(', ')}, not '${v}'`);
}
function namesExist(def: Json, field: string, pool: Json[], what: string, at: string, errors: string[]) {
  const v = def[field];
  if (v === undefined) return;
  if (!Array.isArray(v)) { errors.push(`${at}: '${field}' must be a list of ${what} names`); return; }
  v.forEach((n) => { if (!named(pool, n)) errors.push(`${at}: unknown ${what} '${n}' in '${field}' (known: ${pool.map((x) => x.name).join(', ') || 'none'})`); });
}
function refsInEntries(def: Json, tools: Json[], envs: Json[], at: string, errors: string[]) {
  ['attributes', 'dashboards'].forEach((f) => {
    const v = def[f];
    if (v === undefined) return;
    if (!Array.isArray(v)) { errors.push(`${at}: '${f}' must be a list`); return; }
    (v as Json[]).forEach((e, i) => {
      if (e.tool && !named(tools, e.tool)) errors.push(`${at}: ${f}[${i}] uses unknown tool '${e.tool}'`);
      if (e.environment && !named(envs, e.environment)) errors.push(`${at}: ${f}[${i}] uses unknown environment '${e.environment}'`);
      if (f === 'dashboards' && (!e.name || !/^https?:\/\//.test(String(e.url ?? '')))) errors.push(`${at}: dashboards[${i}] needs a name and an http(s) url`);
    });
  });
  if (def.metadata !== undefined && (typeof def.metadata !== 'object' || Array.isArray(def.metadata))) errors.push(`${at}: 'metadata' must be an object`);
}

function platformKind(items: () => Json[], envs: () => Json[], tools: () => Json[], save: DefKind['save'], reserved: DefKind['reserved'], remove: DefKind['remove'], blocked: DefKind['blocked']): DefKind {
  const allowed = ['name', 'description', 'deploymentModel', 'provider', 'type', 'locations', 'environments', 'attributes', 'dashboards', 'metadata'];
  return {
    label: 'Platform', items, allowed, reserved, save, remove, blocked,
    toJson: (x) => strip({
      name: x.name, description: x.description, deploymentModel: x.deploymentModel, provider: x.provider, type: x.type,
      locations: ((x.locations as Json[]) ?? []).map((l) => strip({ name: l.name, label: l.label, default: l.default || undefined })),
      environments: ((x.environmentIds as number[]) ?? []).map((id) => envs().find((e) => e.id === id)?.name ?? id),
      attributes: attrsToJson(x.attributes, tools()), dashboards: dashToJson(x.dashboards, tools(), envs()), metadata: x.metadata ?? {},
    }),
    check: (def, at, errors) => {
      if (!common(def, at, errors, allowed)) return;
      oneOf(def, 'deploymentModel', DEPLOYMENT_MODELS, at, errors, true);
      oneOf(def, 'provider', CLOUD_PROVIDERS, at, errors);
      oneOf({ ...def, type: currentPlatformType(def.type) }, 'type', PLATFORM_TYPES, at, errors);
      if (def.locations !== undefined && (!Array.isArray(def.locations) || (def.locations as Json[]).some((l) => !l?.name))) errors.push(`${at}: 'locations' must be a list of { name, label?, default? }`);
      if (Array.isArray(def.locations) && (def.locations as Json[]).filter((l) => l.default).length > 1) errors.push(`${at}: only one location can be the default`);
      namesExist(def, 'environments', envs(), 'environment', at, errors);
      refsInEntries(def, tools(), envs(), at, errors);
    },
  };
}
/** Version 1 platform types (eks, lambda...) are accepted like the real API and stored as their kind. */
function currentPlatformType(type: unknown): unknown {
  return typeof type === 'string' ? LEGACY_PLATFORM_TYPES[type.trim().toLowerCase()] ?? type : type;
}
function platformBody(def: Json, envs: Json[], tools: Json[]): Json {
  return strip({
    name: String(def.name).trim(), description: def.description, deploymentModel: def.deploymentModel,
    provider: def.deploymentModel === 'cloud' ? def.provider : undefined, type: currentPlatformType(def.type),
    locations: (def.locations as Json[]) ?? [],
    environmentIds: ((def.environments as string[]) ?? []).map((n) => named(envs, n)?.id),
    attributes: attrsFromJson(def.attributes, tools), dashboards: dashFromJson(def.dashboards, tools, envs), metadata: def.metadata ?? {},
  });
}

function systemKind(p: string): DefKind {
  const envs = () => list<Json>(`${p}/environments`);
  const tools = () => list<Json>(`${p}/tools`);
  const platforms = () => list<Json>(`${p}/platforms`);
  const allowed = ['name', 'description', 'type', 'platform', 'environments', 'excludedTools', 'attributes', 'dashboards', 'metadata'];
  return {
    label: 'System', items: () => page(`${p}/systems`), allowed,
    remove: (x) => route('DELETE', `${p}/systems/${x.id}`, new URLSearchParams(), {}),
    blocked: (x) => (((x.workflows as Json[]) ?? []).length ? `system '${x.name}' is used by workflow(s) ${((x.workflows as Json[]) ?? []).map((w) => w.name).join(', ')}, so sync cannot delete it` : null),
    toJson: (x) => strip({
      name: x.name, description: x.description, type: x.type,
      platform: platforms().find((pl) => pl.id === x.platformId)?.name ?? x.platformName,
      environments: ((x.ownEnvironmentIds as number[]) ?? []).length ? (x.ownEnvironmentIds as number[]).map((id) => envs().find((e) => e.id === id)?.name ?? id) : undefined,
      excludedTools: ((x.excludedToolIds as number[]) ?? []).length ? (x.excludedToolIds as number[]).map((id) => tools().find((t) => t.id === id)?.name ?? id) : undefined,
      attributes: attrsToJson(x.attributes, tools()), dashboards: dashToJson(x.dashboards, tools(), envs()), metadata: x.metadata ?? {},
    }),
    check: (def, at, errors) => {
      if (!common(def, at, errors, allowed)) return;
      if (typeof def.type !== 'string' || !def.type.trim()) errors.push(`${at}: 'type' is required (for example application, database, messaging)`);
      if (!def.platform) errors.push(`${at}: 'platform' is required (the name of a platform this product uses)`);
      else if (!named(platforms(), def.platform)) errors.push(`${at}: unknown platform '${def.platform}' (this product uses: ${platforms().map((x) => x.name).join(', ')})`);
      namesExist(def, 'environments', envs(), 'environment', at, errors);
      namesExist(def, 'excludedTools', tools(), 'tool', at, errors);
      refsInEntries(def, tools(), envs(), at, errors);
    },
    save: (def, existing) => {
      const body = strip({
        name: String(def.name).trim(), description: def.description, type: def.type,
        platformId: named(platforms(), def.platform)?.id,
        environmentIds: ((def.environments as string[]) ?? []).length ? (def.environments as string[]).map((n) => named(envs(), n)?.id) : undefined,
        excludedToolIds: ((def.excludedTools as string[]) ?? []).map((n) => named(tools(), n)?.id),
        attributes: attrsFromJson(def.attributes, tools()), dashboards: dashFromJson(def.dashboards, tools(), envs()), metadata: def.metadata ?? {},
      });
      return existing ? route('PUT', `${p}/systems/${existing.id}`, new URLSearchParams(), body) : route('POST', `${p}/systems`, new URLSearchParams(), body);
    },
  };
}

function workflowKind(p: string): DefKind {
  const systems = () => page(`${p}/systems`);
  const envs = () => list<Json>(`${p}/environments`);
  const allowed = ['name', 'description', 'entryPoint', 'tags', 'favorite', 'systems', 'connections', 'attributes', 'dashboards', 'metadata'];
  const tools = () => list<Json>(`${p}/tools`);
  const call = (c: Json) => `${c.from} → ${c.to} (${c.protocol}${c.label ? ` ${c.label}` : ''})`;
  const pair = (c: Json) => `${lower(c.from)}>${lower(c.to)}`;
  return {
    label: 'Workflow', allowed,
    remove: (x) => route('DELETE', `${p}/workflows/${x.id}`, new URLSearchParams(), {}),
    items: () => page(`${p}/workflows`).map((w) => (data.gets[`${p}/workflows/${w.id}`] as Json) ?? w),
    toJson: (x) => definitionOf(p, x),
    check: (def, at, errors) => {
      if (!common(def, at, errors, allowed)) return;
      const sys = Array.isArray(def.systems) ? (def.systems as unknown[]).map(String) : [];
      if (!Array.isArray(def.systems) || sys.length === 0) errors.push(`${at}: 'systems' must list at least one system name`);
      const entry = def.entryPoint as Json | undefined;
      if (!entry || !entry.system) errors.push(`${at}: 'entryPoint.system' is required`);
      else if (!sys.some((x) => lower(x) === lower(entry.system))) errors.push(`${at}: entry system '${entry.system}' must be listed in 'systems'`);
      if (entry?.type !== undefined) oneOf(entry, 'type', ENTRY_TYPES.map((t) => t.value), `${at} entryPoint`, errors);
      const http = (entry?.type ?? 'http') === 'http';
      if (entry && http && entry.method === undefined) errors.push(`${at}: an http entry point needs a 'method'`);
      if (entry && !http && entry.method !== undefined) errors.push(`${at}: only http entry points have a 'method'; this one is ${entry.type}`);
      if (entry?.method !== undefined) oneOf(entry, 'method', HTTP_METHODS, `${at} entryPoint`, errors);
      if (def.connections !== undefined && !Array.isArray(def.connections)) errors.push(`${at}: 'connections' must be a list`);
      ((def.connections as Json[]) ?? []).forEach((c, i) => {
        const where = `${at} connections[${i}]`;
        if (!c.protocol) errors.push(`${where} (${c.from} → ${c.to}): 'protocol' is required`);
        else oneOf(c, 'protocol', PROTOCOLS, where, errors);
        if (c.mode !== undefined) oneOf(c, 'mode', ['sync', 'async'], where, errors);
        [c.from, c.to].forEach((end) => { if (!sys.some((x) => lower(x) === lower(end))) errors.push(`${where}: '${end}' is not in 'systems'`); });
        ((c.environments as string[]) ?? []).forEach((n) => { if (!named(envs(), n)) errors.push(`${where}: unknown environment '${n}'`); });
      });
      refsInEntries(def, tools(), envs(), at, errors);
    },
    missingSystems: (def) => ((def.systems as string[]) ?? []).filter((n) => !named(systems(), n)),
    diff: (before, after) => {
      const oldSys = ((before.systems as string[]) ?? []).map(lower);
      const newSys = ((after.systems as string[]) ?? []);
      const oldCalls = (before.connections as Json[]) ?? [];
      const newCalls = (after.connections as Json[]) ?? [];
      return [
        ...newSys.filter((x) => !oldSys.includes(lower(x))).map((x) => `system added: ${x}`),
        ...((before.systems as string[]) ?? []).filter((x) => !newSys.some((y) => lower(y) === lower(x))).map((x) => `system removed: ${x}`),
        ...newCalls.filter((c) => !oldCalls.some((o) => pair(o) === pair(c))).map((c) => `call added: ${call(c)}`),
        ...oldCalls.filter((o) => !newCalls.some((c) => pair(o) === pair(c))).map((c) => `call removed: ${call(c)}`),
        ...newCalls.filter((c) => oldCalls.some((o) => pair(o) === pair(c) && JSON.stringify(o) !== JSON.stringify(c))).map((c) => `call changed: ${call(c)}`),
        ...['name', 'description', 'entryPoint', 'tags', 'attributes', 'dashboards', 'metadata'].filter((k) => JSON.stringify(before[k] ?? null) !== JSON.stringify(after[k] ?? null)).map((k) => `${k} changed`),
      ];
    },
    save: (def, existing, opts) => {
      ((def.systems as string[]) ?? []).filter((n) => !named(systems(), n)).forEach((n) => page(`${p}/systems`).push(systemDto(p, {
        name: n, type: 'application', platformId: opts.platformId ?? (list<Json>(`${p}/platforms`)[0] ?? {}).id, metadata: { needsReview: true },
      }, nextId++)));
      const idOf = (n: unknown) => named(systems(), n)?.id as number;
      const entry = def.entryPoint as Json;
      const body = {
        name: String(def.name).trim(), description: def.description, tags: def.tags ?? existing?.tags ?? [], favorite: def.favorite ?? existing?.favorite ?? false,
        entryPoint: strip({ systemId: idOf(entry.system), type: entry.type ?? 'http', method: (entry.type ?? 'http') === 'http' ? entry.method : undefined, endpoint: entry.endpoint ?? '/' }),
        systemIds: (def.systems as string[]).map(idOf),
        attributes: attrsFromJson(def.attributes, tools()), dashboards: dashFromJson(def.dashboards, tools(), envs()), metadata: def.metadata ?? {},
        connections: ((def.connections as Json[]) ?? []).map(({ from, to, environments, ...c }) => strip({
          ...c, mode: c.mode ?? 'sync', fromSystemId: idOf(from), toSystemId: idOf(to),
          environmentIds: environments ? (environments as string[]).map((n) => named(envs(), n)?.id) : undefined,
        })),
      };
      return existing ? route('PUT', `${p}/workflows/${existing.id}`, new URLSearchParams(), body) : route('POST', `${p}/workflows`, new URLSearchParams(), body);
    },
  };
}

function productPlatformKind(p: string, productId: number): DefKind {
  const envs = () => list<Json>(`${p}/environments`);
  const tools = () => list<Json>(`${p}/tools`);
  const shared = () => orgItems('platforms', orgOf(productId));
  return platformKind(
    () => list<Json>(`${p}/platforms`).filter((x) => x.ownerProductId != null), envs, tools,
    (def, existing) => {
      const body = platformBody(def, envs(), tools());
      return existing ? route('PUT', `${p}/platforms/${existing.id}`, new URLSearchParams(), body) : route('POST', `${p}/platforms`, new URLSearchParams(), body);
    },
    (name) => (named(shared(), name) ? `'${name}' is an organization platform: it can only be changed in Organizations → Platforms. Use another name for a private platform.` : null),
    (x) => route('DELETE', `${p}/platforms/${x.id}`, new URLSearchParams(), {}),
    (x) => {
      const using = page(`${p}/systems`).filter((sy) => sy.platformId === x.id).map((sy) => sy.name);
      return using.length ? `platform '${x.name}' runs system(s) ${using.join(', ')}, so sync cannot delete it` : null;
    },
  );
}

function orgPlatformKind(orgId: number): DefKind {
  const envs = () => orgItems('environments', orgId);
  const tools = () => orgItems('tools', orgId);
  return platformKind(
    () => orgItems('platforms', orgId), envs, tools,
    (def, existing) => {
      const body = platformBody(def, envs(), tools());
      return existing ? route('PUT', `/organizations/${orgId}/platforms/${existing.id}`, new URLSearchParams(), body) : route('POST', `/organizations/${orgId}/platforms`, new URLSearchParams(), body);
    },
    (name) => (productKeys().some((pk) => list<Json>(`${pk}/platforms`).some((x) => x.ownerProductId != null && lower(x.name) === lower(name)))
      ? `'${name}' is already a product's private platform. Use another name.` : null),
    (x) => route('DELETE', `/organizations/${orgId}/platforms/${x.id}`, new URLSearchParams(), {}),
    (x) => {
      const ids = (x.productIds as number[]) ?? [];
      const names = ids.map((pid) => list<Json>('/products').find((pr) => pr.id === pid)?.name ?? pid);
      return ids.length ? `platform '${x.name}' is used by product(s) ${names.join(', ')}, so sync cannot delete it` : null;
    },
  );
}

interface Preview { valid: boolean; errors: string[]; items: Array<{ name: string; action: 'create' | 'update' | 'unchanged' | 'delete'; changes: string[] }>; missingSystems: string[] }

/** Checks content against a kind. With `targetId`, the content is one object that replaces that item (renames allowed). */
function previewOf(kind: DefKind, content: unknown, targetId?: number, mode = 'merge'): { preview: Preview; defs: Json[]; targets: Array<Json | undefined>; deletes: Json[] } {
  const empty = (msg: string) => ({ preview: { valid: false, errors: [msg], items: [], missingSystems: [] }, defs: [], targets: [], deletes: [] });
  let parsed: unknown;
  try { parsed = JSON.parse(String(content ?? '')); } catch (e) { return empty(`The content is not valid JSON: ${(e as Error).message}`); }
  const items = kind.items();
  const target = targetId !== undefined ? items.find((x) => x.id === targetId) : undefined;
  if (targetId !== undefined && !target) return empty(`${kind.label} ${targetId} was not found`);
  if (targetId !== undefined && Array.isArray(parsed)) return empty(`Edit as JSON takes one ${kind.label.toLowerCase()} object, not a list`);
  const defs = (Array.isArray(parsed) ? parsed : [parsed]) as Json[];
  if (defs.length === 0) return empty('The list is empty');
  const errors: string[] = [];
  const seen = new Set<string>();
  const targets = defs.map((def, i) => {
    const at = defs.length > 1 ? `[${i}] ${def?.name ?? ''}`.trim() : String(def?.name ?? kind.label);
    kind.check(def, at, errors);
    const name = lower(def?.name);
    if (seen.has(name)) errors.push(`${at}: the name appears more than once in the upload`);
    seen.add(name);
    const why = def?.name ? kind.reserved?.(String(def.name)) : null;
    if (why) errors.push(`${at}: ${why}`);
    if (target) {
      const clash = items.find((x) => x.id !== target.id && lower(x.name) === name);
      if (clash) errors.push(`${at}: another ${kind.label.toLowerCase()} is already named '${def.name}'`);
      return target;
    }
    return named(items, def?.name);
  });
  const rows = defs.map((def, i) => {
    const existing = targets[i];
    if (!existing) return { name: String(def?.name ?? `item ${i + 1}`), action: 'create' as const, changes: [] };
    const before = kind.toJson(existing);
    const changes = kind.diff ? kind.diff(before, def) : [...new Set([...Object.keys(before), ...Object.keys(def ?? {})])]
      .filter((k) => JSON.stringify(before[k] ?? null) !== JSON.stringify(def?.[k] ?? null)).map((k) => `${k} changed`);
    return { name: String(def?.name), action: changes.length ? 'update' as const : 'unchanged' as const, changes };
  });
  const missingSystems = [...new Set(defs.flatMap((d) => (kind.missingSystems && d && typeof d === 'object' ? kind.missingSystems(d) : [])))];
  // sync: what the document does not mention is deleted (never for Edit as JSON, which is one item)
  const deletes = targetId === undefined && mode === 'sync' ? items.filter((x) => !defs.some((d) => lower(d?.name) === lower(x.name))) : [];
  deletes.forEach((x) => { const why = kind.blocked?.(x); if (why) errors.push(`${x.name}: ${why}`); });
  const all = [...rows, ...deletes.map((x) => ({ name: String(x.name), action: 'delete' as const, changes: ['not in the document'] }))];
  return { preview: { valid: errors.length === 0, errors, items: all, missingSystems }, defs, targets, deletes };
}

function definitionRoute(kind: DefKind, method: string, idPart: string | undefined, validate: boolean, body: Json): Response {
  const id = idPart ? Number(idPart) : undefined;
  if (method === 'GET' && id !== undefined) {
    const item = kind.items().find((x) => x.id === id);
    return item ? reply(kind.toJson(item)) : error(404, `${kind.label} ${id} was not found, or it cannot be edited as JSON here`);
  }
  if (method === 'GET') return reply(kind.items().map(kind.toJson));
  const mode = body.mode === 'sync' ? 'sync' : 'merge';
  const { preview, defs, targets, deletes } = previewOf(kind, body.content, id, mode);
  if (validate || body.dryRun) return reply({ ...preview, mode, dryRun: !!body.dryRun });
  if (deletes.length && !body.prune) {
    return reply({ timestamp: new Date().toISOString(), status: 400, error: 'Bad Request', message: `Sync would delete ${deletes.length} item(s) not in the document (${deletes.map((x) => x.name).join(', ')}): confirm with prune`, details: [] }, 400);
  }
  if (!preview.valid) {
    return reply({ timestamp: new Date().toISOString(), status: 400, error: 'Bad Request', message: `The ${kind.label.toLowerCase()} JSON is not valid: nothing was changed`, details: preview.errors.map((m) => ({ field: '', message: m })) }, 400);
  }
  if (preview.missingSystems.length && !body.createMissingSystems) {
    return reply({ timestamp: new Date().toISOString(), status: 409, error: 'Conflict', message: `Systems not in the inventory: ${preview.missingSystems.join(', ')}. Choose a platform to create them on.`, details: [] }, 409);
  }
  const failed: string[] = [];
  defs.forEach((def, i) => { if (preview.items[i].action !== 'unchanged') { const r = kind.save(def, targets[i], body); if (r.status >= 400) failed.push(String(def.name)); } });
  deletes.forEach((x) => { const r = kind.remove(x); if (r.status >= 400) failed.push(String(x.name)); });
  if (failed.length) return error(409, `Could not save: ${failed.join(', ')}`);
  return reply({ ...preview, mode, applied: true });
}

function investigate(productId: string, body: Json) {
  const find = (id: unknown, w: unknown, sys: unknown) =>
    {
      // Errors only and "show anyway" were recorded as variants of the plain request
      const base = `${productId}|${[id ? 'id' : null, w ? `w${w}` : null, sys ? `s${sys}` : null].filter(Boolean).join('|')}|${body.environmentId}`;
      return (body.showUndeployed ? data.investigations[`${base}|all`] : undefined)
        ?? (body.errorsOnly ? data.investigations[`${base}|err`] : undefined) ?? data.investigations[base];
    };
  let hit = find(body.identifier, body.workflowId, body.systemId);
  // system + workflow was not recorded: use the workflow's result for that one system
  const oneOfWorkflow = !hit && !!body.workflowId && !!body.systemId;
  if (oneOfWorkflow) hit = find(body.identifier, body.workflowId, null);
  if (!hit) return reply({ mode: body.identifier ? 'A' : 'C', identifier: body.identifier, environmentId: body.environmentId, links: [], healthRows: [], dashboards: [], missingLinks: [] });
  let text = JSON.stringify(hit.body);
  if (body.identifier) text = text.split(IDENTIFIER).join(String(body.identifier)).split(encodeURIComponent(IDENTIFIER)).join(encodeURIComponent(String(body.identifier)));
  const out = JSON.parse(text) as Json;
  // Design (mock only): without an identifier the new results still show log searches (fields and time window),
  // so reuse the recorded searches with the identifier left open. Today's results view ignores links in mode C.
  if (!body.identifier) {
    const withId = find(true, body.workflowId, oneOfWorkflow ? null : body.systemId);
    if (withId) {
      const open = JSON.parse(JSON.stringify(withId.body).split(IDENTIFIER).join('*').split(encodeURIComponent(IDENTIFIER)).join('*')) as Json;
      out.links = open.links ?? [];
      if (!((out.missingLinks as unknown[]) ?? []).length) out.missingLinks = open.missingLinks ?? [];
    }
  }
  if (oneOfWorkflow) {
    const keep = (x: Json) => x.systemId === Number(body.systemId);
    // design only: the neighbours' links, for the quick links in "receives and sends"
    out.neighbourLinks = ((out.links as Json[]) ?? []).filter((x) => !keep(x));
    ['links', 'missingLinks', 'healthRows', 'systems'].forEach((k) => { out[k] = ((out[k] as Json[]) ?? []).filter(keep); });
    out.workflowLinks = [];
  }
  return reply(out, hit.status);
}

function route(method: string, path: string, query: URLSearchParams, body: Json): Response {
  if (path === '/products' && method === 'GET') return reply(list('/products'));
  if (path === '/products' && method === 'POST') {
    const created = { organizationId: DEFAULT_ORG_ID, setupCompleted: false, attributes: [], dashboards: [], metadata: {}, ...body, id: nextId++ };
    const products = list<Json>('/products');
    products.push(created);
    data.gets['/products'] = products;
    data.gets[`/products/${created.id}/environments`] = [];
    data.gets[`/products/${created.id}/tools`] = [];
    return reply(created, 201);
  }
  if (path === '/schemas/product-definition') return reply(data.gets['/schemas/product-definition']);
  if (path === '/catalog/dialects') return reply(data.gets['/catalog/dialects']);
  // the onboarding prompts: the list, the Copilot file (text) and the Claude skill (a zip kept as base64)
  if (path === '/onboarding/prompts') return reply(data.gets['/onboarding/prompts']);
  const prompt = /^\/onboarding\/prompts\/([^/]+)\/(copilot|cursor|claude)$/.exec(path);
  if (prompt) {
    const stored = data.gets[path] as string | undefined;
    if (stored === undefined) return error(404, `Onboarding prompt ${prompt[1]} was not found`);
    if (prompt[2] !== 'claude') return new Response(stored, { status: 200, headers: { 'Content-Type': 'text/markdown;charset=UTF-8' } });
    const bytes = Uint8Array.from(atob(stored), (c) => c.charCodeAt(0));
    return new Response(bytes, { status: 200, headers: { 'Content-Type': 'application/zip' } });
  }

  // data export: the recorded status, and a preview and script per target and content
  if (path === '/export/status') return reply(data.gets['/export/status']);
  if (path === '/export/preview' || path === '/export/script') {
    const exported = (data as { exports?: Record<string, { preview: Json; script: string }> }).exports?.[`${query.get('target')}|${query.get('content') ?? 'data'}`];
    if (!exported) return error(400, "target must be 'postgresql', 'mysql' or 'oracle', and content 'data' or 'full'");
    if (path === '/export/preview') return reply(exported.preview);
    return new Response(exported.script, {
      status: 200,
      headers: { 'Content-Type': 'application/sql;charset=UTF-8', 'Content-Disposition': `attachment; filename="${(exported.preview as { fileName: string }).fileName}"` },
    });
  }

  // organizations (see the synthesis helpers above)
  if (path === '/organizations' && method === 'GET') return reply(orgs.map(organizationDto));
  if (path === '/organizations' && method === 'POST') {
    const created = { id: nextOrgId++, description: null, metadata: {}, ...body };
    orgs = [...orgs, created];
    data.gets[`/organizations/${created.id}/environments`] = [];
    data.gets[`/organizations/${created.id}/tools`] = [];
    return reply(organizationDto(created), 201);
  }
  let om = /^\/organizations\/(\d+)$/.exec(path);
  if (om) {
    const org = orgs.find((o) => o.id === Number(om![1]));
    if (!org) return error(404, 'Not found');
    if (method === 'GET') return reply(organizationDto(org));
    if (method === 'PUT') { Object.assign(org, body); return reply(organizationDto(org)); }
    if (method === 'DELETE') { orgs = orgs.filter((o) => o !== org); return reply(undefined, 204); }
  }
  om = /^\/organizations\/(\d+)\/platforms\/(?:definitions|(\d+)\/definition)(\/validate)?$/.exec(path);
  if (om) return definitionRoute(orgPlatformKind(Number(om[1])), method, om[2], !!om[3], body);
  om = /^\/organizations\/(\d+)\/(environments|tools|platforms)(?:\/(\d+))?$/.exec(path);
  if (om) {
    const orgId = Number(om[1]); const kind = om[2] as Kind; const id = om[3] ? Number(om[3]) : undefined;
    const key = `/organizations/${orgId}/${kind}`;
    const isDefault = orgId === DEFAULT_ORG_ID;
    const items = orgItems(kind, orgId);
    const lower = (x: unknown) => String(x).toLowerCase();
    const label = kind === 'platforms' ? 'Platform' : kind === 'tools' ? 'Tool' : 'Environment';
    if (method === 'GET' && id === undefined) return reply(items);
    if (method === 'POST') {
      const taken = items.some((x) => lower(x.name) === lower(body.name))
        || (kind === 'platforms' && productKeys().some((pk) => list<Json>(`${pk}/platforms`).some((x) => x.ownerProductId != null && lower(x.name) === lower(body.name))));
      if (taken) return error(409, `${label} '${body.name}' already exists in the organization`);
      const blank = kind === 'platforms' ? { locations: [], environmentIds: [], dashboards: [] } : { environments: [] };
      const item = { organizationId: orgId, productIds: [], attributes: [], metadata: {}, ...blank, ...body, id: nextId++ };
      if (isDefault) extraDefault[kind] = [...extraDefault[kind], item]; else data.gets[key] = [...items, item];
      return reply(item, 201);
    }
    const i = items.findIndex((x) => x.id === id);
    if (i < 0) return error(404, 'Not found');
    const ids = (items[i].productIds as number[] | undefined) ?? [];
    if (method === 'GET') return reply(items[i]);
    if (method === 'PUT') {
      const updated = { ...items[i], ...body, id };
      if (!isDefault) { const arr = [...items]; arr[i] = updated; data.gets[key] = arr; return reply(updated); }
      if (extraDefault[kind].some((x) => x.id === id)) {
        extraDefault[kind] = extraDefault[kind].map((x) => (x.id === id ? { ...x, ...body, id } : x));
      } else {
        // the organization's item is every product's copy of it: change them all, keeping what is the product's own
        productKeys().forEach((pk) => list<Json>(`${pk}/${kind}`).forEach((x, n, arr) => {
          if (lower(x.name) === lower(items[i].name) && (kind !== 'platforms' || x.ownerProductId == null)) {
            arr[n] = { ...x, ...body, id: x.id, productAttributes: x.productAttributes, ownerProductId: x.ownerProductId };
          }
        }));
      }
      return reply(updated);
    }
    if (method === 'DELETE') {
      if (ids.length) {
        const names = ids.map((pid) => String(list<Json>('/products').find((pr) => pr.id === pid)?.name ?? pid));
        return reply({ timestamp: new Date().toISOString(), status: 409, error: 'Conflict', message: `${label} '${items[i].name}' is used by product(s) ${names.join(', ')} and cannot be deleted`, details: names.map((n) => ({ field: '', message: n })) }, 409);
      }
      if (isDefault) extraDefault[kind] = extraDefault[kind].filter((x) => x.id !== id); else data.gets[key] = items.filter((x) => x.id !== id);
      return reply(undefined, 204);
    }
  }

  let m = /^\/products\/(\d+)$/.exec(path);
  if (m && method === 'PUT') {
    const products = list<Json>('/products');
    const i = products.findIndex((x) => x.id === Number(m![1]));
    products[i] = { ...products[i], ...body };
    return reply(products[i]);
  }
  m = /^(\/products\/(\d+))(\/.*)$/.exec(path);
  if (!m) return error(404, `No mock for ${method} ${path}`);
  const [, p, productId, rest] = m;

  const dm = /^\/(platforms|systems|workflows)\/(?:definitions|(\d+)\/definition)(\/validate)?$/.exec(rest);
  if (dm) {
    const kind = dm[1] === 'platforms' ? productPlatformKind(p, Number(productId)) : dm[1] === 'systems' ? systemKind(p) : workflowKind(p);
    return definitionRoute(kind, method, dm[2], !!dm[3], body);
  }

  // which organization environments, tools and platforms this product uses
  const scopeMatch = /^\/scope(?:\/(environments|tools|platforms)\/(\d+))?$/.exec(rest);
  if (scopeMatch) {
    if (!scopeMatch[1]) return reply(scopeDto(Number(productId)));
    const kind = scopeMatch[1] as Kind; const id = Number(scopeMatch[2]);
    const orgItem = orgItems(kind, orgOf(Number(productId))).find((x) => x.id === id);
    const key = `${p}/${kind}`;
    const own = list<Json>(key);
    const sameName = (x: Json, name: unknown) => String(x.name).toLowerCase() === String(name).toLowerCase();
    if (!orgItem) {
      const mine = own.find((x) => x.id === id);
      if (mine && method === 'DELETE') return error(400, `Platform '${mine.name}' belongs to this product only: delete it from Platforms instead`);
      return error(404, 'Not found');
    }
    if (method === 'DELETE') {
      if (kind === 'platforms') {
        const ids = own.filter((x) => sameName(x, orgItem.name)).map((x) => x.id);
        const using = page(`${p}/systems`).filter((sy) => ids.includes(sy.platformId as number)).map((sy) => String(sy.name));
        if (using.length) return reply({ timestamp: new Date().toISOString(), status: 409, error: 'Conflict', message: `Platform '${orgItem.name}' is used by system(s) ${using.join(', ')} and cannot be removed from the product`, details: using.map((n) => ({ field: '', message: n })) }, 409);
      }
      data.gets[key] = own.filter((x) => !sameName(x, orgItem.name));
      return reply(scopeDto(Number(productId)));
    }
    const existing = own.find((x) => sameName(x, orgItem.name));
    const attrs = (body.attributes as Json[] | undefined) ?? [];
    if (!existing) {
      data.gets[key] = [...own, { ...orgItem, ...(kind === 'platforms' ? { productAttributes: attrs } : { attributes: attrs }), id: kind === 'platforms' ? nextId++ : orgItem.id, productIds: undefined }];
    } else if (kind === 'platforms') {
      existing.productAttributes = attrs;
    }
    return reply(scopeDto(Number(productId)));
  }

  // platforms of a product: the organization's platforms it uses and its own private ones
  const pc = /^\/platforms(?:\/(\d+))?$/.exec(rest);
  if (pc) {
    const key = `${p}/platforms`; const items = list<Json>(key); const id = pc[1] ? Number(pc[1]) : undefined;
    const pid = Number(productId);
    const view = (x: Json) => ({
      organizationId: orgOf(pid), productAttributes: [], ...x,
      productIds: orgItems('platforms', orgOf(pid)).find((o) => String(o.name).toLowerCase() === String(x.name).toLowerCase())?.productIds ?? [pid],
    });
    if (method === 'GET' && id === undefined) return reply(items.map(view));
    if (method === 'POST') {
      const name = String(body.name ?? '').trim().toLowerCase();
      const taken = orgItems('platforms', orgOf(pid)).some((o) => String(o.name).toLowerCase() === name)
        || productKeys().some((pk) => list<Json>(`${pk}/platforms`).some((x) => x.ownerProductId != null && String(x.name).toLowerCase() === name));
      if (taken) return error(409, `A platform named '${body.name}' already exists in the organization`);
      const item = { locations: [], environmentIds: [], attributes: [], dashboards: [], metadata: {}, ...body, id: nextId++, ownerProductId: pid };
      items.push(item); data.gets[key] = items;
      return reply(view(item), 201);
    }
    const i = items.findIndex((x) => x.id === id);
    if (i < 0) return error(404, 'Not found');
    if (method === 'GET') return reply(view(items[i]));
    if (method === 'PUT') {
      if (items[i].ownerProductId == null) return error(409, `Platform '${items[i].name}' is shared by the organization: change it in Organizations. Your own values are saved from Edit own values.`);
      items[i] = { ...items[i], ...body, id, ownerProductId: pid };
      return reply(view(items[i]));
    }
    if (method === 'DELETE') {
      const using = page(`${p}/systems`).filter((sy) => sy.platformId === id).map((sy) => String(sy.name));
      if (using.length) return reply({ timestamp: new Date().toISOString(), status: 409, error: 'Conflict', message: `Platform '${items[i].name}' is used by system(s) ${using.join(', ')} and cannot be deleted`, details: using.map((n) => ({ field: '', message: n })) }, 409);
      items.splice(i, 1);
      return reply(undefined, 204);
    }
  }

  // simple collections: environments, tools, platforms
  let c = /^\/(environments|tools)(?:\/(\d+))?$/.exec(rest);
  if (c) {
    const key = `${p}/${c[1]}`; const items = list<Json>(key); const id = c[2] ? Number(c[2]) : undefined;
    if (method === 'GET') return reply(items);
    if (method === 'POST') { const item = { environments: [], environmentIds: [], locations: [], ...body, id: nextId++ }; items.push(item); return reply(item, 201); }
    const i = items.findIndex((x) => x.id === id);
    if (i < 0) return error(404, 'Not found');
    if (method === 'PUT') { items[i] = { ...items[i], ...body, id }; return reply(items[i]); }
    if (method === 'DELETE') { items.splice(i, 1); return reply(undefined, 204); }
  }

  c = /^\/systems(?:\/(\d+))?$/.exec(rest);
  if (c) {
    const items = page(`${p}/systems`); const id = c[1] ? Number(c[1]) : undefined;
    if (method === 'GET' && id === undefined) {
      const q = (query.get('q') ?? '').toLowerCase(); const type = query.get('type'); const platformId = query.get('platformId'); const envId = query.get('environmentId'); const team = (query.get('team') ?? '').toLowerCase();
      return reply(asPage(items.filter((s) => (!team || String((s.metadata as Json | undefined)?.owner ?? '').toLowerCase() === team) && (!q || String(s.name).toLowerCase().includes(q)) && (!type || s.type === type)
        && (!platformId || s.platformId === Number(platformId)) && (!envId || (s.environmentIds as number[]).includes(Number(envId)))), query));
    }
    if (method === 'POST') {
      if (items.some((s) => String(s.name).toLowerCase() === String(body.name).toLowerCase())) return error(409, `A system named '${body.name}' already exists`);
      const s = systemDto(p, body, nextId++); items.push(s); items.sort((a, b) => String(a.name).localeCompare(String(b.name))); return reply(s, 201);
    }
    const i = items.findIndex((x) => x.id === id);
    if (i < 0) return error(404, 'Not found');
    if (method === 'GET') return reply(items[i]);
    if (method === 'PUT') { items[i] = systemDto(p, body, id!, items[i]); return reply(items[i]); }
    if (method === 'DELETE') {
      const used = (items[i].workflows as Json[] | undefined) ?? [];
      if (used.length) return error(409, `System '${items[i].name}' is used by workflow(s): ${used.map((w) => w.name).join(', ')}`);
      items.splice(i, 1); return reply(undefined, 204);
    }
  }

  if (rest === '/workflows' && method === 'GET') return reply(asPage(page(`${p}/workflows`), query));
  if (rest === '/workflows/ai-prompt-template') return reply(data.gets[`${p}/workflows/ai-prompt-template`]);
  if (rest === '/workflows' && method === 'POST') { const d = workflowDetail(p, body, nextId++); saveWorkflow(p, d); return reply(d, 201); }
  if (rest === '/workflows/import/validate' || rest === '/workflows/import') {
    let items: Json[];
    try { items = JSON.parse(String(body.content)); } catch { return error(400, 'The content is not valid JSON'); }
    if (!Array.isArray(items)) return error(400, 'The JSON must be an array of workflow objects');
    const names = new Set(page(`${p}/systems`).map((s) => String(s.name).toLowerCase()));
    const preview = items.map((w, index) => {
      const refs = [...new Set([...(w.systems as string[] ?? []), (w.entryPoint as Json)?.system as string].filter(Boolean))];
      return { index, name: w.name, method: (w.entryPoint as Json)?.method, endpoint: (w.entryPoint as Json)?.endpoint, entryType: (w.entryPoint as Json)?.type ?? 'http', systemCount: refs.length,
        connectionCount: (w.connections as Json[] ?? []).length, missingSystems: refs.filter((r) => !names.has(String(r).toLowerCase())), errors: w.name ? [] : ['Workflow name is required'] };
    });
    if (rest.endsWith('validate')) return reply({ total: items.length, workflows: preview });
    const created: Json[] = []; const createdSystems: string[] = [];
    preview.filter((x) => !body.selectedIndexes || (body.selectedIndexes as number[]).includes(x.index)).forEach((x) => {
      if (x.missingSystems.length && !body.createMissingSystems) return;
      x.missingSystems.forEach((n) => { const s = systemDto(p, { name: n, type: 'application', platformId: (list<Json>(`${p}/platforms`)[0] ?? {}).id, metadata: { needsReview: true } }, nextId++); page(`${p}/systems`).push(s); createdSystems.push(n); });
      created.push({ id: nextId++, name: x.name });
    });
    return reply({ created, rejected: [], createdSystems }, 201);
  }
  c = /^\/workflows\/(\d+)(\/topology|\/favorite)?$/.exec(rest);
  if (c) {
    const id = Number(c[1]); const key = `${p}/workflows/${id}`;
    if (c[2] === '/topology') {
      const env = query.get('environmentId');
      return reply((env ? data.gets[`${key}/topology?environmentId=${env}`] : undefined) ?? data.gets[`${key}/topology`]);
    }
    if (c[2] === '/favorite') { const w = byId(page(`${p}/workflows`), id); if (w) w.favorite = body.favorite; return reply(undefined, 204); }
    if (method === 'GET') return data.gets[key] ? reply(data.gets[key]) : error(404, 'Not found');
    if (method === 'PUT') { const d = workflowDetail(p, body, id, data.gets[key] as Json); saveWorkflow(p, d); return reply(d); }
    if (method === 'DELETE') { data.gets[`${p}/workflows`] = { content: page(`${p}/workflows`).filter((w) => w.id !== id) }; return reply(undefined, 204); }
  }

  if (rest === '/investigations' && method === 'POST') return investigate(productId, body);
  // Attributes & Tools: views are replayed, detection answers the starter samples, changes are accepted but not kept
  c = /^\/systems\/(\d+)\/attributes$/.exec(rest);
  if (c || rest === '/attributes') {
    const env = query.get('environmentId');
    const key = c ? `${p}/systems/${c[1]}/attributes?environmentId=${env}` : `${p}/attributes?environmentId=${env}`;
    const hit = data.attributes[key];
    return hit ? reply(hit.body, hit.status) : error(400, 'No view recorded for this environment');
  }
  // the attributes assistant needs a real AI model: the mock says so, and the rule-based box stays one click away
  if (rest === '/attributes/assist' && method === 'POST') {
    return reply({ status: 'unavailable', understood: [], changes: [], skipped: [], message: 'This is a mock with no AI model. Use Find the fields instead' });
  }
  // Check all systems: canned answers (the mock has no tool to read), one per log tool the product uses
  const checked = /^\/systems\/(\d+)\/attributes\/check$/.exec(rest);
  if (checked && method === 'POST') {
    const system = page(`${p}/systems`).find((x) => String(x.id) === checked[1]);
    if (!system) return error(404, `System ${checked[1]} was not found`);
    const readable = ['dynatrace', 'datadog', 'splunk'];
    const logTools = list<Json>(`${p}/tools`).filter((t) => t.category === 'logging');
    const id = Number(checked[1]);
    const checks = ['database', 'cache', 'messaging', 'storage'].includes(String(system.type)) ? [] : logTools.map((t) => {
      const vendor = String(t.vendor ?? '');
      const query = `${vendor === 'splunk' ? 'index=demo app=' : vendor === 'dynatrace' ? 'fetch logs | filter service.name == ' : 'service:'}"${String(system.name).toLowerCase().replace(/\s+/g, '-')}"`;
      const base = { toolId: t.id, toolName: t.name, vendor, query };
      if (!readable.includes(vendor)) return { ...base, status: 'not_checked', message: `Flowark reads only Dynatrace, Datadog and Splunk; ${t.name} stays links-only` };
      return id % 4 === 0
        ? { ...base, status: 'none', count: 0, message: `${t.name}: the search found nothing`, durationMs: 380 }
        : { ...base, status: 'found', count: 40 + id * 7, message: `${t.name}: the search found ${40 + id * 7} records`, durationMs: 420 };
    });
    return reply({ systemId: id, systemName: system.name, environmentId: body.environmentId, windowMinutes: body.windowMinutes ?? 1440,
      ...(checks.length ? {} : { message: 'No log tool covers this system, so there is no search to check' }), checks });
  }
  if (rest === '/attributes/detect' && method === 'POST') {
    const known = Object.keys(data.detects);
    const sample = String(body.sample ?? '');
    const result = data.detects[sample] ?? data.detects[known.find((k) => sample.trim() && k.includes(sample.trim().split(/\s+/)[0])) ?? known[0]];
    return sample.trim() ? reply(result) : error(400, 'The sample must not be empty');
  }
  if (rest.startsWith('/attributes/changes') && method === 'POST') {
    const dryRun = query.get('dryRun') === 'true';
    const changes = (body.changes as Json[]) ?? [];
    return reply({ valid: true, applied: !dryRun, items: changes.map((change) => ({ change, outcome: 'create', ownerName: String(change.ownerType) })), errors: [] });
  }
  if (rest === '/investigations/context') {
    const hit = data.contexts[`${productId}|${query.get('systemId')}|${query.get('environmentId')}`];
    return hit ? reply(hit.body, hit.status) : error(404, 'No preview recorded for this system');
  }

  if (rest === '/setup/state') {
    const key = `${p}/setup/state`;
    if (method === 'PUT') data.gets[key] = { currentStep: body.step, completed: (data.gets[key] as Json)?.completed ?? false, data: body.data };
    return reply(data.gets[key]);
  }
  if (rest === '/setup/complete') { const key = `${p}/setup/state`; data.gets[key] = { ...(data.gets[key] as Json), completed: true, currentStep: 6 }; return reply(data.gets[key]); }
  if (rest === '/setup/validate-tool') {
    const valid = /^https?:\/\/[^\s/]+/.test(String(body.baseUrl ?? ''));
    return reply({ valid, message: valid ? 'The URL format is valid. Connectivity is not tested because Flowark never calls your tools.' : 'Enter an absolute http or https URL' });
  }
  if (rest === '/settings/essential') { if (method === 'PUT') data.gets[`${p}/settings/essential`] = body; return reply(data.gets[`${p}/settings/essential`]); }
  if (rest === '/configuration' && method === 'GET') return reply(data.gets[`${p}/configuration`]);
  if (rest.startsWith('/configuration')) {
    const dryRun = method === 'POST' || query.get('dryRun') === 'true';
    return reply({ valid: true, mode: query.get('mode') ?? 'merge', dryRun, applied: !dryRun, changes: [{ kind: 'product', name: 'mock', action: 'unchanged' }], errors: [],
      warnings: ['Mock: the document was checked in the browser only; nothing was changed.'] });
  }
  return error(404, `No mock for ${method} ${path}`);
}

/** Answers one API call from the recorded data (the same fake backend the mock build and the integration tests use). */
export function handleApi(method: string, path: string, query: URLSearchParams, body: Json): Response {
  return route(method, path, query, body);
}

/** Forgets every edit and starts again from the recorded data. */
export function resetMock() {
  const fresh = JSON.parse(JSON.stringify(recorded)) as Store;
  data.gets = fresh.gets;
  data.investigations = fresh.investigations;
  data.contexts = fresh.contexts;
  data.attributes = fresh.attributes;
  data.detects = fresh.detects;
  nextId = 10_000;
  orgs = [{ id: DEFAULT_ORG_ID, name: 'Default organization', description: null, metadata: {} }];
  nextOrgId = 2;
  extraDefault = { environments: [], tools: [], platforms: [] };
  markPrivatePlatforms();
}

/** Replaces fetch for /api/v1 calls. Other requests go through unchanged. */
export function install() {
  const real = window.fetch.bind(window);
  window.fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(String(input instanceof Request ? input.url : input), window.location.href);
    const at = url.pathname.indexOf('/api/v1');
    if (at < 0) return real(input, init);
    const method = (init?.method ?? 'GET').toUpperCase();
    let body: Json = {};
    try { body = init?.body ? JSON.parse(String(init.body)) : {}; } catch { body = { raw: String(init?.body) } as Json; }
    await new Promise((r) => setTimeout(r, 60));
    const path = url.pathname.slice(at + '/api/v1'.length);
    return extraRoutes?.(method, path, body) ?? route(method, path, url.searchParams, body);
  };
}
