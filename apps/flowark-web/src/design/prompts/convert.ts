/**
 * Design (app mock only): a Dynatrace query as a prompt in plain language. In the app the values and blanks are found in code as here, the
 * query is run once, and the AI writes the steps and the words; the mock runs nothing and picks the words with a few rules.
 */
import { BLANK_LABELS, blanksOf, type Blank, type Values } from './prompts';

export const EXAMPLE_QUERY = `fetch logs
| filter service.name == "product-api" and loglevel == "ERROR"
| summarize count(), by:{exception.type}`;

export const JOINED_QUERY = `fetch logs
| filter service.name == "order-gateway" and loglevel == "INFO"
| lookup [fetch logs | filter service.name == "product-api"], sourceField:correlationId, lookupField:correlationId, prefix:"other."
| filter isNull(other.correlationId)
| summarize count(), by:{endpoint}
| sort count() desc`;

/** What to do with a value of the query when someone asks. */
export type Choice = 'fixed' | 'system' | 'id' | 'correlationId';
export type Choices = Record<string, Choice>;
export interface QueryValue { value: string; field: string; choice: Choice; options: Choice[] }
/** `source`: the query as it was pasted. `query`: with blanks, which is what gets saved. */
export interface Converted { name: string; text: string; source: string; query: string; steps: string[]; values: QueryValue[]; notes: string[] }

const SYSTEM_BLANKS: Blank[] = ['system', 'system2', 'system3'];
const escaped = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** The service name Dynatrace knows a system by; only applications have one here. */
export const serviceOf = (name: string) => name.toLowerCase().replace(/[^a-z0-9]+/g, '-');

/** The blanks of a query. Only in quotes: `by:{system}` is Dynatrace's own way to group by a field. */
export const queryBlanks = (query: string): Blank[] => blanksOf((query.match(/"\{\w+\}"/g) ?? []).join(' '));

/** The query as it runs. A value goes in as escaped text, so it can never become part of the query. */
export const fillQuery = (query: string, values: Values): string =>
  query.replace(/"\{(\w+)\}"/g, (all, blank: string) => (blank in BLANK_LABELS ? JSON.stringify(values[blank as Blank] ?? '') : all));

