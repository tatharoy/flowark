# Linking engine: tools, dialects and links (design, not implemented)

Status: agreed design (2026-11-09). Development starts after the Java class diagrams are reviewed. MVP is
**Links-Only**: Flowark builds URLs into the tools and never queries them. Companion documents:
[attributes-api.md](attributes-api.md), mocks in `docs/wireframes/`.

## 1. Five separate questions

| Question | Answered by | Varies per tool? |
|---|---|---|
| What do we search for (env, cluster, index, service, identifier)? | Attribute layers (tool, environment, platform, product, system, workflow) | No |
| Which fields apply to this tool? | Binding (any tool, a tool type, one tool entry) and scope (environment, region) | No, it is a rule |
| How does this tool write a query? | The vendor **dialect** | Yes, as data |
| Where do we send it? | The tool's address for the environment + the dialect's URL pattern | Yes, as data |
| For which time window? | The dialect's time format | Yes, as data |

## 2. Tools, tool types and link kinds

- A **tool entry** is one configured tool of the product: name (unique), vendor, category, addresses (default + per
  environment, with the address mode same / prod and non-prod / per environment), tool-wide default attributes.
- **Category** stays logging, apm, metrics, tracing, other. It is the tool type used by attribute bindings
  ("any logging tool").
- **Links option** (new, optional `links` on the tool): which links the entry produces. UI choices:

  | "What it is for" | category | links |
  |---|---|---|
  | Log aggregator | logging | log search |
  | Monitoring (APM) only | apm | service health |
  | APM and traces | apm | service health + trace |
  | Traces only | tracing | trace |
  | Metrics / dashboards | metrics / other | none (static dashboards only) |

  Empty `links` means the category default (logging: log search, apm: service health, tracing: trace). An option is
  offered only when the vendor's dialect has that URL pattern.
- One vendor used for several purposes is several entries, for example **Dynatrace Logs** (log aggregator) and
  **Dynatrace APM** (APM and traces). Attributes bind to an entry by `toolId`: log fields to the logs entry, the APM
  service name to the APM entry, shared fields (env, cluster) to "any tool" or "any APM tool".
- **Link kinds**: `log_search` (filters + identifier + time range), `service` (service health page for the system,
  environment and time range, no identifier needed), `trace` (span search by the correlation or object id, or a trace id
  later, + time range). Static dashboards stay embedded on systems, platforms and workflows and are only listed.

## 3. Investigate result (Links-Only)

For a workflow, identifier, environment, region and time range:
- One section per system, in flow order, with its links grouped by kind (Logs, Health, Trace) from every tool entry
  of the product that covers the system and has an address in the environment.
- Every missing link has a reason (needs attributes, no address in this environment, tool cannot search by this
  identifier).
- Optionally one workflow-level trace link (one trace crosses every system).
- Static dashboards for the system, platform and workflow, filtered by environment and region, listed below.
- "Health" is a link to the tool's own service page. Health colours inside Flowark are Deterministic mode (later); the
  same fields and dialects then feed an API query instead of a URL.

API impact (additive): `links` on tools, `kind` on investigation links and missing links, `role` on attribute fields
(including the new `service` role for APM links), optional `identifierRole`.

## 4. Attribute resolution (shared by every tool)

- Layers are small sources asked in order: tool (0) < environment < platform < product < system < workflow. Adding a
  layer later (for example an enterprise layer) is one new source.
- Later layer wins by field name; inside a layer tool-bound > type-bound > any, then environment + region >
  environment > all. Equal specificity with different values is a warning.
- Fields have a **role** (correlation id, object id, service, cluster, index...). Only the identifier role being
  searched is used; a tool-bound field with the same role replaces the generic one for that tool.
- The result carries provenance (layer and owner of each value, why a value lost); the UI and warnings use it.

## 5. Building one link

A fixed sequence of steps; each step is replaceable on its own:
1. Collect the effective fields for system, environment, region and workflow.
2. Keep the fields this tool entry uses (binding).
3. Choose the identifier field by role.
4. Apply vendor field names by role where the dialect defines them.
5. Turn each field into a clause in the dialect.
6. Join the clauses and add the identifier clause.
7. Write the time window in the dialect's format.
8. Fill the URL pattern for the link kind (address, query, time, region, tool variables) and encode it.
9. Check: unresolved placeholders, missing address, system not available. The result is a link or a reason, never a
   guess. Output: query text, URL, clauses with their layer, warnings.

The workflow builder walks the systems in flow order and runs this for every covering tool entry and link kind, with
the workflow layer on. Investigate, the Attributes & Tools tab and the workflow table all use it.

## 6. Four levels of effort for a new tool

