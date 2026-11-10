// Mock build only (vite --mode mock): answers the app's /api/v1 calls in the browser from data recorded from the real
// API (scripts/record-mock-data.mjs), so every screen works without a backend. Edits are kept in memory until reload.
import recorded from './recorded.json';

type Json = Record<string, unknown>;
type Recorded = { status: number; body: unknown };
type Store = {
  gets: Record<string, unknown>; investigations: Record<string, Recorded>; contexts: Record<string, Recorded>;
  attributes: Record<string, Recorded>; detects: Record<string, unknown>;
};

const data: Store = JSON.parse(JSON.stringify(recorded));
const IDENTIFIER: string = (recorded as { identifier: string }).identifier;
let nextId = 10_000;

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

function systemDto(p: string, body: Json, id: number, existing?: Json): Json {
  const platform = byId(list(`${p}/platforms`), Number(body.platformId)) as Json | undefined;
  const envIds = (platform?.environmentIds as number[] | undefined)?.length ? platform!.environmentIds : list(`${p}/environments`).map((e) => e.id);
  return { ...(existing ?? {}), ...body, id, platformName: platform?.name, environmentIds: envIds, workflows: existing?.workflows ?? [] };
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
  if (path === '/schemas/product-definition') return reply(data.gets['/schemas/product-definition']);
  if (path === '/catalog/dialects') return reply(data.gets['/catalog/dialects']);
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

  // simple collections: environments, tools, platforms
  let c = /^\/(environments|tools|platforms)(?:\/(\d+))?$/.exec(rest);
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
      const q = (query.get('q') ?? '').toLowerCase(); const type = query.get('type'); const platformId = query.get('platformId'); const envId = query.get('environmentId');
      return reply(asPage(items.filter((s) => (!q || String(s.name).toLowerCase().includes(q)) && (!type || s.type === type)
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
      return { index, name: w.name, method: (w.entryPoint as Json)?.method, endpoint: (w.entryPoint as Json)?.endpoint, systemCount: refs.length,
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
    return route(method, url.pathname.slice(at + '/api/v1'.length), url.searchParams, body);
  };
}
