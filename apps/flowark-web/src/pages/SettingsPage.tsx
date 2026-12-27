import { useState } from 'react';
import { useEnvironments, useEssentialSettings, useOrganizations, useSaveEssentialSettings, useTools, useUpdateProduct } from '../api/hooks';
import type { InvestigationMode } from '../api/types';
import { Suspense, lazy } from 'react';
import { useSearchParams } from 'react-router-dom';
import { DESIGN, POST_MVP } from '../design/mode';
import { AiModelSection } from '../components/settings/AiModelSection';
import { ConnectorsSection } from '../components/settings/ConnectorsSection';
import { Empty, ErrorAlert, Field, PageHead } from '../components/common';
import { StepActions } from '../components/StepActions';
import { RowActions } from '../components/ui';
import { useProduct } from '../product';

type Section = 'product' | 'teams' | 'pulse' | 'connectors' | 'pii' | 'ai' | 'deployment';

// Post-MVP mock only (mock-post build): the greyed sections become real screens, API Keys goes away, Flow Pulse is new.
const PostSettingsSection = lazy(() => import('../post/SettingsPost').then((m) => ({ default: m.PostSettingsSection })));
const POST_NAV: Array<{ group: string; items: Array<{ id: string; label: string; mvp: boolean }> }> = [
  { group: 'Essential', items: [{ id: 'product', label: 'Product', mvp: true }, { id: 'teams', label: 'Teams', mvp: true }] },
  { group: 'Monitoring', items: [{ id: 'pulse', label: 'Flow Pulse', mvp: true }] },
  { group: 'Analysis', items: [{ id: 'connectors', label: 'Connectors', mvp: true }, { id: 'pii', label: 'PII Masking', mvp: true }] },
  { group: 'Advanced', items: [{ id: 'ai', label: 'AI Model', mvp: true }, { id: 'deployment', label: 'Deployment', mvp: true }] },
];

const NAV: Array<{ group: string; items: Array<{ id: string; label: string; mvp: boolean }> }> = [
  { group: 'Essential', items: [{ id: 'product', label: 'Product', mvp: true }, { id: 'teams', label: 'Teams', mvp: true }] },
  { group: 'Analysis', items: [{ id: 'connectors', label: 'Connectors', mvp: true }, { id: 'pii', label: 'PII Masking', mvp: false }] },
  { group: 'Advanced', items: [{ id: 'ai', label: 'AI Model', mvp: true }, { id: 'keys', label: 'API Keys', mvp: false }, { id: 'deployment', label: 'Deployment', mvp: false }] },
];

