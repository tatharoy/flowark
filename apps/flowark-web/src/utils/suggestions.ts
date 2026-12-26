/**
 * Tab or Space in an empty text box takes the suggestion it shows in grey, on every screen.
 * Tab still moves on to the next field; Space only fills the box. A typed value is never touched.
 */

// Grey texts that only name the field or describe what to type: there is nothing to take.
const NOT_A_VALUE = new Set(['name', 'label', 'key', 'value', 'region', 'tool default', 'no cap', 'tool name', 'team name']);

/** The value a placeholder suggests, or undefined when it is only a hint ("name", "Search systems…", "tool default"). */
export function suggestionFrom(placeholder: string | null | undefined): string | undefined {
  const text = (placeholder ?? '').trim();
  if (!text || NOT_A_VALUE.has(text.toLowerCase())) return undefined;
  if (/[…]|\.\.\.$/.test(text) || /^search\b/i.test(text)) return undefined;
  const eg = text.match(/\be\.g\.\s+(.+)$/i);
  const value = (eg ? eg[1] : text).trim();
  if (!value || NOT_A_VALUE.has(value.toLowerCase()) || /\(.*\)\s*$/.test(value)) return undefined;
  return value;
}

const TEXT_TYPES = new Set(['', 'text', 'url', 'email']);

function onKeyDown(e: KeyboardEvent) {
  if (e.defaultPrevented || e.shiftKey || e.ctrlKey || e.metaKey || e.altKey || e.isComposing) return;
  if (e.key !== 'Tab' && e.key !== ' ') return;
  const el = e.target;
  if (!(el instanceof HTMLInputElement) || el.readOnly || el.disabled || el.value !== '') return;
  if (!TEXT_TYPES.has(el.type) || el.hasAttribute('data-no-suggestion')) return;
  const suggestion = suggestionFrom(el.placeholder);
  if (!suggestion) return;
  if (e.key === ' ') e.preventDefault();
  // React tracks the value itself: set it through the native setter and announce it as typed.
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set?.call(el, suggestion);
  el.dispatchEvent(new Event('input', { bubbles: true }));
}

/** Starts listening; returns the function that stops it. */
export function installSuggestionKeys(doc: Document = document): () => void {
  doc.addEventListener('keydown', onKeyDown);
  return () => doc.removeEventListener('keydown', onKeyDown);
}
