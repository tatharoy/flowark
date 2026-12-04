import { useState } from 'react';
import { Link } from 'react-router-dom';
import type { AiModelSettings } from '../../api/agentSettingsTypes';
import { useAiModelSettings, useUpdateAiModelSettings } from '../../api/hooks';
import { useProduct } from '../../product';
import { readsTools } from '../../utils/investigationMode';
import { Empty, ErrorAlert, Field } from '../common';
import { StepActions } from '../StepActions';

const TIME = { min: 5, max: 600 };
const READS = { min: 1, max: 500 };

/** What a Links-Only product sees instead of the agent settings. */
export function SwitchModeNote() {
  return (
    <div className="card stack">
      <p style={{ margin: 0 }}>
        Switch this product to <b>AI Assisted</b> to set up reading your tools. <Link to="/setup">Open Setup, step 3</Link>.
      </p>
      <p className="muted small" style={{ margin: 0 }}>A Links-Only product builds links into your tools and reads nothing.</p>
    </div>
  );
}

const money = (n?: number | null) => (n == null ? '' : n.toFixed(2));

/** Settings → AI model: only what an admin decides per installation, changeable without a restart. */
export function AiModelSection() {
  const { product } = useProduct();
  const organizationId = product.organizationId ?? 0;
  const settings = useAiModelSettings(organizationId);
  const update = useUpdateAiModelSettings(organizationId);
  const [form, setForm] = useState<AiModelSettings | null>(null);
  const [cap, setCap] = useState('');
  const [saved, setSaved] = useState(false);

  if (!readsTools(product.investigationModeDefault)) return <SwitchModeNote />;
  if (settings.data && form === null) {
    setForm(settings.data);
    setCap(money(settings.data.monthlySpendCap));
  }
  if (settings.isError) return <ErrorAlert error={settings.error} />;
  if (!form) return <div className="empty">Loading…</div>;

  const touch = (fn: () => void) => { setSaved(false); fn(); };
  const time = form.limits.timeSeconds;
  const reads = form.limits.reads;
  const timeBad = !Number.isInteger(time) || time < TIME.min || time > TIME.max;
  const readsBad = !Number.isInteger(reads) || reads < READS.min || reads > READS.max;
  const capNumber = cap.trim() === '' ? null : Number(cap);
  const capBad = capNumber !== null && (Number.isNaN(capNumber) || capNumber < 0);
  const invalid = timeBad || readsBad || capBad;

  const submit = () =>
    update.mutate(
      {
        environments: form.environments.map((e) => ({ environmentId: e.environmentId, enabled: e.enabled })),
        limits: { timeSeconds: time, reads },
        ...(capNumber !== null ? { monthlySpendCap: capNumber } : {}),
      },
      { onSuccess: (s) => { setSaved(true); setForm(s); setCap(money(s.monthlySpendCap)); } },
    );

  return (
    <>
      <div className="card stack">
        <h2>Where AI may be used</h2>
        <p className="muted small" style={{ margin: 0 }}>
          The switch per environment. It is off until you turn it on; turn it off and Investigate there builds links only, as in the MVP.
        </p>
        {form.environments.length === 0 ? <Empty>This organization has no environments yet.</Empty> : (
          <table>
            <thead><tr><th>Environment</th><th>AI on</th></tr></thead>
            <tbody>
              {form.environments.map((e) => (
                <tr key={e.environmentId}>
                  <td>{e.environmentName ?? `Environment ${e.environmentId}`}</td>
                  <td>
                    <input type="checkbox" aria-label={`AI on in ${e.environmentName ?? e.environmentId}`} checked={e.enabled}
                      onChange={(ev) => touch(() => setForm({ ...form, environments: form.environments.map((x) => (x.environmentId === e.environmentId ? { ...x, enabled: ev.target.checked } : x)) }))} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="card stack">
        <h2>Limits</h2>
        <div className="grid">
          <Field label="Time per investigation (seconds)">
            <input type="number" aria-label="Time per investigation" value={Number.isNaN(time) ? '' : time} min={TIME.min} max={TIME.max}
              onChange={(e) => touch(() => setForm({ ...form, limits: { ...form.limits, timeSeconds: e.target.value === '' ? NaN : Number(e.target.value) } }))} />
          </Field>
          <Field label="Reads per investigation">
            <input type="number" aria-label="Reads per investigation" value={Number.isNaN(reads) ? '' : reads} min={READS.min} max={READS.max}
              onChange={(e) => touch(() => setForm({ ...form, limits: { ...form.limits, reads: e.target.value === '' ? NaN : Number(e.target.value) } }))} />
          </Field>
          <Field label="Spend per month (empty: no cap)">
            <input inputMode="decimal" aria-label="Spend per month" value={cap} placeholder="no cap" onChange={(e) => touch(() => setCap(e.target.value))} />
          </Field>
        </div>
        {timeBad && <div className="alert err" role="alert">Time per investigation must be between {TIME.min} and {TIME.max} seconds.</div>}
        {readsBad && <div className="alert err" role="alert">Reads per investigation must be between {READS.min} and {READS.max}.</div>}
        {capBad && <div className="alert err" role="alert">The monthly cap must be a number, zero or more, or empty for no cap.</div>}
        <p className="small muted" style={{ margin: 0 }}>
          At the time or reads limit, the systems not yet checked show &quot;Not checked&quot; with their links. At the monthly cap, Investigate builds
          links only until next month. A dashboard&apos;s panel queries count as reads.
        </p>
        <dl className="kv" data-testid="ai-spend">
          <dt>Spent this month{form.month ? ` (${form.month})` : ''}</dt>
          <dd>{money(form.spentThisMonth ?? 0)}{capNumber !== null && !capBad ? ` of ${capNumber.toFixed(2)}` : ''}</dd>
        </dl>
        <p className="small muted" style={{ margin: 0 }}>One running total per month. Nothing about an individual investigation is stored.</p>
      </div>

      <div className="note" data-testid="ai-config-note">
        <b>Not settings here:</b> the models, the AI gateway, retries, prices, concurrency and the logging level are agent-service configuration
        (<code>application.yml</code> or environment variables, set at install time) with tested defaults. Every AI step is written to the logs only.
      </div>
      <ErrorAlert error={update.error} />
      <StepActions onSave={submit} saving={update.isPending} saved={saved} disabled={invalid} />
    </>
  );
}
