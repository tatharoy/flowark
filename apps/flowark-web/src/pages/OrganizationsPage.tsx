import { useEffect, useState } from 'react';
import {
  useDeleteOrgEnvironment, useDeleteOrgTool, useDeleteOrganization, useDialects, useOrgEnvironments,
  useOrgTools, useOrgPlatforms, useSaveOrgPlatform, useDeleteOrgPlatform, useOrganization, useOrganizations, useProducts, useSaveOrgEnvironment, useSaveOrgTool, useSaveOrganization,
} from '../api/hooks';
import type { EnvironmentDto, OrganizationDto, PlatformDto } from '../api/types';
import { platformTypeLabel } from '../api/types';
import { PlatformForm } from '../components/PlatformForm';
import { Empty, ErrorAlert, Field, PageHead } from '../components/common';
import { StepActions } from '../components/StepActions';
import { useConfirm } from '../components/ConfirmDialog';
import { AddChoice, Ico, IconButton, RowActions } from '../components/ui';
import { JsonItemEditor, JsonUploadCard } from '../components/JsonDefinition';
import { ToolsEditor } from '../components/ToolsEditor';
import { blankRow, buildExistingRows, environmentUrls, purposeOf, ToolRow } from '../components/toolsEditorModel';

/** The organizations list: create one, or open one to manage what it owns. */
export function OrganizationsPage() {
  const orgs = useOrganizations();
  const save = useSaveOrganization();
  const remove = useDeleteOrganization();
  const confirm = useConfirm();
  const [name, setName] = useState('');
  const [openId, setOpenId] = useState<number | null>(null);
  const [creating, setCreating] = useState(false);
  // a deployment with no organization yet opens the form by itself: there is nothing else to do here
  const noOrganizations = !orgs.isLoading && (orgs.data ?? []).length === 0;
  const formOpen = creating || noOrganizations;

  const create = () => save.mutate({ body: { name: name.trim() } }, { onSuccess: (o) => { setName(''); setCreating(false); setOpenId(o.id); } });
  const cancel = () => { setName(''); setCreating(false); save.reset(); };

  if (openId) return <OrganizationDetail id={openId} onBack={() => setOpenId(null)} />;

  return (
    <div className="stack">
      <PageHead title="Organizations" description="An organization owns the environments and tools shared by its products. Most deployments need only one.">
        {!formOpen && <button className="primary" onClick={() => setCreating(true)}><Ico name="plus" /> New organization</button>}
      </PageHead>
      {formOpen && (
        <div className="card stack form-card" aria-label="New organization">
          <h2>New organization</h2>
          <Field label="New organization name">
            <input value={name} autoFocus={creating} onChange={(e) => setName(e.target.value)} placeholder="e.g. Retail Banking" />
          </Field>
          <ErrorAlert error={save.error} />
          <div className="actions">
            {!noOrganizations && <button onClick={cancel}>Cancel</button>}
            <button className="primary" onClick={create} disabled={save.isPending || !name.trim()}>Create organization</button>
          </div>
        </div>
      )}
      <ErrorAlert error={remove.error} />
      <div className="card">
        {orgs.isLoading ? (
          <Empty>Loading…</Empty>
        ) : (orgs.data ?? []).length === 0 ? (
          <Empty hint="Create the first organization above. It owns the environments and tools that its products share.">No organizations yet.</Empty>
        ) : (
          <table>
            <thead><tr><th>Name</th><th>Products</th><th>Environments</th><th>Tools</th><th /></tr></thead>
            <tbody>
              {orgs.data!.map((o: OrganizationDto) => (
                <tr key={o.id}>
                  <td style={{ fontWeight: 600 }}>
                    <button className="link" onClick={() => setOpenId(o.id)}>{o.name}</button>
                  </td>
                  <td>{o.productCount}</td>
                  <td>{o.environmentCount}</td>
                  <td>{o.toolCount}</td>
                  <td>
                    <RowActions
                      name={o.name}
                      onRemove={o.productCount === 0 && o.environmentCount === 0 && o.toolCount === 0
                        ? async () => { if (await confirm({ title: `Delete ${o.name}?`, body: 'The organization has no products, environments or tools, so nothing else changes.', confirmLabel: 'Delete organization', danger: true })) remove.mutate(o.id); }
                        : undefined}
                    />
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

function OrganizationDetail({ id, onBack }: { id: number; onBack: () => void }) {
  const org = useOrganization(id);
  const [tab, setTab] = useState<'environments' | 'tools' | 'platforms' | 'products'>('environments');
  if (!org.data) return <Empty>Loading…</Empty>;
  return (
    <div className="stack">
      <PageHead title={org.data.name}>
        <button onClick={onBack}>← All organizations</button>
      </PageHead>
      <div className="tabs" role="tablist">
        <button role="tab" aria-selected={tab === 'environments'} onClick={() => setTab('environments')}>Environments</button>
        <button role="tab" aria-selected={tab === 'tools'} onClick={() => setTab('tools')}>Tools</button>
        <button role="tab" aria-selected={tab === 'platforms'} onClick={() => setTab('platforms')}>Platforms</button>
        <button role="tab" aria-selected={tab === 'products'} onClick={() => setTab('products')}>Products</button>
      </div>
      {tab === 'environments' && <OrgEnvironments organizationId={id} />}
      {tab === 'tools' && <OrgTools organizationId={id} />}
      {tab === 'platforms' && <OrgPlatforms organizationId={id} />}
      {tab === 'products' && <OrgProducts organizationId={id} />}
    </div>
  );
}

function OrgEnvironments({ organizationId }: { organizationId: number }) {
  const envs = useOrgEnvironments(organizationId);
  const save = useSaveOrgEnvironment(organizationId);
  const remove = useDeleteOrgEnvironment(organizationId);
  const confirm = useConfirm();
  const [editing, setEditing] = useState<EnvironmentDto | 'new' | null>(null);
  const [id, setId] = useState<number | undefined>();
  const [name, setName] = useState('');
  const [label, setLabel] = useState('');
  const [multi, setMulti] = useState(false);
  const [justSaved, setJustSaved] = useState<string | null>(null);
  const open = (e: EnvironmentDto | 'new') => {
    setEditing(e);
    setJustSaved(null);
    save.reset();
    setId(e === 'new' ? undefined : e.id);
    setName(e === 'new' ? '' : e.name);
    setLabel(e === 'new' ? '' : e.label ?? '');
    setMulti(e === 'new' ? false : !!e.multiRegion);
  };
  // Saving closes the form: to change an environment again, pick Edit on its row; to add another, "+ Add environment".
  const submit = () =>
    save.mutate({ id, body: { name: name.trim(), label, multiRegion: multi } }, {
      onSuccess: () => { setEditing(null); setJustSaved(name.trim()); },
    });
  return (
    <div className="stack">
      <div className="row"><button className="primary" onClick={() => open('new')}>+ Add environment</button></div>
      {editing && (
        <div className="card stack" aria-label="Environment form">
          <div className="grid">
            <Field label="Name"><input value={name} onChange={(e) => setName(e.target.value)} /></Field>
            <Field label="Label"><input value={label} onChange={(e) => setLabel(e.target.value)} /></Field>
          </div>
          <label className="inline-check">
            <input type="checkbox" checked={multi} onChange={(e) => setMulti(e.target.checked)} /> Multi-region
          </label>
          <ErrorAlert error={save.error} />
          <StepActions onBack={() => setEditing(null)} onSave={submit} saving={save.isPending} disabled={!name.trim()} />
        </div>
      )}
      {justSaved && <div className="alert ok" role="status">Saved environment {justSaved}.</div>}
      <ErrorAlert error={remove.error} />
      <div className="card">
        {(envs.data ?? []).length === 0 ? <Empty>No environments.</Empty> : (
          <table>
            <thead><tr><th>Name</th><th>Label</th><th>Used by</th><th /></tr></thead>
            <tbody>
              {envs.data!.map((e) => (
                <tr key={e.id}>
                  <td style={{ fontWeight: 600 }}>{e.name}</td>
                  <td>{e.label || <span className="muted">—</span>}</td>
                  <td>{(e.productIds ?? []).length} product(s)</td>
                  <td>
                    <RowActions name={e.name} onEdit={() => open(e)} onRemove={async () => { if (await confirm({ title: `Delete ${e.name}?`, body: 'The environment is removed from the organization. It cannot be deleted while a product uses it.', confirmLabel: 'Delete environment', danger: true })) remove.mutate(e.id); }} />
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

/** Approved platforms of the organization: products pick which ones they use. */
function OrgPlatforms({ organizationId }: { organizationId: number }) {
  const platforms = useOrgPlatforms(organizationId);
  const envs = useOrgEnvironments(organizationId);
  const tools = useOrgTools(organizationId);
  const products = useProducts();
  const save = useSaveOrgPlatform(organizationId);
  const remove = useDeleteOrgPlatform(organizationId);
  const confirm = useConfirm();
  const [editing, setEditing] = useState<PlatformDto | 'new' | null>(null);
  const [jsonOf, setJsonOf] = useState<{ id: number; name: string } | 'upload' | null>(null);
  const base = `/organizations/${organizationId}/platforms`;
  const envName = (id: number) => envs.data?.find((e) => e.id === id)?.name ?? String(id);
  const productName = (id: number) => products.data?.find((p) => p.id === id)?.name ?? String(id);
  const onDelete = async (p: PlatformDto) => {
    const used = p.productIds ?? [];
    if (used.length > 0) {
      await confirm({
        title: `${p.name} cannot be deleted`,
        body: `It is used by ${used.map(productName).join(', ')}. Ask those products to stop using it first.`,
        blocked: true,
      });
      return;
    }
    if (await confirm({ title: `Delete ${p.name}?`, body: 'The platform is removed from the organization. No product uses it.', confirmLabel: 'Delete platform', danger: true })) remove.mutate(p.id);
  };
  return (
    <div className="stack">
      <div className="row"><AddChoice onManual={() => { setJsonOf(null); setEditing('new'); }} onJson={() => { setEditing(null); setJsonOf('upload'); }} /></div>
      <p className="muted">Platforms approved by the organization. A product chooses the ones it uses in its own Platforms page.</p>
      {jsonOf === 'upload' && (
        <JsonUploadCard kind="platform" schemaDef="platform" scopeNote="All of the organization's platforms" base={base} scope={['org', organizationId]}
          onDone={() => setJsonOf(null)} />
      )}
      {jsonOf && jsonOf !== 'upload' && (
        <JsonItemEditor key={jsonOf.id} kind="platform" schemaDef="platform" name={jsonOf.name} id={jsonOf.id} base={base} scope={['org', organizationId]} onDone={() => setJsonOf(null)} />
      )}
      {editing && (
        <PlatformForm
          key={editing === 'new' ? 'new' : editing.id}
          initial={editing === 'new' ? undefined : editing}
          tools={tools.data ?? []}
          environments={envs.data ?? []}
          save={save}
          onDone={() => setEditing(null)}
        />
      )}
      <ErrorAlert error={remove.error} />
      <div className="card">
        {(platforms.data ?? []).length === 0 ? <Empty>No platforms.</Empty> : (
          <table>
            <thead><tr><th>Name</th><th>Deployment</th><th>Type</th><th>Locations</th><th>Environments</th><th>Used by</th><th /></tr></thead>
            <tbody>
              {platforms.data!.map((p) => (
                <tr key={p.id}>
                  <td style={{ fontWeight: 600 }}>{p.name}</td>
                  <td>{p.deploymentModel}{p.provider ? `, ${p.provider}` : ''}</td>
                  <td>{p.type ? platformTypeLabel(p.type) : '—'}</td>
                  <td>{(p.locations ?? []).map((l) => <span key={l.name} className={`badge${l.default ? ' info' : ''}`} style={{ marginRight: 4 }}>{l.name}</span>)}</td>
                  <td>{(p.environmentIds ?? []).length === 0 ? <span className="muted">all</span> : p.environmentIds!.map(envName).join(', ')}</td>
                  <td>{(p.productIds ?? []).length} product(s)</td>
                  <td style={{ whiteSpace: 'nowrap' }}>
                    <IconButton icon="code" label="Edit as JSON" title={`Edit ${p.name} as JSON`} onClick={() => { setEditing(null); setJsonOf({ id: p.id, name: p.name }); }} />
                    <RowActions name={p.name} onEdit={() => { setJsonOf(null); setEditing(p); }} onRemove={() => onDelete(p)} />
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

/** Same editor as the Setup wizard's Tools step (purpose, address mode, link template), but organization-scoped:
 * every product in the organization shares what is saved here. */
function OrgTools({ organizationId }: { organizationId: number }) {
  const toolsQuery = useOrgTools(organizationId);
  const envQuery = useOrgEnvironments(organizationId);
  const envs = envQuery.data ?? [];
  const save = useSaveOrgTool(organizationId);
  const remove = useDeleteOrgTool(organizationId);
  const confirm = useConfirm();
  const dialects = useDialects();
  const [rows, setRows] = useState<ToolRow[] | null>(null);
  const [selected, setSelected] = useState(0);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const [savedAt, setSavedAt] = useState(0);

  useEffect(() => {
    if (toolsQuery.data && envQuery.data && !toolsQuery.isFetching && !envQuery.isFetching && !rows) {
      setRows(buildExistingRows(toolsQuery.data, envQuery.data));
    }
  }, [toolsQuery.data, envQuery.data, toolsQuery.isFetching, envQuery.isFetching, rows]);

  if (!rows) return <Empty>Loading…</Empty>;

  const patch = (i: number, p: Partial<ToolRow>) => { setSavedAt(0); setRows(rows.map((r, x) => (x === i ? { ...r, ...p } : r))); };

  /** Saves the tool chosen with the radio button; the other rows keep whatever is typed in them. */
  const save2 = async () => {
    setError(null);
    const r = rows[Math.min(selected, rows.length - 1)];
    if (!r) return;
    if (!r.name.trim() || !r.baseUrl.trim()) { setError(new Error(`${r.name || 'The tool'} needs a name and a default address.`)); return; }
    setBusy(true);
    try {
      const saved = await save.mutateAsync({
        id: r.id,
        body: {
          name: r.name.trim(), vendor: r.vendor, category: r.category, links: r.links?.length ? r.links : purposeOf(r.category, r.links).links, baseUrl: r.baseUrl.trim(),
          ...(r.template.trim() ? { searchUrlTemplate: r.template.trim() } : {}),
          environments: environmentUrls(r, envs),
          metadata: { ...(r.metadata ?? {}), addressMode: r.mode },
        },
      });
      setRows(rows.map((x) => (x === r ? { ...r, id: saved.id, status: 'Saved', editing: false } : x)));
      setSavedAt(Date.now());
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  };

  const edit = (i: number) => { setSelected(i); setSavedAt(0); patch(i, { editing: true }); };

  /** Drops what was typed in the selected saved tool and shows it as it is stored. */
  const cancelEdit = () => {
    const r = rows[Math.min(selected, rows.length - 1)];
    const stored = r?.id ? toolsQuery.data?.find((t) => t.id === r.id) : undefined;
    if (!r || !stored) return;
    setRows(rows.map((x) => (x === r ? buildExistingRows([stored], envs)[0] : x)));
    setError(null);
  };
  const current = rows[Math.min(selected, rows.length - 1)];

  const onDelete = async (i: number) => {
    const r = rows[i];
    if (!r.id) { setRows(rows.filter((_, x) => x !== i)); setSelected(0); return; } // not saved yet: just drop the row
    if (!(await confirm({ title: `Delete ${r.name}?`, body: 'The tool is removed from the organization. It cannot be deleted while a product uses it.', confirmLabel: 'Delete tool', danger: true }))) return;
    remove.mutate(r.id, { onSuccess: () => { setRows(rows.filter((_, x) => x !== i)); setSelected(0); } });
  };

  return (
    <div className="stack">
      <ToolsEditor
        rows={rows}
        selected={selected}
        onSelect={setSelected}
        onPatch={patch}
        onAddRow={() => { setRows([...rows, blankRow(`new-${Date.now()}`)]); setSelected(rows.length); setSavedAt(0); }}
        onDelete={onDelete}
        onEdit={edit}
        envs={envs}
        dialects={dialects.data}
        lead="Pick the tools your support teams already use and say what each one is for. Every product in this organization shares this list; a product can still add its own attribute entries for one (its own Splunk index, for example)."
        scopeNote={`Used by ${toolsQuery.data?.length ? new Set(toolsQuery.data.flatMap((t) => t.productIds ?? [])).size : 0} product(s), ${rows.filter((r) => r.id).length} tool(s) in this organization`}
      />
      <div className="card soft">
        <ErrorAlert error={error} />
        <ErrorAlert error={remove.error} />
        <StepActions onSave={save2} saving={busy} saved={savedAt > 0 && !error} saveLabel="Save tool"
          disabled={!!current?.id && !current.editing}
          extra={current?.id && current.editing ? <button onClick={cancelEdit}>Cancel edit</button> : undefined} />
      </div>
    </div>
  );
}

function OrgProducts({ organizationId }: { organizationId: number }) {
  const products = useProducts();
  const ofOrg = (products.data ?? []).filter((p) => p.organizationId === organizationId);
  return (
    <div className="stack">
      <p className="muted">Products of this organization. Create one from &ldquo;+ New product&rdquo; in the sidebar.</p>
      <div className="card">
        {ofOrg.length === 0 ? <Empty>No products in this organization yet.</Empty> : (
          <table>
            <thead><tr><th>Name</th><th>Environments used</th><th>Tools used</th></tr></thead>
            <tbody>
              {ofOrg.map((p) => (
                <tr key={p.id}>
                  <td style={{ fontWeight: 600 }}>{p.name}</td>
                  <td>{(p.environmentIds ?? []).length}</td>
                  <td>{(p.toolIds ?? []).length}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
