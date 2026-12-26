import { siClaude, siGithubcopilot } from 'simple-icons';

/** The AI coding assistants the product discovery can be run in. */
export type Assistant = 'copilot' | 'claude' | 'cursor';

/**
 * The mark of an assistant. GitHub Copilot and Claude come from simple-icons (see NOTICE.md); the Cursor one is a plain
 * cube drawn here, as the pinned simple-icons has none. They only identify the assistant a file is meant for.
 */
export function AssistantIcon({ assistant, size = 26 }: { assistant: Assistant; size?: number }) {
  if (assistant === 'cursor') {
    return (
      <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" data-icon="cursor" fill="none" stroke="currentColor" strokeWidth={1.5} strokeLinejoin="round">
        <path d="M12 2.5l8.2 4.75v9.5L12 21.5l-8.2-4.75v-9.5z" />
        <path d="M3.8 7.25L20.2 7.25L12 21.5z" fill="currentColor" fillOpacity={0.18} />
      </svg>
    );
  }
  const icon = assistant === 'claude' ? siClaude : siGithubcopilot;
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" data-icon={assistant}>
      <path d={icon.path} fill={assistant === 'claude' ? `#${icon.hex}` : 'currentColor'} />
    </svg>
  );
}
