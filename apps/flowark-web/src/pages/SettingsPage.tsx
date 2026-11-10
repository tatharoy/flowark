import { useState } from 'react';
import {
  useDeleteEnvironment, useEnvironments, useEssentialSettings, useSaveEnvironment, useSaveEssentialSettings, useTools,
  useUpdateProduct,
} from '../api/hooks';
import type { EnvironmentDto, InvestigationMode } from '../api/types';
import { Empty, ErrorAlert, Field, PageHead } from '../components/common';
import { StepActions } from '../components/StepActions';
import { RowActions } from '../components/ui';
import { useProduct } from '../product';

type Section = 'product' | 'environments' | 'teams';

const NAV: Array<{ group: string; items: Array<{ id: string; label: string; mvp: boolean }> }> = [
  { group: 'Essential', items: [{ id: 'product', label: 'Product', mvp: true }, { id: 'environments', label: 'Environments', mvp: true }, { id: 'teams', label: 'Teams', mvp: true }] },
  { group: 'Analysis', items: [{ id: 'connectors', label: 'Connectors', mvp: false }, { id: 'pii', label: 'PII Masking', mvp: false }] },
  { group: 'Advanced', items: [{ id: 'ai', label: 'AI Model', mvp: false }, { id: 'keys', label: 'API Keys', mvp: false }, { id: 'deployment', label: 'Deployment', mvp: false }] },
];

function ProductSection() {
  const { product, productId } = useProduct();
  const envs = useEnvironments(productId).data ?? [];
  const tools = useTools(productId).data ?? [];
  const update = useUpdateProduct(productId);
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
            <option value="ai_assisted" disabled>Deterministic and AI-assisted (post-MVP)</option>
          </select>
        </Field>
      </div>
      <p className="muted small" style={{ margin: 0 }}>Tools are managed in Setup, step 4. Product definition JSON is loaded in Setup, step 1.</p>
      <ErrorAlert error={update.error} />
      <StepActions onSave={submit} saving={update.isPending} saved={update.isSuccess} disabled={!name.trim()} />
    </div>
  );
}

function EnvironmentsSection() {
  const { productId } = useProduct();
  const envs = useEnvironments(productId);
  const save = useSaveEnvironment(productId);
  const remove = useDeleteEnvironment(productId);
  const [editing, setEditing] = useState<EnvironmentDto | 'new' | null>(null);
  const [id, setId] = useState<number | undefined>();
  const [name, setName] = useState('');
  const [label, setLabel] = useState('');
  const [multi, setMulti] = useState(false);
  const [saved, setSaved] = useState(false);
  const open = (e: EnvironmentDto | 'new') => {
    setEditing(e);
    setSaved(false);
    setId(e === 'new' ? undefined : e.id);
    setName(e === 'new' ? '' : e.name);
    setLabel(e === 'new' ? '' : e.label ?? '');
    setMulti(e === 'new' ? false : !!e.multiRegion);
  };
  const submit = (close: boolean) =>
    save.mutate({ id, body: { name: name.trim(), label, multiRegion: multi } }, {
      onSuccess: (r) => { setId(r.id); setSaved(true); if (close) setEditing(null); },
    });
  return (
    <div className="stack">
      <div className="row"><button className="primary" onClick={() => open('new')}>+ Add environment</button></div>
      {editing && (
        <div className="card stack" aria-label="Environment form">
          <div className="grid">
            <Field label="Name"><input value={name} onChange={(e) => { setName(e.target.value); setSaved(false); }} /></Field>
            <Field label="Label"><input value={label} onChange={(e) => { setLabel(e.target.value); setSaved(false); }} /></Field>
          </div>
          <label className="inline-check">
            <input type="checkbox" checked={multi} onChange={(e) => { setMulti(e.target.checked); setSaved(false); }} /> Multi-region (attribute fields and dashboards can be scoped to a region)
          </label>
          <ErrorAlert error={save.error} />
          <StepActions onBack={() => setEditing(null)} onSave={() => submit(false)} onContinue={() => submit(true)} continueLabel="Save and close" saving={save.isPending} saved={saved} disabled={!name.trim()} />
        </div>
      )}
      <ErrorAlert error={remove.error} />
      <div className="card">
        {(envs.data ?? []).length === 0 ? <Empty>No environments.</Empty> : (
          <table>
            <thead><tr><th>Name</th><th>Label</th><th>Regions</th><th>Status</th><th /></tr></thead>
            <tbody>
              {envs.data!.map((e) => (
                <tr key={e.id}>
                  <td style={{ fontWeight: 600 }}>{e.name}</td>
                  <td><span className="badge info">{e.label || e.name.toUpperCase()}</span></td>
                  <td>{e.multiRegion ? <span className="badge info">multi-region</span> : <span className="muted">single</span>}</td>
                  <td><span className="badge ok">Active</span></td>
                  <td>
                    <RowActions name={e.name} onEdit={() => open(e)} onRemove={() => { if (window.confirm(`Remove ${e.name}?`)) remove.mutate(e.id); }} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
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
  const [section, setSection] = useState<Section>('product');
  return (
    <div>
      <PageHead title="Settings" />
      <div style={{ display: 'grid', gridTemplateColumns: '200px 1fr', gap: 24 }}>
        <nav aria-label="Settings sections">
          {NAV.map((g) => (
            <div key={g.group}>
              <div className="nav-section" style={{ padding: '12px 8px 4px' }}>{g.group}</div>
              {g.items.map((i) => (
                <button
                  key={i.id}
                  className={`tab${section === i.id ? ' active' : ''}`}
                  style={{ display: 'block', width: '100%', textAlign: 'left', borderBottom: 'none', opacity: i.mvp ? 1 : 0.45, cursor: i.mvp ? 'pointer' : 'not-allowed' }}
                  disabled={!i.mvp}
                  title={i.mvp ? undefined : 'Not available in the Links-Only MVP'}
                  onClick={() => i.mvp && setSection(i.id as Section)}
                >
                  {i.label}{!i.mvp && <span className="badge warn" style={{ marginLeft: 6 }}>Post-MVP</span>}
                </button>
              ))}
            </div>
          ))}
        </nav>
        <div>
          {section === 'product' && <ProductSection />}
          {section === 'environments' && <EnvironmentsSection />}
          {section === 'teams' && <TeamsSection />}
        </div>
      </div>
    </div>
  );
}
