import { Ico } from './ui';

/** Back / Save (stay on the page) / Save and continue, the same on every step and editor. */
export function StepActions({ onBack, onSave, onContinue, saving = false, saved = false, continueLabel = 'Save and continue', disabled = false }: {
  onBack?: () => void;
  onSave?: () => void;
  onContinue?: () => void;
  saving?: boolean;
  saved?: boolean;
  continueLabel?: string;
  disabled?: boolean;
}) {
  return (
    <div className="actions">
      {saved && <span className="badge ok" role="status" style={{ alignSelf: 'center' }}>Saved</span>}
      {onBack && <button onClick={onBack}><Ico name="back" />Back</button>}
      {onSave && <button onClick={onSave} disabled={saving || disabled}><Ico name="save" />Save</button>}
      {onContinue && <button className="primary" onClick={onContinue} disabled={saving || disabled}>{continueLabel}<Ico name="next" /></button>}
    </div>
  );
}
