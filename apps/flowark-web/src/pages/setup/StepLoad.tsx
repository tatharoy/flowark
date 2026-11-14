import { ConfigurationApply } from '../../components/ConfigurationApply';
import { DiscoverWithAi } from '../../components/DiscoverWithAi';

/** Step 1: load a whole product from JSON (or skip). Everything after this step reads what was loaded. */
export function StepLoad({ productId, productName, applied, onApplied, onSkip, onContinue }: {
  productId: number;
  productName?: string;
  applied: boolean;
  onApplied: () => void;
  onSkip: () => void;
  onContinue: () => void;
}) {
  return (
    <div className="stack">
      <div className="card accent">
        <strong>Load your product</strong>
        <div className="muted" style={{ fontSize: 13, lineHeight: 1.6 }}>
          Already have the product described as JSON? Load it here and the next steps (product, tools, attributes) show what
          it contains, ready to review. No JSON yet? Skip this step and fill in the steps by hand.
        </div>
      </div>
      <ConfigurationApply productId={productId} title="Product definition" onApplied={onApplied} />
      <DiscoverWithAi productId={productId} productName={productName} collapsed />
      {applied && <div className="alert ok" role="status">Product loaded. The next steps now show its environments, tools and fields.</div>}
      <div className="actions">
        <button onClick={onSkip}>Skip, start from scratch</button>
        <button className="primary" onClick={onContinue}>{applied ? 'Continue' : 'Continue without loading'}</button>
      </div>
    </div>
  );
}
