/** Prompt library (contracts: docs/design/saved-prompts-contracts.md). Mirrors the flowark-model DTOs. */

export interface PromptDto {
  /** The id of a prompt: the default's key, or a generated one. */
  key: string;
  name: string;
  text: string;
  favorite: boolean;
  /** It ships with Flowark: it cannot be deleted. */
  builtIn: boolean;
  /** A built-in the product has changed: "Reset to original" brings Flowark's text back. */
  changed: boolean;
  version: number;
  /** Made from a query: it is what runs, with the same blanks as the text. */
  query?: string | null;
  queryTool?: string | null;
  /** The query before its last change. */
  previousQuery?: string | null;
}

export interface PromptRequest {
  name: string;
  text: string;
  favorite: boolean;
  version?: number;
  query?: string | null;
  queryTool?: string | null;
}

/** What to do with a value of a query when someone asks. */
export type PromptChoice = 'system' | 'id' | 'correlationId' | 'fixed';

export interface PromptConvertRequest {
  tool: string;
  query: string;
  again?: boolean;
  choices?: Record<string, PromptChoice>;
  environmentId?: number;
}

export interface PromptQueryValue {
  value: string;
  field: string;
  choice: PromptChoice;
  options: PromptChoice[];
}

/** `source`: the query as it was pasted. `query`: with blanks, which is what gets saved. */
export interface PromptConversion {
  name: string;
  text: string;
  source: string;
  query: string;
  steps: string[];
  notes: string[];
  values: PromptQueryValue[];
}

export interface PromptTestRequest {
  tool: string;
  query: string;
  /** Blank name to what the person picked: system names, ids as typed. */
  values: Record<string, string>;
  environmentId?: number;
}

export interface PromptTestResult {
  rows: number;
  durationMs: number;
}
