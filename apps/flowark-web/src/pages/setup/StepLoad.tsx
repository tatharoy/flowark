import { SetupWithAi } from '../../components/DiscoverWithAi';

/**
 * Step 1, "Set up with AI": an AI assistant discovers the whole product from the repositories and its one file is loaded
 * here (or a product JSON written by hand; or skip). Everything after this step reads what was loaded.
 */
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
      <SetupWithAi productId={productId} productName={productName} onApplied={onApplied} />
      {applied && <div className="alert ok" role="status">Product loaded. The next steps now show its environments, tools and fields.</div>}
      <div className="actions">
        <button onClick={onSkip}>Skip, fill in by hand</button>
        <button className="primary" onClick={onContinue}>{applied ? 'Continue' : 'Continue without loading'}</button>
      </div>
    </div>
  );
}
