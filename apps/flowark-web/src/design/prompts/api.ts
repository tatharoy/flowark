/**
 * App mock only: answers the calls of AI Assist, Settings → Connectors and AI Model, and the prompt library, in the browser.
 * The product is ShopFlark on Dynatrace, recorded from the real API; the answers are examples, nothing is read.
 */
import type { AiModelSettings, ConnectorDto, ConnectorRequest } from '../../api/agentSettingsTypes';
import type { AgentCheck, AgentFinding, AskRequest, CheckKind, QueryRun, StreamEvent, TraceSpan } from '../../api/askTypes';
import type { PromptChoice, PromptDto } from '../../api/promptTypes';
import { NAME_MAX, TEXT_MAX, blanksOf, idIn, type Blank, type Values } from '../../components/ask/prompts';
import { addRecordedProduct, handleApi, setExtraRoutes } from '../../mock/install';
import shopflark from '../../mock/shopflark.json';
import { blankMismatch, convertQuery, fillQuery, queryProblem, serviceOf, unknownBlanks } from './convert';

type Json = Record<string, unknown>;
const reply = (body: unknown, status = 200) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
const refuse = (status: number, message: string) => reply({ timestamp: new Date().toISOString(), status, error: 'Mock', message, details: [] }, status);

// ---------------------------------------------------------------- prompts
const BUILT_IN: Array<[string, string, string]> = [
  ['full-health-check', 'Full health check', 'Check every system in {workflow}: response times, error logs and open problems.'],
  ['what-failed', 'What failed', 'What failed in {workflow}, and in which system did it start?'],
  ['system-healthy', 'Is this system healthy', 'Is {system} healthy? Check response time, error logs and open problems.'],
  ['follow-id', 'Follow one id', 'What happened to {id}? Show where it stopped.'],
  ['follow-correlation-id', 'Follow a correlation id', 'Follow correlation id {correlationId} through every system. Show where it stopped.'],
];
/** Saving this one the first time answers "someone else changed it", so the mock can show that state. */
const CONTESTED = 'Refund errors';
const THEIRS = 'Did any refund fail in Process Refund since yesterday?';

const libraries = new Map<number, PromptDto[]>();
let nextPrompt = 1;
let contested = false;

const own = (key: string, name: string, text: string, query?: string): PromptDto => (
  { key, name, text, favorite: false, builtIn: false, changed: false, version: 1, ...(query ? { query, queryTool: 'dynatrace' } : {}) });

function library(productId: number): PromptDto[] {
  if (!libraries.has(productId)) {
    libraries.set(productId, [
      ...BUILT_IN.map(([key, name, text]) => ({ key, name, text, favorite: true, builtIn: true, changed: false, version: 0 })),
      own('slower-than-usual', 'Slower than usual', 'Is {system} slower than usual right now?'),
      own('refund-errors', CONTESTED, 'Did any refund fail in Process Refund?'),
      own('slowest-requests', 'Slowest requests', 'Which requests of {system} take longest?', 'fetch spans\n| filter service.name == "{system}"\n| summarize p95 = percentile(duration, 95), by:{span.name}\n| sort p95 desc'),
      own('broken-query', 'Broken query', 'Which kinds of error does {system} log?', 'fetch logs\n| filter service.name == "{system}" and loglevel == "ERROR"\n| summarize count(), by:{exception.typ}'),
    ]);
  }
  return libraries.get(productId)!;
}
const sorted = (l: PromptDto[]) => [...l].sort((a, b) => Number(b.favorite) - Number(a.favorite));

const looksLikeToken = (text: string) => /dt0[a-z]\d\d\.|sk-ant-|\bBearer\s+\S{16,}/i.test(text);

function checkPrompt(all: PromptDto[], body: Json, key?: string): string | undefined {
  const name = String(body.name ?? '').trim();
  const text = String(body.text ?? '').trim();
  if (!name || !text) return 'A prompt needs a name and a text.';
  if (name.length > NAME_MAX || text.length > TEXT_MAX) return `A name has at most ${NAME_MAX} characters and a prompt at most ${TEXT_MAX}.`;
  const unknown = unknownBlanks(text);
  if (unknown.length) return `{${unknown[0]}} is not a blank. Use the buttons to add Workflow, System, Id or Correlation id.`;
  if (text.includes('{id}') && text.includes('{correlationId}')) return 'A prompt follows one id. Keep either Id or Correlation id.';
  const query = String(body.query ?? '').trim();
  if (looksLikeToken(text) || looksLikeToken(query)) return 'This looks like a token or a key. A prompt is visible to everyone, so take it out.';
  const wrong = query ? queryProblem(query) ?? blankMismatch(text, query) : undefined;
  if (wrong) return wrong;
  if (all.some((p) => p.key !== key && p.name.toLowerCase() === name.toLowerCase())) return `A prompt named "${name}" already exists.`;
  return undefined;
}

