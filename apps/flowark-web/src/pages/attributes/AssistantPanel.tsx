import { useState } from 'react';
import { assistAttributes, useSaveAttributeChanges } from '../../api/hooks';
import type { AssistExchange, AttributeAssistResult, AssistedChange } from '../../api/types';
import { ROLE_LABEL } from '../../api/types';
import { Spark } from '../../components/ask/AskPanel';
import '../../components/ask/ask.css';
import { ErrorAlert } from '../../components/common';
import { useProduct } from '../../product';

/** One exchange shown in the chat: what the assistant said, then what the user answered (when they did). */
interface Turn { result: AttributeAssistResult; answer?: string }

const PLACE: Record<string, string> = { product: 'Product', environment: 'Environment', platform: 'Platform', system: 'System' };

/**
 * The attributes assistant: paste one log line, a small AI model says what it understood, asks only what one line cannot
 * tell (another environment's cluster, a system that breaks the naming pattern), then proposes the changes for every
 * platform and system. Nothing is saved until the user ticks the changes and presses Save. Needs AI Assisted, a model
 * and AI on for the environment; otherwise it says so and the rule-based "Find the fields" stays one click away.
 */
export function AssistantPanel({ systemId, systemName, environmentId, toolId, onSaved, onWithoutAi }: {
  systemId?: number;
  systemName?: string;
  environmentId: number;
  toolId?: number;
  /** Called after the changes were saved. */
  onSaved: () => void;
  /** Switches to the rule-based paste box. */
  onWithoutAi: () => void;
}) {
  const { productId } = useProduct();
  const save = useSaveAttributeChanges(productId);
  const [sample, setSample] = useState('');
  const [input, setInput] = useState('');
  const [turns, setTurns] = useState<Turn[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [excluded, setExcluded] = useState<Set<number>>(new Set());
  const [saved, setSaved] = useState<number | null>(null);
  const last = turns[turns.length - 1]?.result;
  const waiting = last?.status === 'question' && turns[turns.length - 1].answer === undefined;
  const proposal = last?.status === 'proposal' ? last : undefined;
  const cost = turns.reduce((sum, t) => sum + (t.result.cost ?? 0), 0);

  const send = async (text: string, history: AssistExchange[], pasted: string) => {
    setBusy(true);
    setError(null);
    try {
      const result = await assistAttributes(productId, { sample: pasted, environmentId, systemId, toolId, history });
      setTurns((all) => [...all, { result }]);
      setExcluded(new Set());
      setSaved(null);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
    void text;
  };
  /** The exchanges so far, as the API wants them: every answered question, oldest first. */
  const history = (answered: Turn[]): AssistExchange[] => answered
    .filter((t) => t.answer !== undefined)
    .map((t) => ({ question: t.result.question?.text ?? 'Review of the proposal', answer: t.answer! }));

  const submit = (text: string) => {
    const value = text.trim();
    if (!value || busy) return;
    setInput('');
    if (!sample) {
      // the first message is the sample itself
      setSample(value);
      void send(value, [], value);
      return;
    }
    // an answer to the open question, or a correction of the proposal
    const answered = turns.map((t, i) => (i === turns.length - 1 ? { ...t, answer: value } : t));
    setTurns(answered);
    void send(value, history(answered), sample);
  };
  const restart = () => { setSample(''); setTurns([]); setInput(''); setError(null); setSaved(null); };

  const chosen = (proposal?.changes ?? []).filter((_, i) => !excluded.has(i));
  const doSave = () => {
    save.mutate({ changes: chosen.map((c) => c.change) }, {
      onSuccess: (plan) => {
        if (plan.applied) {
          setSaved(chosen.length);
          onSaved();
        } else {
          setError(new Error(plan.errors.map((e) => `${e.path}: ${e.message}`).join('; ') || 'The changes could not be saved'));
        }
      },
    });
  };
  const toggle = (i: number) => setExcluded((all) => { const next = new Set(all); if (next.has(i)) next.delete(i); else next.add(i); return next; });

  return (
    <div className="card stack" data-testid="assistant">
      <div className="row" style={{ gap: 8 }}>
        <Spark size={18} />
        <h2 style={{ margin: 0 }}>Attributes assistant</h2>
        <span className="badge info">AI Assisted</span>
        <span style={{ flex: 1 }} />
        <span className="small muted">Reads only what you paste. Saves nothing until you confirm.</span>
      </div>
      {!sample && (
        <p className="muted small" style={{ margin: 0 }}>
          Paste one log line{systemName ? ` of ${systemName}` : ''} as your tool shows it. The assistant tells you what it understood, asks what
          one line cannot tell (for example the cluster name in your other environments), then proposes the fields for every platform and system.
        </p>
      )}

      <div className="chat" aria-live="polite">
        {sample && <div className="bubble you mono small" style={{ whiteSpace: 'pre-wrap' }}>{sample}</div>}
        {turns.map((t, i) => (
          <div key={i} className="chat-turn">
            <div className="bubble bot" data-testid={`assistant-turn-${i}`}>
              {t.result.status === 'unavailable' ? (
                <>
                  <div>{t.result.message}</div>
                  <div className="chips"><button type="button" onClick={onWithoutAi}>Find the fields without AI</button></div>
                </>
              ) : (
                <>
                  {t.result.understood.length > 0 && (
                    <>
                      <div>This is what I understood:</div>
                      <ul style={{ margin: '4px 0', paddingLeft: 18 }}>{t.result.understood.map((u, k) => <li key={k}>{u}</li>)}</ul>
                    </>
                  )}
                  {t.result.status === 'question' && t.result.question && (
                    <>
                      <b>{t.result.question.text}</b>
                      {i === turns.length - 1 && t.answer === undefined && (t.result.question.options ?? []).length > 0 && (
                        <div className="chips" role="group" aria-label="Answers">
                          {t.result.question.options!.map((o) => <button key={o} type="button" onClick={() => submit(o)} disabled={busy}>{o}</button>)}
                        </div>
                      )}
                    </>
                  )}
                  {t.result.status === 'proposal' && <div>Here is what I would save. Untick anything you do not want.</div>}
                </>
              )}
            </div>
            {t.answer !== undefined && <div className="bubble you">{t.answer}</div>}
          </div>
        ))}
        {busy && <div className="bubble bot muted">Thinking…</div>}
      </div>

      {proposal && (
        <div className="stack" style={{ gap: 8 }} data-testid="assistant-proposal">
          <div className="table-scroll">
            <table className="data-table">
              <thead><tr><th style={{ width: 32 }} /><th>Where</th><th>Field</th><th>Value</th><th>Environment</th><th>What it means</th></tr></thead>
              <tbody>
                {proposal.changes.map((c: AssistedChange, i) => (
                  <tr key={i} className={excluded.has(i) ? 'muted' : ''}>
                    <td><input type="checkbox" aria-label={`Keep ${c.change.name} on ${c.ownerName}`} checked={!excluded.has(i)} onChange={() => toggle(i)} /></td>
                    <td>{PLACE[c.change.ownerType] ?? c.change.ownerType}: {c.ownerName}</td>
                    <td className="mono">{c.change.name}</td>
                    <td className="mono">{c.change.value}</td>
                    <td>{c.environmentName ?? <span className="muted small">all</span>}</td>
                    <td>{c.change.role ? ROLE_LABEL[c.change.role] : <span className="muted small">other</span>}</td>
                  </tr>
                ))}
                {proposal.changes.length === 0 && <tr><td colSpan={6} className="empty">Nothing to save from this sample.</td></tr>}
              </tbody>
            </table>
          </div>
          {proposal.skipped.length > 0 && (
            <div className="small muted"><b>Left out:</b> {proposal.skipped.join('; ')}</div>
          )}
          {saved !== null && <div className="alert ok" role="status">Saved {saved} change(s). Checking the systems again.</div>}
          <div className="row">
            <button className="primary" onClick={doSave} disabled={save.isPending || chosen.length === 0 || saved !== null}>
              Save {chosen.length} change(s) and check all systems
            </button>
            <span className="small muted">Or type below what to change.</span>
          </div>
        </div>
      )}

      <ErrorAlert error={error ?? save.error} />
      <div className="row" style={{ alignItems: 'flex-end' }}>
        {!sample ? (
          <textarea aria-label="Log sample" rows={3} style={{ flex: 1 }} value={input} onChange={(e) => setInput(e.target.value)}
            placeholder="service=payment-svc env=dev kube_cluster_name=dev_aks kube_namespace=payments" />
        ) : (
          <input aria-label="Your answer" style={{ flex: 1 }} value={input} onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter') submit(input); }}
            placeholder={waiting ? 'Answer, or pick one above' : 'Tell the assistant what to change'}
            disabled={last?.status === 'unavailable'} />
        )}
        <button className="primary" onClick={() => submit(input)} disabled={busy || !input.trim()}>{sample ? 'Send' : 'Read this line'}</button>
        {sample && <button onClick={restart}>Start again</button>}
      </div>
      <div className="row small muted">
        <span>{cost > 0 ? `AI cost so far: $${cost.toFixed(4)}` : ''}</span>
        <span style={{ flex: 1 }} />
        <button className="link-btn" onClick={onWithoutAi}>Find the fields without AI instead</button>
      </div>
    </div>
  );
}
