import { useState } from 'react';
import type { AgentAnswer } from '../../api/askTypes';
import { saveFile } from '../DiscoverWithAi';
import { asMarkdown, draftIncident } from './incident';

/** A drawer with an editable incident summary drafted from the answer. Copy and download only: nothing is posted anywhere. */
export function IncidentSummary({ answer, onClose }: { answer: AgentAnswer; onClose: () => void }) {
  const draft = draftIncident(answer);
  const [title, setTitle] = useState(draft.title);
  const [text, setText] = useState(draft.text);
  const [toast, setToast] = useState<string | null>(null);
  const markdown = () => asMarkdown({ title, text });

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(markdown());
      setToast('Copied as Markdown.');
    } catch {
      setToast('Could not copy. Select the text and copy it by hand.');
    }
  };
  const download = () => {
    saveFile('incident-summary.md', new Blob([markdown()], { type: 'text/markdown' }));
    setToast('Downloaded incident-summary.md.');
  };

  return (
    <>
      <div className="drawer-backdrop" onClick={onClose} />
      <aside className="drawer stack" aria-label="Incident summary">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0, fontSize: 16 }}>Incident summary</h2>
          <button className="icon-btn" onClick={onClose} title="Close">✕</button>
        </div>
        <p className="muted small" style={{ margin: 0 }}>Drafted from this investigation. Edit it, then copy it into your incident tool.</p>
        <label className="field">Title<input aria-label="Summary title" value={title} onChange={(e) => setTitle(e.target.value)} /></label>
        <label className="field">Summary
          <textarea aria-label="Summary text" style={{ fontFamily: 'var(--font-body)', fontSize: 13, minHeight: 260 }} value={text} onChange={(e) => setText(e.target.value)} />
        </label>
        {toast && <div className="alert ok" role="status" style={{ margin: 0 }}>{toast}</div>}
        <div className="row">
          <button onClick={copy}>Copy</button>
          <button onClick={download}>Download</button>
          <span style={{ flex: 1 }} />
          <button className="primary" onClick={onClose}>Done</button>
        </div>
        <p className="small muted" style={{ margin: 0 }}>
          Flowark does not post it anywhere. Posting to Slack or ServiceNow would be a write, so it would be a separate connector that is off by default.
        </p>
      </aside>
    </>
  );
}
