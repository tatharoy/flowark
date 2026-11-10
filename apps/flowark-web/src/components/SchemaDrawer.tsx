import { useState } from 'react';
import { useProductSchema } from '../api/hooks';

export interface SchemaNode {
  description?: string;
  type?: string | string[];
  required?: string[];
  properties?: Record<string, SchemaNode>;
  enum?: unknown[];
  const?: unknown;
  default?: unknown;
  items?: SchemaNode;
  oneOf?: SchemaNode[];
  anyOf?: SchemaNode[];
  additionalProperties?: boolean | SchemaNode;
  pattern?: string;
  maxLength?: number;
  minimum?: number;
  maxItems?: number;
  $ref?: string;
}

type Defs = Record<string, SchemaNode>;

export const EXAMPLES: Record<string, string> = {
  environment: '{ "name": "prod", "label": "PROD", "multiRegion": true }',
  tool: '{ "name": "Splunk", "vendor": "splunk", "category": "logging",\n  "baseUrl": "https://splunk.example.com",\n  "urls": [{ "environment": "uat", "baseUrl": "https://splunk-nonprod.example.com" }] }',
  platform: '{ "name": "AKS", "deploymentModel": "cloud", "provider": "azure", "type": "aks",\n  "locations": [{ "name": "eastus", "default": true }, { "name": "westus" }] }',
  system: '{ "name": "payment-svc", "type": "application", "platform": "AKS",\n  "metadata": { "owner": "Payments", "framework": "Spring Boot 3", "icon": "spring-boot" } }',
  workflow: '{ "name": "Payment", "entryPoint": { "system": "payment-svc", "method": "POST", "endpoint": "/payments" },\n  "systems": ["payment-svc", "ledger-db"],\n  "connections": [{ "from": "payment-svc", "to": "ledger-db", "protocol": "database_write", "label": "ledger_entries" }] }',
  attributeEntry: '{ "tool": "Splunk", "fields": [{ "name": "index", "value": "payments" },\n  { "environment": "prod", "name": "kubernetes.cluster", "value": "eks-prod" }] }',
  dashboard: '{ "name": "Payments overview", "url": "https://grafana.example.com/d/abc", "tool": "Grafana" }',
};

export const MINIMUM = `{
  "version": "flowark/v1",
  "product": "Payments Platform"
}`;

const resolveRef = (node: SchemaNode, defs: Defs): SchemaNode => {
  if (node.$ref) return { ...defs[node.$ref.replace('#/$defs/', '')], ...node, $ref: undefined };
  return node;
};

/** A short human description of the type of a schema node, for example "list of system". */
export function typeOf(n: SchemaNode, defs: Defs): string {
  if (n.const !== undefined) return `exactly "${String(n.const)}"`;
  if (n.enum) return 'one of';
  if (n.$ref) {
    const name = n.$ref.replace('#/$defs/', '');
    const target = defs[name];
    if (target?.enum) return 'one of';
    return target?.properties ? `object (${name})` : target?.type ? String(Array.isArray(target.type) ? target.type.join(' or ') : target.type) : name;
  }
  if (n.oneOf || n.anyOf) return 'id or name';
  if (n.type === 'array') return `list of ${n.items ? typeOf(n.items, defs).replace('object (', '').replace(')', '') : 'values'}`;
  return Array.isArray(n.type) ? n.type.join(' or ') : n.type ?? '';
}

function allowed(n: SchemaNode, defs: Defs): unknown[] | undefined {
  if (n.enum) return n.enum;
  if (n.$ref) return defs[n.$ref.replace('#/$defs/', '')]?.enum;
  if (n.items) return allowed(n.items, defs);
  return undefined;
}