async function convertRoute(productId: number, body: Json): Promise<Response> {
  const query = String(body.query ?? '');
  await new Promise((r) => { setTimeout(r, 700); });
  if (looksLikeToken(query)) return refuse(400, 'This looks like a token or a key. Take it out of the query.');
  const problem = queryProblem(query);
  if (problem) return refuse(400, problem);
  const systems = (await get<{ content: Sys[] }>(`/products/${productId}/systems`)).content.filter(isApp).map((s) => s.name);
  return reply(convertQuery(query, systems, { again: !!body.again, choices: (body.choices ?? {}) as Record<string, PromptChoice> }));
}

/** A test run: whether it works and how many rows, never the rows. */
async function testRoute(body: Json): Promise<Response> {
  const query = String(body.query ?? '');
  await new Promise((r) => { setTimeout(r, 600); });
  if (looksLikeToken(query)) return refuse(400, 'This looks like a token or a key. Take it out of the query.');
  const problem = queryProblem(query);
  return problem ? refuse(400, problem) : reply({ rows: rowsFor(query, (body.values as Values | undefined)?.system), durationMs: 800 });
}
const rowsFor = (query: string, system?: string) => (/error|exception/i.test(query) && system && system !== SLOW ? 0 : 3);


function promptRoute(method: string, productId: number, key: string | undefined, body: Json): Response {
  const all = library(productId);
  if (method === 'GET') return reply(sorted(all));
  if (method === 'POST') {
    const wrong = checkPrompt(all, body);
    if (wrong) return refuse(400, wrong);
    const created = { ...own(`p-${nextPrompt++}`, String(body.name).trim(), String(body.text).trim(), body.query ? String(body.query).trim() : undefined), favorite: !!body.favorite };
    all.push(created);
    return reply(created, 201);
  }
  const i = all.findIndex((p) => p.key === key);
  if (i < 0) return refuse(404, 'This prompt no longer exists.');
  const now = all[i];
  if (method === 'DELETE') {
    if (now.builtIn) {
      const [, name, text] = BUILT_IN.find(([k]) => k === now.key)!;
      all[i] = { ...now, name, text, changed: false, version: now.version + 1 };
    } else all.splice(i, 1);
    return reply(undefined, 204);
  }
  const wrong = checkPrompt(all, body, key);
  if (wrong) return refuse(400, wrong);
  if (now.name === CONTESTED && !contested && body.text !== now.text) {
    contested = true;
    all[i] = { ...now, text: THEIRS, version: now.version + 1 };
  }
  if (Number(body.version) !== all[i].version) return refuse(409, 'Someone changed this prompt while you were editing.');
  const text = String(body.text).trim();
  const name = String(body.name).trim();
  const query = body.query ? String(body.query).trim() : undefined;
  const original = BUILT_IN.find(([k]) => k === now.key);
  all[i] = {
    ...all[i], name, text, favorite: !!body.favorite, version: all[i].version + 1,
    ...(query ? { query, queryTool: 'dynatrace', ...(now.query !== query ? { previousQuery: now.query } : {}) } : {}),
    ...(original ? { changed: name !== original[1] || text !== original[2] } : {}),
  };
  return reply(all[i]);
}

// ---------------------------------------------------------------- Settings: Connectors and AI Model
const ALL_READS: ConnectorDto['capabilities'] = ['search_logs', 'get_trace', 'list_problems', 'service_health', 'get_dashboard', 'run_panel_query'];
const connections = new Map<string, ConnectorRequest>();
const aiModels = new Map<number, AiModelSettings>();

const get = async <T,>(path: string): Promise<T> => (await handleApi('GET', path, new URLSearchParams(path.split('?')[1] ?? ''), {}).json()) as T;
interface Tool { id: number; name: string; vendor?: string }

async function connectorsOf(org: number): Promise<ConnectorDto[]> {
  const tools = await get<Tool[]>(`/organizations/${org}/tools`);
  return tools.map((t) => {
    const saved = connections.get(`${org}/${t.id}`);
    return {
      toolId: t.id, toolName: t.name, vendor: t.vendor, capabilities: [], configured: !!saved, ...saved,
    };
  });
}

