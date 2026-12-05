# Linking engine: tools, dialects and links

**Status (2026-12-04): implemented** in `apps/flowark-linking` and `apps/flowark-dialects`. The design was agreed on
2026-11-09. In Links-Only mode Flowark builds URLs into the tools and never queries them. Since 1.0.0, AI Assist also
reads some tools, read-only: see `docs/design/ai-agents.md`. Companion documents:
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

A `log_search` kind may also declare `freeText: { format: ... }`: how to search an identifier as plain text in the log message.
It is used for an **object id** (an order, payment or customer id) when no field with that role is mapped for the system or
tool and the dialect has no standard field for it; the link then warns `identifier searched as free text`. A correlation id
always keeps its field. Declared for Dynatrace 2 (`contains(content, {value})`), Splunk, Elastic, CloudWatch and Datadog 2.

**Search anywhere** (`BuildRequest.searchAnywhere`, `InvestigationRequest.searchAnywhere`, the agent's `identifierRole: any`): a log search looks for the identifier in its field **or** as free text, in **one** query, because object ids are usually only in the message text. The alternatives are, in this order: the correlation field (mapped, the dialect's standard one, else `correlationId`), mapped object id fields, the dialect's standard object id field, then the dialect's `freeText`; the dialect's `anyOf` wraps them and the other filters stay outside (`service.name == "x" and (correlationId == "I" or contains(content, "I"))`). The kind the identifier was typed as does not change the query. Per vendor: Dynatrace `(f == "I" or contains(content, "I"))`, Splunk `(f="I" OR "I")`, Elastic KQL `(f:"I" OR "I")`, CloudWatch `(f = "I" or @message like "I")`, Datadog `(@correlationId:"I" OR @objectId:"I" OR "I")`, Loki `|= "I"` (a line filter is free text already). A dialect without a free text search keeps the fields and the link warns `identifier searched in its field only`; the others warn `identifier searched in its field or as free text`. The deep link carries the same query. Only log searches change.

**No identifier**: a question about a system or a workflow has no identifier, so a log search is the scope filters only, and with `errorsOnly` the tool's error level. A `log_search` kind may declare `emptyQuery`, the query used when nothing is left to filter on (Dynatrace v2 `fetch logs`, CloudWatch `fields @timestamp, @message`, Splunk `search *`, Datadog/Elastic/Dynatrace v1, v3 `*`), so the result is never an empty `filter`, a dangling operator or an unfilled placeholder (`NoIdentifierQueriesTest` checks every dialect; each dialect has two golden examples for it).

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

### Hosting: SaaS or self-hosted, detected from the address (implemented)

A vendor's tool can be hosted by the vendor (SaaS) or by the organization (self-hosted), and the two may need
different links: Dynatrace SaaS has the platform apps (`/ui/apps/...`), Dynatrace Managed the classic UI under
`/e/<environment-id>`. Users never choose a dialect version; Flowark recognises the hosting from the tool's address.

- A dialect file may declare `hostings`: `{id, kind: saas|self_hosted, label, note?, addresses: [regex], default?}`.
  Patterns are case-insensitive and found anywhere in the address; at most one hosting per file is the default.
- `DialectRegistry.resolve(vendor, address)`: a pin (`dynatrace@3`) wins; else the first file, newest first, with a
  hosting whose pattern matches the address in that environment; else the file holding the vendor's default hosting
  (else the newest file). `find(vendor)` and `all()` use the same default, so a newer file for a narrower hosting (the
  Managed file is `dynatrace@3`) does not become every tool's default.
- Vendors whose links are the same either way still declare hostings, for the label only: Splunk Cloud /
  Enterprise, Elastic Cloud / self-managed, Grafana Cloud / self-hosted (Loki and Tempo), Datadog's SaaS sites.
- `GET /catalog/dialects` lists each vendor's `hostings` with their patterns, link kinds and examples (from that file's
  `v<major>.examples.yaml`); the Tools screen detects the hosting as the user types and shows its label (per
  environment when an environment has its own address), the hosting's example links and its note.
- Dynatrace Managed (`dynatrace/v3.yaml`) offers log search only, through the classic Log Monitoring page, and says
  "Links not verified against a Managed server yet": it was only checked through Dynatrace SaaS, which redirects that
  page into the new Logs app with the filter kept; the classic absolute timeframe could not be checked. Services,
  traces and problems open by entity id in the classic UI, which Flowark does not know.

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
