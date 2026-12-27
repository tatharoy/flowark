// Records the API responses the web app needs, from a running API with the seeded demo data, into
// src/mock/recorded.json. The mock build (npm run build:mock) replays them in the browser, so the mock always shows the
// same data and screens as the real app.
//
// Usage: start a fresh API (default profile, seed enabled), then
//   node scripts/record-mock-data.mjs [http://localhost:8080]
// One more product for the app mock only (ShopFlark on Dynatrace), after loading it into the same fresh API with
// shopflark/scripts/load-flowark-minikube.py and a made-up address (DT_ENV_URL=https://abc12345.live.dynatrace.com):
//   node scripts/record-mock-data.mjs http://localhost:8080 "ShopFlark Minikube Dynatrace" shopflark.json
import { writeFileSync } from 'node:fs';
// the sample logs of the Template library (TypeScript source; Node strips the types)
const { LOG_TEMPLATES } = await import('../src/utils/templates.ts');

const API = (process.argv[2] ?? process.env.FLOWARK_API_URL ?? 'http://localhost:8080') + '/api/v1';
const IDENTIFIER = 'corr-abc-123';
const ONLY = process.argv[3];  // record this product alone, without what every product shares
const FILE = process.argv[4] ?? 'recorded.json';

async function get(path, accept = 'application/json') {
  const r = await fetch(API + path, { headers: { Accept: accept } });
  if (!r.ok) throw new Error(`GET ${path} -> ${r.status}`);
  return r.json();
}
async function call(method, path, body) {
  const r = await fetch(API + path, { method, headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body: JSON.stringify(body) });
  const text = await r.text();
  return { status: r.status, body: text ? JSON.parse(text) : null };
}

const out = { recordedAt: new Date().toISOString(), identifier: IDENTIFIER, gets: {}, investigations: {}, contexts: {}, attributes: {}, detects: {} };
out.gets['/products'] = (await get('/products')).filter((p) => !ONLY || p.name === ONLY);
if (!out.gets['/products'].length) throw new Error(`no product named ${ONLY}`);
if (ONLY) out.organization = await get(`/organizations/${out.gets['/products'][0].organizationId}`);
if (!ONLY) {
out.gets['/catalog/dialects'] = await get('/catalog/dialects');
out.gets['/schemas/product-definition'] = await get('/schemas/product-definition', 'application/schema+json');

// the onboarding prompts: the list, each Copilot file as text and each Claude skill zip as base64 (the mock serves them offline)
out.gets['/onboarding/prompts'] = await get('/onboarding/prompts');
for (const prompt of out.gets['/onboarding/prompts']) {
  const copilot = await fetch(`${API}/onboarding/prompts/${prompt.name}/copilot`);
  if (!copilot.ok) throw new Error(`GET copilot ${prompt.name} -> ${copilot.status}`);
  out.gets[`/onboarding/prompts/${prompt.name}/copilot`] = await copilot.text();
  if (prompt.cursorFileName) {
    const cursor = await fetch(`${API}/onboarding/prompts/${prompt.name}/cursor`);
    if (!cursor.ok) throw new Error(`cursor rule ${prompt.name}: ${cursor.status}`);
    out.gets[`/onboarding/prompts/${prompt.name}/cursor`] = await cursor.text();
  }
  const skill = await fetch(`${API}/onboarding/prompts/${prompt.name}/claude`);
  if (!skill.ok) throw new Error(`GET claude ${prompt.name} -> ${skill.status}`);
  out.gets[`/onboarding/prompts/${prompt.name}/claude`] = Buffer.from(await skill.arrayBuffer()).toString('base64');
}

// Data export (PR-18): the status, and for every target and content the preview and the script itself, so the page and its
// downloads work offline. The mock reports an in-memory H2 database, so the warning of the page shows.
out.gets['/export/status'] = await get('/export/status');
out.exports = {};
for (const target of ['postgresql', 'mysql', 'oracle']) {
  for (const content of ['data', 'full']) {
    const query = `?target=${target}&content=${content}`;
    const script = await fetch(`${API}/export/script${query}`);
    if (!script.ok) throw new Error(`GET export script ${query} -> ${script.status}`);
    out.exports[`${target}|${content}`] = { preview: await get(`/export/preview${query}`), script: await script.text() };
  }
}
}