function ProductSection() {
  const { product, productId } = useProduct();
  const envs = useEnvironments(productId).data ?? [];
  const tools = useTools(productId).data ?? [];
  const update = useUpdateProduct(productId);
  const orgName = (useOrganizations().data ?? []).find((o) => o.id === product.organizationId)?.name ?? '';
  const [name, setName] = useState(product.name);
  const [description, setDescription] = useState(product.description ?? '');
  const [envId, setEnvId] = useState(String(product.defaultEnvironmentId ?? ''));
  const [toolId, setToolId] = useState(String(product.defaultToolId ?? ''));
  const [mode, setMode] = useState<InvestigationMode>(product.investigationModeDefault ?? 'links_only');
  const submit = () =>
    update.mutate({
      name: name.trim(), description, investigationModeDefault: mode,
      defaultEnvironmentId: envId ? Number(envId) : null, defaultToolId: toolId ? Number(toolId) : null,
      ...(product.attributes ? { attributes: product.attributes } : {}),
      ...(product.dashboards ? { dashboards: product.dashboards } : {}),
      ...(product.metadata ? { metadata: product.metadata } : {}),
    });
  return (
    <div className="card stack">
      <h2>Product settings</h2>
      <div className="grid">
        <Field label="Organization"><input readOnly value={orgName} /></Field>
        <Field label="Product name"><input value={name} onChange={(e) => setName(e.target.value)} /></Field>
        <Field label="Description"><input value={description} onChange={(e) => setDescription(e.target.value)} /></Field>
        <Field label="Default environment">
          <select value={envId} onChange={(e) => setEnvId(e.target.value)}>
            <option value="">—</option>
            {envs.map((e) => <option key={e.id} value={e.id}>{e.name}</option>)}
          </select>
        </Field>
        <Field label="Default tool">
          <select value={toolId} onChange={(e) => setToolId(e.target.value)}>
            <option value="">—</option>
            {tools.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
          </select>
        </Field>
        <Field label="Investigation mode default">
          <select value={mode} onChange={(e) => setMode(e.target.value as InvestigationMode)}>
            <option value="links_only">Links only (safest: no data shared)</option>
            <option value="ai_assisted">AI Assisted (reads your log and APM tools, answers in plain words)</option>
            <option value="ai_assisted_rca" disabled>AI Assisted RCA (post-MVP)</option>
          </select>
        </Field>
      </div>
      <p className="muted small" style={{ margin: 0 }}>Tools are defined in Organizations; pick which ones this product uses in Setup, step 4. Product definition JSON is loaded in Setup, step 1.</p>
      <ErrorAlert error={update.error} />
      <StepActions onSave={submit} saving={update.isPending} saved={update.isSuccess} disabled={!name.trim()} />
    </div>
  );
}

function TeamsSection() {
  const { product, productId } = useProduct();
  const settings = useEssentialSettings(productId);
  const save = useSaveEssentialSettings(productId);
  const [teams, setTeams] = useState<string[] | null>(null);
  const [emails, setEmails] = useState<Record<string, string>>({});
  const [added, setAdded] = useState('');
  const [saved, setSaved] = useState(false);

  if (settings.data && teams === null) {
    setTeams(settings.data.teams);
    setEmails(settings.data.teamEmails ?? {});
  }
  const list = teams ?? [];
  const change = (fn: () => void) => { setSaved(false); fn(); };
  const submit = () =>
    save.mutate(
      { productName: settings.data?.productName ?? product.name, teams: list, theme: settings.data?.theme, teamEmails: emails },
      { onSuccess: () => setSaved(true) },
    );
  return (
    <div className="card stack">
      <h2>Teams</h2>
      <p className="muted small" style={{ margin: 0 }}>
        Teams group systems; a system&apos;s team is stored as its owner. The contact e-mail is kept here only and is not repeated on systems.
      </p>
      {list.length === 0 ? <Empty>No teams yet.</Empty> : (
        <table>
          <thead><tr><th style={{ width: '30%' }}>Team</th><th>Contact e-mail</th><th style={{ width: 70 }} /></tr></thead>
          <tbody>
            {list.map((t) => (
              <tr key={t}>
                <td>{t}</td>
                <td>
                  <input
                    type="email"
                    aria-label={`E-mail of ${t}`}
                    placeholder="team@company.com"
                    value={emails[t] ?? ''}
                    onChange={(e) => change(() => setEmails({ ...emails, [t]: e.target.value }))}
                  />
                </td>
                <td><RowActions name={t} onRemove={() => change(() => { setTeams(list.filter((x) => x !== t)); const { [t]: _gone, ...rest } = emails; setEmails(rest); })} /></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <div className="row">
        <input aria-label="New team" value={added} onChange={(e) => setAdded(e.target.value)} placeholder="Team name" style={{ maxWidth: 260 }} />
        <button className="primary icon-btn" disabled={!added.trim() || list.includes(added.trim())} onClick={() => change(() => { setTeams([...list, added.trim()]); setAdded(''); })}>Add team</button>
      </div>
      <ErrorAlert error={save.error} />
      <StepActions onSave={submit} saving={save.isPending} saved={saved} />
    </div>
  );
}

/** Settings as in the original wireframe: essentials work, post-MVP groups are listed but greyed out. */
export function SettingsPage() {
  const { productId } = useProduct();
  const [params] = useSearchParams();
  const [section, setSection] = useState<Section>(DESIGN && params.get('section') === 'connectors' ? 'connectors' : 'product');
  return (
    <div>
      <PageHead title="Settings" />
      <div style={{ display: 'grid', gridTemplateColumns: '200px 1fr', gap: 24 }}>
        <nav aria-label="Settings sections">
          {(POST_MVP ? POST_NAV : NAV).map((g) => (
            <div key={g.group}>
              <div className="nav-section" style={{ padding: '12px 8px 4px' }}>{g.group}</div>
              {g.items.map((i) => (
                <button
                  key={i.id}
                  className={`tab${section === i.id ? ' active' : ''}`}
                  style={{ display: 'block', width: '100%', textAlign: 'left', borderBottom: 'none', opacity: i.mvp ? 1 : 0.45, cursor: i.mvp ? 'pointer' : 'not-allowed' }}
                  disabled={!i.mvp}
                  title={i.mvp ? undefined : 'Not available yet'}
                  onClick={() => i.mvp && setSection(i.id as Section)}
                >
                  {i.label}{!i.mvp && <span className="badge warn" style={{ marginLeft: 6 }}>Post-MVP</span>}
                </button>
              ))}
            </div>
          ))}
        </nav>
        <div>
          {section === 'product' && <ProductSection key={productId} />}
          {section === 'teams' && <TeamsSection key={productId} />}
          {!POST_MVP && section === 'connectors' && <ConnectorsSection key={productId} />}
          {!POST_MVP && section === 'ai' && <AiModelSection key={productId} />}
          {POST_MVP && section !== 'product' && section !== 'teams' && <Suspense fallback={null}><PostSettingsSection section={section} /></Suspense>}
        </div>
      </div>
    </div>
  );
}
