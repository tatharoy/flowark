import { useState } from 'react';
import {
  useDeletePlatform, useEnvironments, usePlatforms, useProductScope, useSavePlatform, useStopUsingPlatform, useSystems,
  useTools, useUsePlatform,
} from '../api/hooks';
import type { AttributeEntry, PlatformDto } from '../api/types';
import { platformTypeLabel } from '../api/types';
import { AttributesEditor, cleanAttributes } from '../components/AttributesEditor';
import { useConfirm } from '../components/ConfirmDialog';
import { DiscoverWithAi } from '../components/DiscoverWithAi';
import { ErrorAlert, PageHead } from '../components/common';
import { DataTable, type Column } from '../components/DataTable';
import { PlatformForm } from '../components/PlatformForm';
import { StepActions } from '../components/StepActions';
import { AddChoice, IconButton, RowActions } from '../components/ui';
import { JsonItemEditor, JsonUploadCard } from '../components/JsonDefinition';
import { useProduct } from '../product';

export { toDraft, toRequest } from '../components/PlatformForm';

const isPrivate = (p: PlatformDto) => p.ownerProductId != null;

/** What a product may change on an organization platform: only its own attribute entries. */
function OwnValues({ platform, scopeId, onDone }: { platform: PlatformDto; scopeId: number; onDone: () => void }) {
  const { productId } = useProduct();
  const tools = useTools(productId).data ?? [];
  const environments = useEnvironments(productId).data ?? [];
  const use = useUsePlatform(productId);
  const [attrs, setAttrs] = useState<AttributeEntry[]>(platform.productAttributes ?? []);
  const [saved, setSaved] = useState(false);
  const submit = (close: boolean) =>
    use.mutate({ id: scopeId, body: { attributes: cleanAttributes(attrs) } }, { onSuccess: () => { setSaved(true); if (close) onDone(); } });
  const envName = (id: number) => environments.find((e) => e.id === id)?.name ?? String(id);
  return (
    <div className="card stack" aria-label="Edit own values">
      <h2>Edit own values: {platform.name}</h2>
      <p className="muted">
        Shared by the organization, so its definition is read-only here. Values below apply to this product only and win over the organization's.
      </p>
      <div className="editor">
        <div className="editor-title">Organization values (read-only)</div>
        <div className="small">
          {platform.deploymentModel}{platform.provider ? ` · ${platform.provider}` : ''}
          {' · '}locations: {(platform.locations ?? []).map((l) => l.name).join(', ') || '—'}
          {' · '}environments: {(platform.environmentIds ?? []).length === 0 ? 'all' : platform.environmentIds!.map(envName).join(', ')}
        </div>
        {(platform.attributes ?? []).map((a, i) => (
          <div key={i} className="small">{a.tool ?? a.type ?? 'any tool'}: {(a.fields ?? []).length} field(s)</div>
        ))}
      </div>
      <AttributesEditor value={attrs} onChange={(v) => { setSaved(false); setAttrs(v); }} tools={tools} environments={environments} />
      <ErrorAlert error={use.error} />
      <StepActions onBack={onDone} onSave={() => submit(false)} onContinue={() => submit(true)} saving={use.isPending} saved={saved} />
    </div>
  );
}