for (const product of out.gets['/products']) {
  const p = `/products/${product.id}`;
  for (const part of ['environments', 'tools', 'platforms', 'setup/state', 'settings/essential', 'configuration', 'workflows/ai-prompt-template']) {
    out.gets[`${p}/${part}`] = await get(`${p}/${part}`);
  }
  out.gets[`${p}/systems`] = await get(`${p}/systems?size=200&sort=name,asc`);
  out.gets[`${p}/workflows`] = await get(`${p}/workflows?size=200&sort=name,asc`);
  const envs = out.gets[`${p}/environments`];
  const systems = out.gets[`${p}/systems`].content;
  const workflows = out.gets[`${p}/workflows`].content;
  for (const w of workflows) {
    out.gets[`${p}/workflows/${w.id}`] = await get(`${p}/workflows/${w.id}`);
    out.gets[`${p}/workflows/${w.id}/topology`] = await get(`${p}/workflows/${w.id}/topology`);
    for (const env of envs) out.gets[`${p}/workflows/${w.id}/topology?environmentId=${env.id}`] = await get(`${p}/workflows/${w.id}/topology?environmentId=${env.id}`);
  }
  for (const env of envs) {
    // variants: Errors only (|err) and showing systems that are not deployed (|all); the plain request has no suffix
    const inv = async (key, body) => {
      const send = (suffix, extra) => call('POST', `${p}/investigations`, { ...body, ...extra, environmentId: env.id }).then((r) => { out.investigations[`${product.id}|${key}|${env.id}${suffix}`] = r; });
      await send('', {});
      await send('|err', { errorsOnly: true });
      if (body.workflowId) await send('|all', { showUndeployed: true });
    };
    await inv('id', { identifier: IDENTIFIER });
    for (const w of workflows) {
      await inv(`id|w${w.id}`, { identifier: IDENTIFIER, workflowId: w.id });
      await inv(`w${w.id}`, { workflowId: w.id });
    }
    const attr = async (key, path) => {
      const r = await fetch(API + path, { headers: { Accept: 'application/json' } });
      out.attributes[key] = { status: r.status, body: await r.json().catch(() => null) };
    };
    await attr(`${p}/attributes?environmentId=${env.id}`, `${p}/attributes?environmentId=${env.id}`);
    for (const s of systems) {
      await attr(`${p}/systems/${s.id}/attributes?environmentId=${env.id}`, `${p}/systems/${s.id}/attributes?environmentId=${env.id}`);
    }
    for (const s of systems) {
      await inv(`id|s${s.id}`, { identifier: IDENTIFIER, systemId: s.id });
      await inv(`s${s.id}`, { systemId: s.id });
      const r = await fetch(`${API}${p}/investigations/context?systemId=${s.id}&environmentId=${env.id}`, { headers: { Accept: 'application/json' } });
      out.contexts[`${product.id}|${s.id}|${env.id}`] = { status: r.status, body: await r.json().catch(() => null) };
    }
  }
}
// what the sample detector proposes for each starter sample (the mock answers pasted samples from these)
const first = out.gets['/products'][0].id;
for (const t of ONLY ? [] : LOG_TEMPLATES) {
  const r = await call('POST', `/products/${first}/attributes/detect`, { sample: t.sample });
  out.detects[t.sample] = r.body;
}
writeFileSync(new URL(`../src/mock/${FILE}`, import.meta.url), JSON.stringify(out));
console.log(`recorded ${Object.keys(out.gets).length} reads, ${Object.keys(out.investigations).length} investigations, ${Object.keys(out.contexts).length} context previews, ${Object.keys(out.attributes).length} attribute views, ${Object.keys(out.detects).length} detections`);