| Level | What is written | When |
|---|---|---|
| 0 | Nothing: base URL only | Generic dialect builds the query; the link opens the tool's address and the query is shown to copy |
| 1 | One URL pattern on the tool, with placeholders | In-house portals (today's `custom`) |
| 2 | A dialect file (YAML) | A new vendor for everyone; no Java |
| 3 | A plug-in class overriding one step | Unusual encodings (CloudWatch tildes, Kibana rison) |

A dialect file describes per link kind: clause format, quoting and escaping, join, identifier clause, role field
names, time format, URL pattern, encoding, plus golden examples.

Grafana Loki is the example of a query that is not a list of `field=value` clauses. Its dialect writes the LogQL
stream selector in `queryPrefix` from placeholders (`{{{var.label}}=~"{{services}}"} `, where `services` is the service of
the system, of the workflow, or the default `.+`), turns the identifier and the error value into line filters
(`|= "text"`, no field name) and uses `fieldRoles` that match nothing so attributes stay out of the query. The Explore
URL keeps the query inside JSON, so `url.encoding: json` escapes it for a JSON string before percent-encoding.
Grafana Tempo (`tempo`, trace links only) works the same way with `queryPrefix: "{ "`, `querySuffix: " }"` and the clause
`span.{field} = {value}`, giving the TraceQL query `{ span.correlationId = "id" }`; the apps must set the identifier as a
span attribute with that name.
Jaeger (`jaeger`, trace and service links) uses `queryPrefix: "{"`, `querySuffix: "}"` and the clause `"{field}":{value}`
for the JSON tag filter of its search URL (`search?service=<service>&tags={"correlationId":"id"}`, times in microseconds).
Jaeger always searches one service, so the trace kind requires the `service` role: a system's link uses its own service, a
workflow-wide link the first service of the workflow, and an identifier-only (mode B) search has none and reports
`needs_attributes`.

## 7. Modules

| Module | Holds | Depends on |
|---|---|---|
| `apps/flowark-linking` | Plug-in interfaces (dialect, renderer, time formatter, attribute source), resolver, link pipeline, generic dialect, dialect loader and validator, golden-example test harness. Plain Java 21, no Spring or JPA. | `flowark-model` |
| `apps/flowark-dialects` | One YAML per vendor, golden examples, the few Level 3 plug-ins | `flowark-linking` |
| `flowark-api-service` | Wiring only: database rows to engine input, engine result to API DTOs | both |

An architecture test keeps `flowark-linking` free of Spring and JPA and keeps vendor code out of the API. Extra
dialects can be dropped into a folder (`FLOWARK_DIALECTS_DIR`) and plug-in jars are found with ServiceLoader.

## 8. Vendors from the start

Each dialect declares the link kinds it supports. URL formats are confirmed against each vendor's official
documentation when its dialect is written and locked by golden examples.

| Group | Logs | APM / traces |
|---|---|---|
| Established | Splunk Enterprise/Cloud, Datadog Logs, Dynatrace Logs, Elastic (Kibana), New Relic Logs | Datadog APM, Dynatrace (services, distributed traces), Elastic APM, New Relic APM |
| Open source | Grafana Loki, OpenSearch Dashboards | Jaeger, Grafana Tempo |
| AWS | CloudWatch Logs Insights | X-Ray (CloudWatch console) |
| Azure | Azure Monitor Log Analytics (KQL) | Application Insights |
| GCP | Cloud Logging | Cloud Trace |
| Anything else | Generic dialect (levels 0 and 1) | Generic |

Next wave: Sumo Logic, Graylog, Zipkin, Splunk Observability, AppDynamics, Honeycomb, SigNoz.

## 9. Changing things without breaking older versions

- **File format**: `formatVersion` in every file; the engine reads every version it ever supported and upgrades old
  files on load. Keys are only added; old names stay as aliases; unknown optional keys are ignored; a file can state
  the engine version it needs.
- **Dialect content**: semantic versions (`splunk 2.1.0`). Patch and minor keep every golden output identical; a
  changed output is a new major version added beside the old one. Tools can pin a version (`splunk@1`); unpinned tools
  follow the newest minor of their major; moving to a new major is a choice shown with a before/after preview.
- **Golden examples**: every published version keeps its examples; the build runs all of them and fails when an
  existing output changes outside a new major version.
- **Plug-in interfaces**: only grow (default methods); inputs and outputs are immutable objects built with builders; a
  compatibility check (for example japicmp) fails the build on breaking changes; removal only after deprecation, at a
  major engine release.
- **Placeholders and stored config**: placeholders are never renamed (aliases for new names; unknown ones reported);
  tools store the vendor key and an optional version; database changes stay additive through Flyway.

## 10. Design patterns used

Strategy (dialect, time format, encoding), Template Method (link sequence with overridable steps), Registry with
fallback to the generic dialect (vendor key to dialect and renderer), Chain of Responsibility (attribute layers),
Builder (queries), Composite (clauses, so groups and OR can come later), Specification (does an entry apply to this
tool, environment, region), Null Object (tools without a search return a reason). No vendor `if` statements; pure,
read-only, deterministic code; immutable records; validation at configuration time; every result explains itself.
