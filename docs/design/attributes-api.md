# Attributes and Tools: design

**Status (2026-12-04): implemented** (`AttributesService` and the Attributes & Tools page). Where the code differs from
this design, `docs/decisions.md` wins.

- UI mock: `docs/wireframes/flowark-attributes-v4.html`
- API mock (Swagger UI style, request and response examples): `docs/wireframes/flowark-attributes-api.html`
- Rebuild both from the web app's current stylesheet and icons: `python docs/wireframes/src/build-mocks.py`

All endpoints are additive under `/api/v1/products/{productId}` and keep the read-only principle: Flowark never calls
the tools it links to.

## Concepts

| Concept | Meaning |
|---|---|
| Layer | Where a field is stored. Lowest first: tool (0, new) < environment < platform < product < system < workflow. A later layer overrides an earlier one by field name. |
| Binding | `any` (every tool), `type` (every tool of a category, such as any logging tool), `tool` (one tool). Inside a layer: tool > type > any. |
| Scope | All environments, one environment, or environment + region. Inside a layer: env+region > env > all. |
| Role (new) | What a field means: `correlation_id`, `object_id`, `service` (APM service name), `environment_tag`, `cluster`, `namespace`, `region`, `account`, `application`, `index`, `logger`, `stream`, `log_group`, `level`, `message`, `timestamp`, `other`. |
| Identifier | `correlation_id` on the product, `object_id` on workflows. Only the role being searched is used; a tool-bound field with that role replaces the generic one for that tool. |
| Legacy metadata | `logIndex` and `identifierField` in system metadata are shown as attributes ("from metadata") and moved into attributes when edited. |
| Tools shown | Only the product's tools with an address in the environment; tools without a link kind (metrics dashboards) get no link. |
| Tool entries and link kinds | One tool entry per purpose (a vendor used for logs and APM is two entries, for example Dynatrace Logs and Dynatrace APM). A tool's optional `links` (`log_search`, `service`, `trace`) defaults from its category: logging gives log search, apm gives service health, tracing gives trace. UI options: Log aggregator, APM only, APM and traces, Traces only. Attributes bind to an entry by `toolId`. |

## Endpoints

| Method | Path | operationId | Purpose |
|---|---|---|---|
| GET | `/systems/{systemId}/attributes?environmentId&region&toolId&workflowId&identifierRole&identifier` | `getSystemAttributes` | Every entry that reaches the system, layer owners, effective rows and the final query and URL per tool. 400 region or availability, 404. |
| GET | `/attributes?toolId&environmentId&region` | `getProductAttributes` | Entries common to every system: tool, environment, platform and product. |
| POST | `/attributes/detect` | `detectAttributes` | Suggestions from a pasted sample. Nothing stored, no tool called. 400 empty, over 64 KB or unreadable. |
| POST | `/attributes/changes?dryRun=true` | `saveAttributeChanges` | Upsert or remove fields on any objects in one transaction; returns the plan. |
| POST | `/investigations` (changed) | `investigate` | Optional `identifierRole`; each link and missing link carries `kind` (`log_search`, `service`, `trace`); an optional workflow-level trace link. |
| POST/PUT | `/tools` (changed) | `createTool`, `updateTool` | Optional `links`; only kinds the vendor's dialect supports are accepted (400 otherwise). |

New model records: `AttributeRole`, `Binding`, `SystemAttributeView`, `ProductAttributeView`, `LayerOwner`,
`AttributeEntryView`, `ToolQuery`, `EffectiveRow`, `LogSampleRequest`, `LogSampleResult`, `DetectedField`,
`AttributeChangeSet`, `AttributeChange`, `AttributeChangePlan`. Changed: `AttributeField.role`,
`InvestigationRequest.identifierRole`, `ToolRequest/ToolDto.links`, `SystemLink.kind`, `MissingLink.kind`, `LinkKind`
enum; JSON Schema `attributeField.role` and tool `links` (added with the implementation).

## How detection works (no AI)

1. Detect the format and parse into name/value pairs: key=value and logfmt, JSON, access log (path segments, status,
   headers), Kubernetes prefix, Splunk/Datadog/KQL searches.
2. Role from a rule table kept as data: name patterns and value shapes (business ids, UUIDs). Level, message,
   timestamp and per-request values are ignored.
3. Target object from the chosen filters and from what is already stored: a value equal to a stored value goes to that
   object and scope; a value naming an environment suggests that environment; with a system chosen, application fields
   go to it; an id in an access-log path matching a workflow's entry endpoint becomes that workflow's object id. Tool
   vocabulary is bound to the sample's tool, or to "any logging tool" when no tool is chosen.
4. Confidence `auto`, `confirm` (with the reason) or `ignored`. The same sample always gives the same suggestions.

Later: user corrections saved as product rules (still deterministic); after the MVP an optional AI suggester behind
the same interface, in AI-assisted mode with PII masking, only for rows marked `confirm`.

## Investigate result (Links-Only)

Per system in flow order: links grouped by kind (Logs, Health, Trace) from every covering tool entry with an address
in the environment, each with a reason when missing; an optional workflow-level trace link; static dashboards listed
below. Health is a link to the tool's own service page; health colours inside Flowark are Deterministic mode (later).

## Engine

See [linking-engine.md](linking-engine.md): modules, dialect files, the four levels of effort for a new tool, vendor
list, and how dialect and interface changes stay non-breaking.

## Next step
Java class design (Gang of Four) for the layer resolver, the detector and the vendor renderers, reviewed before
development.
