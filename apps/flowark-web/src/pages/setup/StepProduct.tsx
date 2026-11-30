import { useState } from 'react';
import { Link } from 'react-router-dom';
import {
  useEssentialSettings, useOrganizations, usePlatforms, useProductScope, useSaveEssentialSettings, useStopUsingEnvironment,
  useUpdateProduct, useUseEnvironment,
} from '../../api/hooks';
import type { SetupData } from '../../api/types';
import { StepActions } from '../../components/StepActions';
import { ErrorAlert, Field } from '../../components/common';
import { useProduct } from '../../product';
import { TagList } from './TagList';

/** Step 1: product name, description, where Flowark runs, environments, teams, and loading a whole product from JSON. */
export function StepProduct({ data, setData, onBack, onSaved, saving }: {
  data: SetupData;
  setData: (d: SetupData) => void;
  onBack: () => void;
  /** Called after the product is saved; `advance` is true for Save and continue. */
  onSaved: (advance: boolean) => void;
  saving: boolean;
}) {
  const { product, productId } = useProduct();
  const scope = useProductScope(productId);
  const useEnv = useUseEnvironment(productId);
  const stopUsingEnv = useStopUsingEnvironment(productId);
  const settings = useEssentialSettings(productId);
  const saveSettings = useSaveEssentialSettings(productId);
  const platforms = usePlatforms(productId);
  const update = useUpdateProduct(productId);
  const [description, setDescription] = useState(product.description ?? '');
  const teams = settings.data?.teams ?? [];
  const orgName = (useOrganizations().data ?? []).find((o) => o.id === (product.organizationId ?? scope.data?.organizationId))?.name ?? '';

  const saveTeams = (next: string[]) =>
    saveSettings.mutate({
      productName: settings.data?.productName ?? product.name, teams: next, theme: settings.data?.theme,
      teamEmails: Object.fromEntries(Object.entries(settings.data?.teamEmails ?? {}).filter(([team]) => next.includes(team))),
    });

  const proceed = (advance: boolean) =>
    update.mutate({
      name: data.productName.trim(),
      description,
      defaultEnvironmentId: product.defaultEnvironmentId,
      defaultToolId: product.defaultToolId,
      investigationModeDefault: product.investigationModeDefault,
      attributes: product.attributes ?? undefined,
      dashboards: product.dashboards ?? undefined,
      metadata: product.metadata ?? undefined,
    }, { onSuccess: () => onSaved(advance) });

  return (
    <div className="stack">
      <div className="card">
        <h2 className="big">Name your product</h2>
        <p className="lead">
          A product is the suite of systems your support teams investigate together. Its systems, workflows, tools and
          attributes all belong to it. Everything is stored in Flowark&apos;s own configuration database, on your infrastructure.
        </p>
        <div style={{ marginBottom: 16 }}>
          <Field label="Organization"><input readOnly value={orgName} /></Field>
        </div>
        <div style={{ marginBottom: 16 }}>
          <Field label="Product name"><input value={data.productName} onChange={(e) => setData({ ...data, productName: e.target.value })} /></Field>
        </div>
        <div style={{ marginBottom: 16 }}>
          <Field label="What it covers"><input value={description} onChange={(e) => setDescription(e.target.value)} placeholder="Customer payments and claims intake, used by L1 to L3 production support" /></Field>
        </div>
        <div style={{ marginBottom: 16 }}>
          <strong className="small">Environments <span className="muted">(from the organization)</span></strong>
          <div className="stack" style={{ marginTop: 8 }}>
            {(scope.data?.environments ?? []).map((e) => (
              <label className="inline-check" key={e.id} style={{ display: 'flex', gap: 10, padding: '6px 0' }}>
                <input
                  type="checkbox"
                  checked={e.used}
                  onChange={(ev) => (ev.target.checked ? useEnv.mutate({ id: e.id }) : stopUsingEnv.mutate(e.id))}
                />
                <span style={{ fontWeight: 600, minWidth: 110 }}>{e.name}</span>
              </label>
            ))}
          </div>
          <p className="muted small" style={{ margin: '8px 0 0' }}>
            All organization environments are used by default; untick the ones this product skips.{' '}
            <Link to="/organizations">Manage the organization&apos;s environments →</Link>
          </p>
          <ErrorAlert error={useEnv.error ?? stopUsingEnv.error} />
        </div>
        <div style={{ marginBottom: 16 }}>
          <TagList
            label="Teams"
            addLabel="+ Add team"
            items={teams.map((t) => ({ key: t, text: t }))}
            onAdd={(name) => { if (!teams.includes(name)) saveTeams([...teams, name]); }}
            onRemove={(t) => saveTeams(teams.filter((x) => x !== t))}
          />
          <div className="muted small" style={{ marginTop: 4 }}>Teams group systems (a system&apos;s team is stored as its owner).</div>
          <ErrorAlert error={saveSettings.error} />
        </div>
        <div className="note">
          Platforms (Kubernetes clusters, VMs, cloud services) are managed on the <Link to="/platforms">Platforms</Link> page.
          This product has {platforms.data?.length ?? 0} platform(s).
        </div>
        <ErrorAlert error={update.error} />
        <StepActions
          onBack={onBack}
          onSave={() => proceed(false)}
          onContinue={() => proceed(true)}
          saved={update.isSuccess}
          saving={saving || update.isPending}
          disabled={!data.productName.trim()}
        />
      </div>
    </div>
  );
}