function FieldTable({ node, defs }: { node: SchemaNode; defs: Defs }) {
  const required = new Set(node.required ?? []);
  return (
    <table>
      <thead><tr><th>Field</th><th>Type</th><th>Required</th><th>Allowed values</th><th>Meaning</th></tr></thead>
      <tbody>
        {Object.entries(node.properties ?? {}).map(([name, raw]) => {
          const p = raw;
          const values = allowed(p, defs);
          const target = p.$ref ? defs[p.$ref.replace('#/$defs/', '')] : undefined;
          const description = p.description ?? target?.description ?? (p.items?.$ref ? defs[p.items.$ref.replace('#/$defs/', '')]?.description : undefined);
          return (
            <tr key={name}>
              <td className="mono">{name}</td>
              <td className="small">{typeOf(p, defs)}</td>
              <td>{required.has(name) ? <span className="badge warn">required</span> : <span className="muted small">optional</span>}</td>
              <td>{values ? values.map((v) => <span className="chip" key={String(v)}>{String(v)}</span>) : null}
                {p.default !== undefined && <div className="muted small">default {String(p.default)}</div>}</td>
              <td className="small">{description}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

const humanize = (s: string) => s.replace(/([A-Z])/g, ' $1').replace(/^./, (c) => c.toUpperCase());

/** Documentation view generated from the live JSON Schema: one section per object, with an example. */
export function SchemaReadable({ root }: { root: SchemaNode & { $defs?: Defs } }) {
  const defs = root.$defs ?? {};
  const sections = Object.entries(defs).filter(([, d]) => d.properties);
  const nested = (d: SchemaNode) =>
    Object.entries(d.properties ?? {}).flatMap(([k, p]) => {
      const t = p.$ref ?? p.items?.$ref;
      return t ? [`${k} → ${t.replace('#/$defs/', '')}`] : [];
    });
  return (
    <div className="stack" data-testid="schema-readable">
      <div className="card soft">
        <strong>The smallest valid document</strong>
        <pre className="sample">{MINIMUM}</pre>
        <div className="muted small">
          Everything else is optional. Top-level lists (environments, tools, platforms, systems, workflows) hold the objects
          described below. Objects refer to each other by <b>name</b> or numeric <b>id</b>, for example a system names its platform.
        </div>
      </div>
      <details open>
        <summary><strong>The document (top level)</strong></summary>
        <p className="muted small">{root.description}</p>
        <FieldTable node={root} defs={defs} />
      </details>
      {sections.map(([name, d]) => (
        <details key={name}>
          <summary><strong>{humanize(name)}</strong> <span className="muted small">{(d.description ?? '').slice(0, 90)}</span></summary>
          {d.description && <p className="muted small">{d.description}</p>}
          <FieldTable node={resolveRef(d, defs)} defs={defs} />
          {nested(d).length > 0 && <div className="muted small" style={{ marginTop: 6 }}>Contains: {nested(d).map((x) => <span className="chip" key={x}>{x}</span>)}</div>}
          {EXAMPLES[name] && (<><div className="wiz-label" style={{ marginTop: 8 }}>Example</div><pre className="sample">{EXAMPLES[name]}</pre></>)}
        </details>
      ))}
    </div>
  );
}

/** Side panel that explains how the product definition JSON is formatted, in plain language and as the raw schema. */
export function SchemaDrawer({ onClose }: { onClose: () => void }) {
  const schema = useProductSchema();
  const [tab, setTab] = useState<'readable' | 'raw'>('readable');
  const root = schema.data as (SchemaNode & { $defs?: Defs }) | undefined;
  const raw = root ? JSON.stringify(root, null, 2) : '';
  const download = () => {
    const url = URL.createObjectURL(new Blob([raw], { type: 'application/json' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = 'product-definition-v1.schema.json';
    a.click();
    URL.revokeObjectURL(url);
  };
  return (
    <>
      <div className="drawer-backdrop" onClick={onClose} />
      <aside className="drawer" aria-label="Product definition format" style={{ width: 'min(820px, 100%)' }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>How the product JSON is formatted</h2>
          <button onClick={onClose}>Close</button>
        </div>
        <p className="muted small">
          One document describes the whole product (schema <span className="mono">flowark/v1</span>).
          Read it as documentation, or copy the raw JSON Schema for your editor.
        </p>
        <div className="tabs" role="tablist">
          <button role="tab" aria-selected={tab === 'readable'} className={`tab${tab === 'readable' ? ' active' : ''}`} onClick={() => setTab('readable')}>Readable</button>
          <button role="tab" aria-selected={tab === 'raw'} className={`tab${tab === 'raw' ? ' active' : ''}`} onClick={() => setTab('raw')}>Raw schema</button>
        </div>
        {schema.isLoading && <div className="empty">Loading schema…</div>}
        {schema.isError && <div className="alert err">The schema could not be loaded.</div>}
        {root && tab === 'readable' && <SchemaReadable root={root} />}
        {root && tab === 'raw' && (
          <div className="stack">
            <div className="row">
              <button onClick={() => navigator.clipboard.writeText(raw).catch(() => undefined)}>Copy</button>
              <button onClick={download}>Download</button>
              <a href="/api/v1/schemas/product-definition" target="_blank" rel="noreferrer">Open the endpoint</a>
            </div>
            <pre className="sample" aria-label="Raw JSON Schema" style={{ maxHeight: '70vh', overflow: 'auto' }}>{raw}</pre>
          </div>
        )}
      </aside>
    </>
  );
}