async function settingsRoute(method: string, org: number, rest: string, body: Json): Promise<Response> {
  if (rest === 'ai-model') {
    if (method === 'PUT') aiModels.set(org, body as unknown as AiModelSettings);
    const saved = aiModels.get(org);
    const envs = await get<Array<{ id: number; name: string }>>(`/organizations/${org}/environments`);
    return reply({
      limits: { timeSeconds: 120, reads: 40 }, monthlySpendCap: 50, ...saved, spentThisMonth: 3.2, month: '2026-12',
      environments: envs.map((e) => ({ environmentId: e.id, environmentName: e.name, enabled: saved?.environments.find((x) => x.environmentId === e.id)?.enabled ?? true })),
    });
  }
  const m = /^connectors(?:\/(\d+))?(\/test)?$/.exec(rest);
  if (!m) return refuse(404, 'No mock for this call');
  const all = await connectorsOf(org);
  if (!m[1]) return reply(all);
  const tool = all.find((c) => c.toolId === Number(m[1]));
  if (!tool) return refuse(404, 'Tool not found');
  if (m[2]) {
    if (!tool.configured) return reply({ ok: false, message: 'Save the connection first', durationMs: 0 });
    return reply({ ok: true, message: `example result through ${tool.transport === 'mcp' ? 'the MCP server' : 'the command-line tool'}; the mock reads nothing`, durationMs: 412 });
  }
  if (method === 'DELETE') { connections.delete(`${org}/${tool.toolId}`); return reply(undefined, 204); }
  if (/^(dt0|sk-)/.test(String(body.secretRef))) return refuse(400, 'This looks like the token itself. Enter a reference such as env:FLOWARK_DT_READ_TOKEN.');
  connections.set(`${org}/${tool.toolId}`, body as unknown as ConnectorRequest);
  return reply((await connectorsOf(org)).find((c) => c.toolId === tool.toolId));
}

// ---------------------------------------------------------------- AI Assist
interface Sys { id: number; name: string; type: string; dashboards?: Array<{ name: string; url: string }> }
interface Flow { id: number; name: string; systems?: Array<{ systemId: number }> }
const SLOW = 'Product API';
const waiting = new Map<string, (answer: string) => void>();
let nextRun = 1;

const isApp = (s: Sys) => s.type === 'application';
const TIMES: Record<string, string> = { 'Order Gateway': '210 ms', 'Fulfillment Worker': '95 ms', 'Notification Service': '120 ms' };

/** Which kinds of check a question names; two or more make it a combined check. */
export function kindsOf(question: string): CheckKind[] {
  const q = question.toLowerCase();
  const kinds: CheckKind[] = [];
  if (/response time|latency|slow/.test(q)) kinds.push('response_time');
  if (/\berrors?\b|\bfail/.test(q)) kinds.push('errors');
  if (/problem|alert/.test(q)) kinds.push('problems');
  return kinds;
}

function checksFor(s: Sys, kinds: CheckKind[]): AgentCheck[] {
  const bad = s.name === SLOW;
  const app = isApp(s);
  const board = s.dashboards?.[0];
  const measured = (kind: CheckKind, value: string, note?: string): AgentCheck => ({ kind, status: bad ? 'failed' : 'ok', value, ...(note ? { note } : {}) });
  const unread = (kind: CheckKind, value: string): AgentCheck => ({ kind, status: 'not_applicable', value });
  return [
    ...(kinds.includes('response_time') ? [app ? measured('response_time', bad ? '840 ms' : TIMES[s.name] ?? '140 ms', bad ? '3 times yesterday' : 'Same as yesterday') : unread('response_time', 'Not measured')] : []),
    ...(kinds.includes('errors') ? [app ? measured('errors', bad ? '14 lines' : 'None', bad ? 'Timeout calling Products DB' : undefined) : unread('errors', 'No own logs')] : []),
    ...(kinds.includes('problems') ? [app ? measured('problems', bad ? '1 open' : 'None open', bad ? 'Response time degradation' : undefined) : unread('problems', 'Not read')] : []),
    board ? { kind: 'dashboard', status: 'ok', value: board.name, note: /lag/i.test(board.name) ? 'Normal' : 'Within target', url: board.url } : unread('dashboard', 'None attached'),
  ];
}