/** Why the text is not a query Flowark can run. */
export function queryProblem(query: string): string | undefined {
  const q = query.trim();
  if (!/^(?:fetch|timeseries)\s/i.test(q)) return 'This is not a Dynatrace query. It should start with fetch or timeseries.';
  if ((q.match(/"/g) ?? []).length % 2) return 'Dynatrace says: a quotation mark is not closed.';
  if (/\|\s*(?:\||$)/.test(q)) return 'Dynatrace says: there is nothing after a "|".';
  if (/\bexception\.typ\b/.test(q)) return 'Dynatrace says: the field "exception.typ" doesn’t exist.';  // the mock's example of a query that stopped working
  return undefined;
}

/** The commands of a query, cut at the pipes that are not inside brackets or quotes. */
export function stages(query: string): string[] {
  const out = [''];
  let depth = 0;
  let quoted = false;
  for (const c of query) {
    if (c === '"') quoted = !quoted;
    if (!quoted && '[({'.includes(c)) depth += 1;
    if (!quoted && '])}'.includes(c)) depth -= 1;
    if (c === '|' && !quoted && depth === 0) out.push('');
    else out[out.length - 1] += c;
  }
  return out.map((s) => s.trim()).filter(Boolean);
}

const plain = (condition: string) => condition.replace(/"/g, '').replace(/\s*==\s*/g, ' is ').replace(/\s*!=\s*/g, ' is not ').replace(/\s*>=?\s*/g, ' is above ').replace(/\s*<=?\s*/g, ' is below ');
const source = (text: string) => (/problems/.test(text) ? 'open problems' : /spans/.test(text) ? 'requests' : /logs/.test(text) ? 'logs' : 'measurements');

function step(stage: string): string {
  const command = /^\w+/.exec(stage)?.[0].toLowerCase() ?? '';
  const rest = stage.slice(command.length).trim();
  const by = /\bby\s*:\s*\{?([^},]+)/.exec(rest)?.[1].trim();
  if (command === 'fetch' || command === 'timeseries') return `Reads ${source(stage)}`;
  if (command === 'filter' && /isNull\(/i.test(rest)) return 'Keeps only the ones without a match';
  if (command === 'filter') return `Keeps the ones where ${plain(rest)}`;
  if (command === 'lookup' || command === 'join') {
    const service = /service\.name\s*==\s*"([^"]*)"/.exec(rest)?.[1];
    const on = /(?:sourceField|on)\s*:\s*\{?([\w.]+)/.exec(rest)?.[1];
    return `Matches them with the ${source(rest)}${service ? ` of ${service}` : ''}${on ? `, by ${on}` : ''}`;
  }
  if (command === 'summarize') return `${/count\(/.test(rest) ? 'Counts them' : 'Works out the totals'}${by ? ` by ${by}` : ''}`;
  if (command === 'sort') return `Sorts them${/desc/i.test(rest) ? ', highest first' : ''}`;
  if (command === 'limit') return `Keeps the first ${rest}`;
  return `Works out extra values (${command})`;
}

function valuesOf(query: string, systems: string[], choices: Choices): QueryValue[] {
  const found: QueryValue[] = [];
  const taken = queryBlanks(query);
  let systemsLeft = SYSTEM_BLANKS.filter((b) => !taken.includes(b)).length;
  let idLeft = !taken.includes('id') && !taken.includes('correlationId');
  for (const m of query.matchAll(/([\w.]+)\s*(==|!=|>=?|<=?)\s*(?:"([^"{}]*)"|(\d[\w.]*))/g)) {
    const [, field, operator, text, number] = m;
    const value = text ?? number;
    if (found.some((v) => v.value === value)) continue;
    const isSystem = /service\.name$/i.test(field) && systems.some((s) => serviceOf(s) === value);
    const options: Choice[] = text === undefined || operator !== '==' ? ['fixed'] : isSystem ? ['system', 'fixed'] : ['id', 'correlationId', 'fixed'];
    const suggested: Choice = isSystem ? 'system' : !options.includes('id') ? 'fixed' : /correlation[._-]?id$/i.test(field) ? 'correlationId' : /[a-z][._-]?id$/i.test(field) ? 'id' : 'fixed';
    let choice = options.includes(choices[value]) ? choices[value] : suggested;
    if (choice === 'system' && systemsLeft-- <= 0) choice = 'fixed';
    if (choice === 'id' || choice === 'correlationId') { if (idLeft) idLeft = false; else choice = 'fixed'; }
    found.push({ value, field, choice, options });
  }
  return found;
}

/** `systems`: the applications of the product. `again`: other words for the same query. `choices`: what the person decided per value. */
export function convertQuery(input: string, systems: string[], { again = false, choices = {} }: { again?: boolean; choices?: Choices } = {}): Converted {
  const original = input.trim();
  const values = valuesOf(original, systems, choices);
  const free = SYSTEM_BLANKS.filter((b) => !queryBlanks(original).includes(b));
  let query = original;
  for (const v of values.filter((x) => x.choice !== 'fixed')) {
    const blank = v.choice === 'system' ? free.shift()! : v.choice;
    query = query.replace(new RegExp(`(==\\s*)"${escaped(v.value)}"`, 'g'), (_all, before: string) => `${before}"{${blank}}"`);
  }
  const notes: string[] = [];
  if (/\bfrom\s*:/i.test(query)) notes.push('The query sets its own time range, so the time chosen in AI Assist is not used.');
  const unknown = values.find((v) => /service\.name$/i.test(v.field) && !v.options.includes('system'));
  if (unknown) notes.push(`Flowark knows no system with the service name "${unknown.value}", so it stays fixed.`);

  const has = (b: Blank) => queryBlanks(query).includes(b);
  const who = [...new Set([...query.matchAll(/service\.name\s*==\s*"([^"]*)"/gi)].map((m) => m[1]))];
  const first = who[0] ?? 'the product';
  const about = has('correlationId') ? ' for correlation id {correlationId}' : has('id') ? ' for {id}' : '';
  const errors = /error|fail|exception/i.test(query);
  const slow = /duration|response[._]?time|latency/i.test(query);
  const grouped = /\bby\s*:/i.test(query);
  const words = (one: string, two: string, name: string) => ({ name, text: again ? two : one });
  const said = who.length > 1 && /\bisNull\(/i.test(query) ? words(`Which requests went through ${first} but never reached ${who[1]}${about}?`, `Show the requests of ${first} that ${who[1]} never received${about}.`, 'Requests that never arrived')
    : who.length > 1 ? words(`What happened between ${who.slice(0, -1).join(', ')} and ${who.at(-1)}${about}?`, `Compare ${who.slice(0, -1).join(', ')} with ${who.at(-1)}${about}.`, 'Systems compared')
      : slow ? words(`Which requests of ${first} take longest${about}?`, `Show the slowest requests of ${first}${about}.`, 'Longest requests')
        : errors && grouped ? words(`Which errors does ${first} log most${about}? Count them by type.`, `Show the most common errors of ${first}${about}, counted by type.`, 'Most common errors')
          : errors ? words(`Which errors did ${first} log${about}?`, `Show the errors of ${first}${about}.`, 'Error messages')
            : words(`What did ${first} log${about}?`, `Show what ${first} logged${about}.`, about ? 'Log story of one id' : 'What was logged');
  return { ...said, source: original, query, steps: stages(original).map(step), values, notes };
}

/** The words and the query need the same blanks: a choice made when asking has to end up in the query. */
export function blankMismatch(text: string, query: string): string | undefined {
  const [words, wanted] = [blanksOf(text), queryBlanks(query)];
  const missing = wanted.find((b) => !words.includes(b));
  if (missing) return `Keep the ${BLANK_LABELS[missing]} blank in the prompt: the query needs it.`;
  const extra = words.find((b) => !wanted.includes(b));
  return extra ? `The query has no ${BLANK_LABELS[extra]} to fill in, so take that blank out of the prompt.` : undefined;
}
