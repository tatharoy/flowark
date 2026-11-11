import { Link } from 'react-router-dom';
import { useProductScope, useStopUsingTool, useUseTool } from '../../api/hooks';
import { ErrorAlert } from '../../components/common';
import { StepActions } from '../../components/StepActions';
import { useProduct } from '../../product';

// Re-exported for backward compatibility: these used to live in this file, now in the shared tool-editor model
// used by both this step and the Organization's Tools tab.
export { VENDORS, environmentUrls, modeOf, previewTemplate } from '../../components/toolsEditorModel';

/** Step 4: which of the organization's tools this product uses. Addresses, link kinds and the template are set once
 * for the whole organization, from the Organizations page. */
export function StepTools({ onSaved, onBack, saving }: {
  /** Called once the picker reflects the organization; `advance` is true for Save and continue. */
  onSaved: (advance: boolean) => void;
  onBack: () => void;
  saving: boolean;
}) {
  const { productId } = useProduct();
  const scope = useProductScope(productId);
  const useTool = useUseTool(productId);
  const stopUsingTool = useStopUsingTool(productId);

  if (!scope.data) return <div className="empty">Loading…</div>;

  return (
    <div className="stack">
      <div className="card">
        <h2 className="big">Connect your tools</h2>
        <p className="lead">
          Pick which of the organization&apos;s tools this product uses. Flowark only needs addresses: no passwords or API
          keys in Links-Only mode.
        </p>
        <strong className="small">Tools <span className="muted">(from the organization)</span></strong>
        {scope.data.tools.length === 0 ? (
          <div className="empty">The organization has no tools yet. Add one from Organizations, then come back here.</div>
        ) : (
          <div className="stack" style={{ marginTop: 8 }}>
            {scope.data.tools.map((t) => (
              <label className="inline-check" key={t.id} style={{ display: 'flex', gap: 10, padding: '6px 0' }}>
                <input
                  type="checkbox"
                  checked={t.used}
                  onChange={(e) => (e.target.checked ? useTool.mutate({ id: t.id }) : stopUsingTool.mutate(t.id))}
                />
                <span style={{ fontWeight: 600, minWidth: 110 }}>{t.name}</span>
              </label>
            ))}
          </div>
        )}
        <p className="muted small" style={{ margin: '8px 0 0' }}>
          Addresses, link kinds and the link template are set once for every product, from{' '}
          <Link to="/organizations">the organization&apos;s Tools tab</Link>. A product can still add its own attribute
          entries for a tool it uses (its own Splunk index, for example) from Attributes &amp; Tools.
        </p>
        <ErrorAlert error={useTool.error ?? stopUsingTool.error} />
      </div>

      <div className="card soft">
        <div className="lead" style={{ margin: 0 }}>
          Each system picks its tools and sets its own fields, such as its index or app name, on the Systems page. Fields that
          differ by environment are set from Attributes &amp; Tools.
        </div>
        <StepActions onBack={onBack} onSave={() => onSaved(false)} onContinue={() => onSaved(true)} saving={saving} />
      </div>
    </div>
  );
}