function findingFor(runId: string, s: Sys, tools: { logs: string; apm: string }, checks?: AgentCheck[], id?: string): AgentFinding {
  const base = { runId, systemId: s.id, systemName: s.name, ...(checks ? { checks } : {}) };
  if (!isApp(s) && !s.dashboards?.length) {
    return { ...base, status: 'not_applicable', confidence: 'unknown', summary: 'No logs for this system. Attach a system dashboard to see its health.' };
  }
  if (!isApp(s)) {
    return { ...base, status: 'ok', confidence: 'confirmed', summary: `${s.dashboards![0].name}: normal.`, sources: [{ tool: tools.apm, kind: 'dashboard' }] };
  }
  if (s.name === SLOW && !id) {
    return {
      ...base, status: 'failed', confidence: 'confirmed', summary: '14 error lines; most frequent: Timeout calling Products DB (14).',
      evidence: ['14 x Timeout calling Products DB after # ms'], sources: [{ tool: tools.logs, kind: 'logs' }, { tool: tools.apm, kind: 'health' }],
    };
  }
  return { ...base, status: 'ok', confidence: id ? 'confirmed' : 'inferred', summary: id ? `4 log lines for ${id}, no errors.` : 'No error lines in the window.', sources: [{ tool: tools.logs, kind: 'logs' }] };
}

function trail(systems: Sys[], checks: number, slow: string): StreamEvent['data'] {
  const spans: TraceSpan[] = [
    { id: 'o', kind: 'orchestrator', name: 'Plan the checks', agent: 'orchestrator', model: 'example model', startMs: 0, durationMs: 1400, tokens: { input: 2100, output: 180 }, status: 'ok' },
    ...systems.map((s, i): TraceSpan => ({ id: `s${s.id}`, parentId: 'o', kind: 'subagent', name: s.name, agent: 'health', judge: 'code', startMs: 1400 + i * 120, durationMs: s.name === slow ? 1900 : 900, rows: s.name === slow ? 14 : 0, status: isApp(s) || s.dashboards?.length ? 'ok' : 'skipped' })),
  ];
  return { status: 'answered', startedAt: new Date().toISOString(), durationMs: 4200, tokens: { input: 5200, output: 410 }, cost: 0.03, reads: checks, readsLimit: 40, timeLimitMs: 120_000, level: 'metadata', spans } as unknown as StreamEvent['data'];
}

/** What a saved query found, in words: examples. */
function queryAnswer(query: string, name: string, id?: string, second?: string): { headline: string; summary: string } {
  if (second) return { headline: `12 requests from ${name} never reached ${second}`, summary: `Most of them (9 of 12) are product searches. The last one was 6 minutes ago.` };
  if (id) return { headline: `${name}: 4 entries for ${id}, the last one a success`, summary: `The request arrived, was handled and finished in 0.4 seconds.` };
  if (/duration|response[._]?time|latency/i.test(query)) return { headline: `${name}: the product search takes longest`, summary: 'Product search takes 840 ms and is the only request above 300 ms.' };
  if (/error|fail|exception/i.test(query)) {
    return name === SLOW ? { headline: `${name}: mostly timeouts, 14 of 17 errors`, summary: '14 timeouts, 2 database errors and 1 network error. The timeouts happen when calling Products DB.' }
      : { headline: `${name}: no errors in this time`, summary: 'The query found nothing in this time range.' };
  }
  return { headline: `${name}: 128 entries, nothing unusual`, summary: 'Most of them are finished requests.' };
}