export function PlatformsPage() {
  const { productId, product } = useProduct();
  const platforms = usePlatforms(productId);
  const environments = useEnvironments(productId);
  const tools = useTools(productId);
  const scope = useProductScope(productId);
  const save = useSavePlatform(productId);
  const remove = useDeletePlatform(productId);
  const stop = useStopUsingPlatform(productId);
  const use = useUsePlatform(productId);
  const confirm = useConfirm();
  const systems = useSystems(productId, {}).data?.content ?? [];
  const [editing, setEditing] = useState<PlatformDto | 'new' | null>(null);
  const [jsonOf, setJsonOf] = useState<{ id: number; name: string } | 'upload' | null>(null);
  const base = `/products/${productId}/platforms`;
  const [picking, setPicking] = useState(false);
  const envName = (id: number) => environments.data?.find((e) => e.id === id)?.name ?? String(id);
  const envsOf = (p: PlatformDto) => ((p.environmentIds ?? []).length === 0 ? 'all' : p.environmentIds!.map(envName).join(', '));
  const systemsOfPlatform = (p: PlatformDto) => systems.filter((x) => x.platformId === p.id).map((x) => x.name);
  const available = (scope.data?.platforms ?? []).filter((s) => !s.used && !s.privateToProduct);
  const scopeIdOf = (p: PlatformDto) => (scope.data?.platforms ?? []).find((s) => s.name === p.name && !s.privateToProduct)?.id ?? p.id;

  const onDelete = async (p: PlatformDto) => {
    const using = systemsOfPlatform(p);
    const priv = isPrivate(p);
    if (using.length > 0) {
      await confirm({
        title: `${p.name} cannot be ${priv ? 'deleted' : 'removed'}`,
        body: `These systems run on it: ${using.join(', ')}. Move them to another platform first.`,
        blocked: true,
      });
      return;
    }
    const ok = priv
      ? await confirm({ title: `Delete ${p.name}?`, body: 'This platform belongs to this product only. It is deleted for good.', confirmLabel: 'Delete platform', danger: true })
      : await confirm({ title: `Remove ${p.name} from this product?`, body: 'The product stops using this organization platform. The platform stays in the organization and other products are not affected.', confirmLabel: 'Remove from product', danger: true });
    if (!ok) return;
    if (priv) remove.mutate(p.id); else stop.mutate(scopeIdOf(p));
  };

  const columns: Array<Column<PlatformDto>> = [
    { id: 'name', header: 'Name', width: 190, value: (p) => p.name, cell: (p) => <strong>{p.name}</strong> },
    {
      id: 'owner', header: 'Owner', width: 140, value: (p) => (isPrivate(p) ? 'This product only' : 'Organization'),
      cell: (p) => <span className={`badge${isPrivate(p) ? '' : ' info'}`}>{isPrivate(p) ? 'This product only' : 'Organization'}</span>,
    },
    { id: 'model', header: 'Model', width: 120, value: (p) => `${p.deploymentModel}${p.provider ? ` ${p.provider}` : ''}`, cell: (p) => `${p.deploymentModel}${p.provider ? ` · ${p.provider}` : ''}` },
    { id: 'type', header: 'Type', width: 160, value: (p) => platformTypeLabel(p.type), cell: (p) => (p.type ? platformTypeLabel(p.type) : '—') },
    {
      id: 'locations', header: 'Locations', width: 170, value: (p) => (p.locations ?? []).map((l) => l.name).join(' '),
      cell: (p) => (p.locations ?? []).map((l) => <span key={l.name} className={`badge${l.default ? ' info' : ''}`} style={{ marginRight: 4 }}>{l.name}{l.default ? ' ★' : ''}</span>),
    },
    { id: 'envs', header: 'Environments', width: 180, value: envsOf, cell: (p) => (envsOf(p) === 'all' ? <span className="muted">all</span> : envsOf(p)) },
    {
      id: 'own', header: 'Own values', width: 120, value: (p) => String((p.productAttributes ?? []).length),
      cell: (p) => ((p.productAttributes ?? []).length > 0 ? <span className="badge">{p.productAttributes!.length} own</span> : <span className="muted">—</span>),
    },
    { id: 'systems', header: 'Systems', width: 260, value: (p) => systemsOfPlatform(p).join(', '), cell: (p) => <span className="small">{systemsOfPlatform(p).join(', ') || <span className="muted">none</span>}</span> },
    {
      id: 'actions', header: '', width: 130,
      cell: (p) => (
        <span className="row-actions">
          {/* JSON only for this product's own platforms: an organization platform is changed in Organizations */}
          {isPrivate(p) && <IconButton icon="code" label="Edit as JSON" title={`Edit ${p.name} as JSON`} onClick={() => { setEditing(null); setJsonOf({ id: p.id, name: p.name }); }} />}
          <RowActions name={p.name} onEdit={() => { setJsonOf(null); setEditing(p); }} onRemove={() => onDelete(p)} />
        </span>
      ),
    },
  ];

  return (
    <div>
      <PageHead title="Platforms">
        <button onClick={() => setPicking((v) => !v)}>Use an organization platform</button>
        <AddChoice onManual={() => { setJsonOf(null); setEditing('new'); }} onJson={() => { setEditing(null); setJsonOf('upload'); }} />
      </PageHead>
      <DiscoverWithAi productId={productId} productName={product.name} only="systems-discovery" collapsed />
      <p className="muted">
        Where systems run. A system is available in the environments of its platform. Add creates a platform for this product
        only; organization platforms are added and changed in Organizations.
      </p>
      {jsonOf === 'upload' && (
        <JsonUploadCard kind="private platform" schemaDef="platform" scopeNote="All of this product's private platforms (organization platforms are not included)" base={base} scope={['product', productId]}
          onDone={() => setJsonOf(null)} />
      )}
      {jsonOf && jsonOf !== 'upload' && (
        <JsonItemEditor key={jsonOf.id} kind="platform" schemaDef="platform" name={jsonOf.name} id={jsonOf.id} base={base} scope={['product', productId]} onDone={() => setJsonOf(null)} />
      )}
      {picking && (
        <div className="card stack" aria-label="Organization platforms">
          <h2>Organization platforms</h2>
          {available.length === 0 ? (
            <p className="muted">Every platform of the organization is already used by this product.</p>
          ) : (
            available.map((s) => (
              <div key={s.id} className="row">
                <strong>{s.name}</strong>
                <span className="muted small">used by {s.productCount} product(s)</span>
                <button className="small primary" onClick={() => use.mutate({ id: s.id })}>Use {s.name}</button>
              </div>
            ))
          )}
          <ErrorAlert error={use.error} />
        </div>
      )}
      {editing && editing !== 'new' && !isPrivate(editing) ? (
        <OwnValues key={editing.id} platform={editing} scopeId={scopeIdOf(editing)} onDone={() => setEditing(null)} />
      ) : editing ? (
        <PlatformForm
          key={editing === 'new' ? 'new' : editing.id}
          title={editing === 'new' ? 'Add a private platform' : undefined}
          initial={editing === 'new' ? undefined : editing}
          tools={tools.data ?? []}
          environments={environments.data ?? []}
          save={save}
          onDone={() => setEditing(null)}
        />
      ) : null}
      <ErrorAlert error={remove.error ?? stop.error} />
      <div className="card">
        <DataTable
          rows={platforms.data ?? []}
          columns={columns}
          rowKey={(p) => p.id}
          storageKey="platforms-v2"
          placeholder="Search platforms, systems, environments…"
          empty={(platforms.data ?? []).length === 0 ? 'No platforms yet. Use one of the organization\'s platforms or add a private one before adding systems.' : undefined}
        />
      </div>
    </div>
  );
}
