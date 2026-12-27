/** Design (app mock only): saved prompts. See docs/design/saved-prompts-and-dynatrace-mcp.md. */
export interface PromptDto {
  id: number;
  name: string;
  text: string;
  favorite: boolean;
  /** It ships with Flowark: it cannot be deleted. */
  builtIn: boolean;
  /** A built-in the product has changed: "Reset to original" brings Flowark's text back. */
  changed?: boolean;
  version: number;
  /** Made from a query: it is what runs, with the same blanks as the text. */
  query?: string;
  /** The query before its last change. */
  previousQuery?: string;
}

export type Blank = 'workflow' | 'system' | 'system2' | 'system3' | 'id' | 'correlationId';
/** What people read in place of a blank. */
export const BLANK_LABELS: Record<Blank, string> = { workflow: 'workflow', system: 'system', system2: 'second system', system3: 'third system', id: 'id', correlationId: 'correlation id' };
export const NAME_MAX = 80;
export const TEXT_MAX = 2000;
const BLANK = /\{(workflow|system[23]?|id|correlationId)\}/;

/** The text cut at its blanks: plain words and blanks in order. */
export function parts(text: string): Array<{ words: string } | { blank: Blank }> {
  return text.split(/(\{(?:workflow|system[23]?|id|correlationId)\})/).filter(Boolean).map((t) => {
    const m = BLANK.exec(t);
    return m && m[0] === t ? { blank: m[1] as Blank } : { words: t };
  });
}

/** The blanks a text or a query has, each once. */
export const blanksOf = (text: string): Blank[] => [...new Set(parts(text).flatMap((x) => ('blank' in x ? [x.blank] : [])))];

export type Values = Partial<Record<Blank, string>>;

/** The question to ask, or an empty string while a blank has no value (Ask stays off). */
export function compose(text: string, values: Values): string {
  const list = parts(text);
  return list.some((x) => 'blank' in x && !values[x.blank]?.trim()) ? '' : list.map((x) => ('blank' in x ? values[x.blank]!.trim() : x.words)).join('');
}

/** Words in braces that are not a blank, such as a misspelled one. */
export const unknownBlanks = (text: string): string[] => [...text.matchAll(/\{([^{}]*)\}/g)].map((m) => m[1]).filter((b) => !(b in BLANK_LABELS));

const CORRELATION_WORDS = /\b(?:correlation|request|trace)[\s_-]*id\b\s*[:=#]?\s*([\w.-]*\d[\w-]*)/i;
const CORRELATION_SHAPE = /^(?:[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|[0-9a-f]{32}|(?:gen|ui|corr|cid|req|trace|txn-trace|x)[-_].*|.*[-_](?:order|refund|browse|request|call))$/i;
const REGION = /^[a-z]{2}(?:-[a-z]+)+-\d$/;

/** The id a question names, and whether it is a correlation id: the same rules as the agent's `identifier.py`. */
export function idIn(question: string): { value: string; correlation: boolean } | undefined {
  const named = CORRELATION_WORDS.exec(question)?.[1];
  if (named) return { value: named, correlation: true };
  const shaped = question.match(/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|\b[0-9a-f]{32}\b|\b(?=[\w-]*\d)[A-Za-z]{2,}-[\w-]+\b/gi)?.find((t) => !REGION.test(t));
  return shaped ? { value: shaped, correlation: CORRELATION_SHAPE.test(shaped) } : undefined;
}

/** A question as a prompt: the name of a workflow or a system, and an id, become blanks. Only whole names count. */
export function toPrompt(question: string, workflows: string[], systems: string[]): string {
  const swap = (text: string, names: string[], blank: string) => {
    for (const name of [...names].sort((a, b) => b.length - a.length)) {
      const whole = new RegExp(`(?<![\\w-])${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\w-])`, 'i');
      if (whole.test(text)) return text.replace(whole, blank);
    }
    return text;
  };
  const withWorkflow = swap(question, workflows, '{workflow}');
  const withNames = withWorkflow === question ? swap(question, systems, '{system}') : withWorkflow;
  const id = idIn(withNames);
  return id ? withNames.replace(id.value, id.correlation ? '{correlationId}' : '{id}') : withNames;
}