function askRoute(productId: number, body: AskRequest, signal: { closed: boolean }): Response {
  const runId = `mock-${nextRun++}`;
  const encoder = new TextEncoder();
  let seq = 0;
  const pause = (ms: number) => new Promise((r) => { setTimeout(r, ms); });
  const stream = new ReadableStream<Uint8Array>({
    cancel() { signal.closed = true; waiting.delete(runId); },
    async start(controller) {
      const send = (type: StreamEvent['type'], data: unknown) => {
        if (!signal.closed) controller.enqueue(encoder.encode(`data: ${JSON.stringify({ type, runId, seq: seq++, data })}\n\n`));
      };
      try {
        const [systems, flows, tools] = await Promise.all([
          get<{ content: Sys[] }>(`/products/${productId}/systems`), get<{ content: Flow[] }>(`/products/${productId}/workflows`), get<Array<Tool & { category?: string }>>(`/products/${productId}/tools`),
        ]);
        const names = {
          logs: tools.find((t) => t.category === 'logging')?.name ?? 'Logs', apm: tools.find((t) => t.category === 'apm')?.name ?? 'APM',
        };
        const find = <T extends { name: string }>(l: T[], text: string) => [...l].sort((a, b) => b.name.length - a.name.length).find((x) => text.toLowerCase().includes(x.name.toLowerCase()));
        let question = body.question;
        // The default prompts say where the id is, whatever it looks like.
        const typed = /correlation id (\S+) through|What happened to (\S+)\? Show/.exec(question);
        const found = typed ? { value: typed[1] ?? typed[2], correlation: !!typed[1] || !!idIn(typed[2])?.correlation } : idIn(question);
        const id = found?.value;
        // a workflow or system the app picked wins over the words
        let flow = flows.content.find((f) => f.id === body.workflowId) ?? (body.systemId ? undefined : find(flows.content, question));
        const system = flow ? undefined : systems.content.find((s) => s.id === body.systemId) ?? find(systems.content, question);
        await pause(500);
        const org = (await get<Array<{ id: number; organizationId?: number }>>('/products')).find((p) => p.id === productId)?.organizationId ?? 1;
        if (!(await connectorsOf(org)).some((c) => c.configured && tools.some((t) => t.id === c.toolId))) {
          send('fallback', { runId, reason: 'not_configured', message: 'No tool of this product is connected yet' });
          controller.close();
          return;
        }
        const prompt = library(productId).find((p) => p.key === body.promptKey && p.query);
        if (prompt) {
          const values = (body.promptValues ?? {}) as Values;
          const chosen = systems.content.find((s) => s.name === values.system);
          const fixed = systems.content.find((s) => isApp(s) && prompt.query!.includes(`"${serviceOf(s.name)}"`));
          const target = chosen ?? fixed ?? systems.content.find(isApp)!;
          const typedId = values.correlationId ?? values.id;
          const filled: Values = { ...values };
          (['system', 'system2', 'system3'] as Blank[]).forEach((b) => { if (values[b]) filled[b] = serviceOf(values[b]!); });
          const ran = fillQuery(prompt.query!, filled);
          const error = isApp(target) ? queryProblem(ran) : undefined;
          const run: QueryRun | undefined = isApp(target) ? { promptKey: prompt.key, query: ran, rows: error ? 0 : rowsFor(ran, target.name), durationMs: 800, ...(error ? { error } : {}) } : undefined;
          const said = error ? { headline: `The query behind "${prompt.name}" didn’t work`, summary: 'Nothing was read.' }
            : isApp(target) ? queryAnswer(prompt.query!, target.name, typedId, values.system2 && blanksOf(prompt.text).includes('system2') ? values.system2 : undefined)
              : { headline: `${target.name} has no service name, so this prompt cannot check it`, summary: 'Set its service name in Attributes & Tools. Nothing was read.' };
          send('plan', { runId, steps: [{ id: 's0', systemId: target.id, signal: 'logs' }] });
          await pause(900);
          const status = run && !error ? 'info' : 'unknown';
          const row = { runId, systemId: target.id, systemName: target.name, status, confidence: 'unknown', summary: said.summary, ...(run ? { run } : {}) };
          send('answer', {
            runId, verdict: status === 'info' ? 'info' : 'unclear', headline: said.headline, systems: [row], followUps: [],
            scope: { environmentId: body.environmentId, systemId: target.id, ...(typedId ? { identifier: typedId, identifierRole: values.correlationId ? 'correlation_id' : 'object_id' } : {}), ...(body.timeFrom && body.timeTo ? { window: { from: body.timeFrom, to: body.timeTo } } : {}) },
          });
          send('usage', { runId, total: { input: 1400, output: 90 }, agents: [], reads: isApp(target) ? 1 : 0, cost: { amount: 0.01, currency: 'USD', source: 'price_list' } });
          send('trace', trail([target], isApp(target) ? 1 : 0, ''));
          controller.close();
          return;
        }
        if (!flow && !system && !id) {
          const answer = await new Promise<string>((resolve) => {
            waiting.set(runId, resolve);
            send('clarify', { runId, question: 'Which workflow should I look at?', index: 1, max: 4, allowText: true, options: flows.content.slice(0, 5).map((f) => ({ id: `workflow-${f.id}`, label: f.name })) });
          });
          flow = flows.content.find((f) => answer === `workflow-${f.id}`) ?? find(flows.content, answer) ?? flows.content[0];
          question += ` ${flow.name}`;
        }
        if (id && !flow && !system) flow = find(flows.content, 'Place Order') ?? flows.content[0];
        const inFlow = flow ? (await get<Flow>(`/products/${productId}/workflows/${flow.id}`)).systems ?? [] : [];
        const scope = system ? [system] : inFlow.map((x) => systems.content.find((s) => s.id === x.systemId)).filter((s): s is Sys => !!s);
        const kinds = kindsOf(question);
        const combined = kinds.length > 1 && !id;
        send('plan', { runId, steps: scope.map((s, i) => ({ id: `s${i}`, systemId: s.id, signal: 'health' })) });
        const rows = scope.map((s) => findingFor(runId, s, names, combined ? checksFor(s, kinds) : undefined, id));
        for (const row of rows) { await pause(260); send('system_result', row); }
        await pause(300);
        const about = id ?? flow?.name ?? system!.name;
        const bad = rows.some((r) => r.status === 'failed');
        send('answer', {
          runId,
          scope: { environmentId: body.environmentId, ...(id ? { identifier: id, identifierRole: found!.correlation ? 'correlation_id' : 'object_id' } : {}), ...(flow ? { workflowId: flow.id } : {}), ...(system ? { systemId: system.id } : {}), ...(body.timeFrom && body.timeTo ? { window: { from: body.timeFrom, to: body.timeTo } } : {}) },
          verdict: bad ? 'failed' : 'success',
          headline: id ? `${id} went through every system without an error` : bad ? `${about}: ${SLOW === about ? 'it' : SLOW} is slow and logging errors` : `${about}: no errors found`,
          ...(bad ? { cause: `${SLOW} times out calling Products DB.`, causeConfidence: 'inferred', impact: 'Requests still finish, but more slowly than yesterday.' } : {}),
          systems: rows, followUps: bad && flow ? [`Is ${SLOW} healthy? Check response time, error logs and open problems.`] : [],
        });
        send('usage', { runId, total: { input: 5200, output: 410 }, agents: [], reads: scope.length * Math.max(1, kinds.length), cost: { amount: 0.03, currency: 'USD', source: 'price_list' } });
        send('trace', trail(scope, scope.length * Math.max(1, kinds.length), SLOW));
      } catch (cause) {
        send('error', { code: 'mock', message: cause instanceof Error ? cause.message : 'The mock could not answer.' });
      }
      if (!signal.closed) controller.close();
    },
  });
  return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

// ---------------------------------------------------------------- wiring
function lazily(work: Promise<Response>): Response { return work as unknown as Response; } // the mock fetch awaits whatever a route returns

export function designRoute(method: string, path: string, body: Json): Response | undefined {
  const converted = /^\/products\/(\d+)\/prompts\/convert$/.exec(path);
  if (converted) return lazily(convertRoute(Number(converted[1]), body));
  if (/^\/products\/\d+\/prompts\/test$/.test(path)) return lazily(testRoute(body));
  const prompts = /^\/products\/(\d+)\/prompts(?:\/([^/]+))?$/.exec(path);
  if (prompts) return promptRoute(method, Number(prompts[1]), prompts[2] ? decodeURIComponent(prompts[2]) : undefined, body);
  const settings = /^\/organizations\/(\d+)\/(ai-model|connectors.*)$/.exec(path);
  if (settings) return lazily(settingsRoute(method, Number(settings[1]), settings[2], body));
  const ask = /^\/products\/(\d+)\/ask(?:\/([^/]+))?(\/clarification)?$/.exec(path);
  if (!ask) return undefined;
  if (!ask[2]) return askRoute(Number(ask[1]), body as unknown as AskRequest, { closed: false });
  if (ask[3]) { waiting.get(ask[2])?.(String(body.text ?? body.optionId)); waiting.delete(ask[2]); }
  return reply(undefined, 204);
}

/** ShopFlark on Dynatrace first, connected through dtctl, and the calls above. */
export function installDesign() {
  const product = addRecordedProduct(shopflark);
  Object.assign(product, { name: 'ShopFlark Dynatrace', investigationModeDefault: 'ai_assisted', setupCompleted: true });
  const org = product.organizationId as number;
  (shopflark.gets as unknown as Record<string, Tool[]>)[`/products/${product.id as number}/tools`].forEach((t) =>
    connections.set(`${org}/${t.id}`, { transport: 'cli', cliVersion: '0.40.0', capabilities: ALL_READS, secretRef: 'env:FLOWARK_DT_READ_TOKEN' }));
  setExtraRoutes(designRoute);
}
