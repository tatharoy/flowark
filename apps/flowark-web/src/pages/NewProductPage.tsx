import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useCreateProduct, useOrganizations } from '../api/hooks';
import { ErrorAlert, Field, PageHead } from '../components/common';
import { StepActions } from '../components/StepActions';
import { useOptionalProduct } from '../product';

/** Creates a product in one of the organizations, then opens its Setup. */
export function NewProductPage() {
  const current = useOptionalProduct();
  const orgs = useOrganizations();
  const create = useCreateProduct();
  const navigate = useNavigate();
  const [organizationId, setOrganizationId] = useState<number | ''>(current?.product.organizationId ?? '');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const chosen = organizationId === '' ? (orgs.data ?? [])[0]?.id : organizationId;

  const submit = () =>
    create.mutate(
      { name: name.trim(), organizationId: chosen!, ...(description.trim() ? { description: description.trim() } : {}) },
      { onSuccess: (p) => { current?.select(p.id); navigate('/setup'); } },
    );

  return (
    <div className="stack">
      <PageHead title="New product" />
      <p className="muted">
        A product belongs to one organization. It can use that organization&apos;s environments, tools and platforms, which you choose in Setup.
        It starts in AI Assisted mode: asking in plain words works once an AI model and a tool connection are set (Settings); until then
        Investigate gives links. You can change the mode in Setup.
      </p>
      <div className="card stack" aria-label="New product">
        <div className="grid">
          <Field label="Organization">
            <select value={chosen ?? ''} onChange={(e) => setOrganizationId(Number(e.target.value))}>
              {(orgs.data ?? []).map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
            </select>
          </Field>
          <Field label="Product name"><input value={name} onChange={(e) => setName(e.target.value)} placeholder="Payments" /></Field>
        </div>
        <Field label="What it covers"><input value={description} onChange={(e) => setDescription(e.target.value)} /></Field>
        <ErrorAlert error={create.error} />
        <StepActions onContinue={submit} continueLabel="Create and open Setup" saving={create.isPending} disabled={!name.trim() || chosen == null} />
      </div>
    </div>
  );
}
