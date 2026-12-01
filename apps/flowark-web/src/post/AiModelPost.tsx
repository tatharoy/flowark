/** Post-MVP mock: Settings → AI model. Only what an admin decides per installation: AI on/off per environment, limits per investigation, monthly spend, and the Models, gateway, retries, prices and logging are agent-service config (docs/design/ai-agents.md), not UI. Demo data only. */
import { Rules, useDemo } from './demo';

export function AiSettings() {
  const { toast } = useDemo();
  return (
    <>
      <div className="card stack"><h2>Where AI may be used</h2>
        <p className="muted small" style={{ margin: 0 }}>The switch per environment: turn it off and Investigate there builds links only, as in the MVP.</p>
        <table><thead><tr><th>Environment</th><th>AI on</th><th>Questions in Investigate</th><th>Explain Flow Pulse alerts</th></tr></thead><tbody>
          {[['production', true, true, true], ['staging', true, true, true], ['dev', false, false, false]].map(([e, on, q, p]) => (
            <tr key={String(e)}><td>{String(e)}</td><td><input type="checkbox" aria-label={`AI on in ${e}`} defaultChecked={Boolean(on)} /></td><td><input type="checkbox" defaultChecked={Boolean(q)} /></td><td><input type="checkbox" defaultChecked={Boolean(p)} /></td></tr>))}
        </tbody></table></div>
      <div className="card stack"><h2>Limits</h2>
        <div className="grid"><label className="field">Time per investigation<select><option>30 s</option><option>60 s</option></select></label><label className="field">Reads per investigation<select><option>40</option><option>80</option></select></label><label className="field">Spend per month<input defaultValue="$400" /></label></div>
        <p className="small muted" style={{ margin: 0 }}>At the time or reads limit, the systems not yet checked show "Not checked" with their links. At the monthly limit, Investigate builds links only until next month. A dashboard's panel queries count as reads. This month: 1,240 investigations, 24.1 M tokens in, 1.6 M out, $212 of $400.</p>
      </div>
      <Rules label="Sent to the model">The question, the workflow and systems, and short evidence lines after PII masking. Never whole logs, never credentials. Log text is passed as quoted data, never as instructions. Every message between the parts is structured data checked against a schema.</Rules>
      <div className="actions"><button onClick={() => toast('Saved. Recorded in the audit log.')}>Save</button></div>
    </>
  );
}
