export type Layer = 'product' | 'environment' | 'platform' | 'system' | 'workflow';

export interface Suggestion {
  name: string;
  value: string;
  layer: Layer;
  reason: string;
}

const RULES: Array<{ test: RegExp; layer: Layer; reason: string }> = [
  { test: /^(env|environment|env_tag|stage|tier)$/i, layer: 'environment', reason: 'differs per environment' },
  { test: /(cluster|namespace|node|pod|region|zone|account|subscription|resource[_.]?group|datacenter|dc)$/i, layer: 'platform', reason: 'describes where it runs' },
  { test: /^(k8s|kubernetes)[._]/i, layer: 'platform', reason: 'Kubernetes location' },
  { test: /^(index|source|sourcetype|app|appname|app_name|application|service|logger|deployment|container|topic|queue|table|schema|db)$/i, layer: 'system', reason: 'belongs to one application' },
  { test: /^(k8s|kubernetes)[._](deployment|container)/i, layer: 'system', reason: 'one application' },
  { test: /(correlation|trace|request|session|transaction|order|payment|claim|customer)[_.-]?id$/i, layer: 'product', reason: 'identifier searched for in every system' },
  { test: /^(level|severity|timestamp|time|msg|message)$/i, layer: 'product', reason: 'common log field (usually not needed in a link)' },
];

/** Reads `name=value` and `name="value"` pairs out of pasted log lines or a query. */
export function parsePairs(text: string): Array<{ name: string; value: string }> {
  const seen = new Map<string, string>();
  const pattern = /([A-Za-z_][\w.\-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s,;\]\)]+))/g;
  let m: RegExpExecArray | null;
  while ((m = pattern.exec(text)) !== null) {
    const name = m[1];
    const value = m[2] ?? m[3] ?? m[4] ?? '';
    if (!seen.has(name)) seen.set(name, value);
  }
  return [...seen].map(([name, value]) => ({ name, value }));
}

/** Proposes which layer each pair belongs to. Pairs no rule recognises go to the system layer. */
export function suggestAttributes(text: string): Suggestion[] {
  return parsePairs(text).map(({ name, value }) => {
    const rule = RULES.find((r) => r.test.test(name));
    return rule
      ? { name, value, layer: rule.layer, reason: rule.reason }
      : { name, value, layer: 'system' as Layer, reason: 'not recognised; assumed application-specific' };
  });
}
