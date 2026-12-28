# Design decisions

`prd.md` (v2, PR-01..PR-16) is the authority for **behaviour**. `technical-architecture.md` is the authority for **stack and structure**. Where they conflict, the resolutions below apply.

## Confirmed with the product owner

- `flowark-model` is a contracts-only library: DTOs, enums, topology/log-hints POJOs, validation annotations, error envelope. No logic, no Spring/JPA.
- Wire format is camelCase everywhere.
- Every API path is product-scoped: `/api/v1/products/{productId}/...`.
- Investigation modes are the PRD's: A = identifier + workflow and/or system, B = identifier only, C = workflow and/or system only.
- API is built test-first on H2 (default, tests) and SQLite. PostgreSQL, MySQL, Azure SQL MI and Testcontainers are deferred.

## Implementation decisions

| Topic | Decision |
|---|---|
| Deep links vs dashboard links | Investigation links are built from the tool's per-environment base URL by a vendor adapter (search URL template). `dashboard_links` are static, registered dashboards used for Mode C and the tagged-dashboards section. |
| Tool fields | A tool has an optional default `baseUrl` used by every environment without its own address (per-environment URLs override it; migration V5). The address mode chosen in Setup (same / prod and non-prod / per environment) is kept in `metadata.addressMode` so the UI reopens it as saved. `vendor` selects the adapter; optional `searchUrlTemplate` (must start with `{{base_url}}` or http(s)) overrides it; `variables` supply extra tokens (e.g. `datasource`, `region`). Tools carry no identifier field or log index: those are optional per system (`identifierField` defaults to `correlationId`, `logIndex` to all indexes). The `log_schema_fields` table is not created. |
| Product and environment lists | Products are not paged (a plain list ordered by name). Environments have no `sortOrder`; they are listed in creation order, so create dev, staging, production in that order. Both changes are in migration V2, which also drops the tool default columns. |
| Setup wizard | Five steps: 1 Load the product from JSON (optional, collects nothing), 2 Product (name; environments and teams as tags), 3 Mode, 4 Tools, 5 Summary (attributes are edited on the objects, not in the wizard). Step 5 collects nothing; moving into the summary saves step 5, which is what finishing requires (the PRD still says six; this supersedes it). Finishing sets each tool's default address and category and never rewrites per-environment addresses. "Where Flowark runs" is an installation choice documented in the README, not a wizard field. |
| Template tokens | `{{base_url}}`, `{{index}}`, `{{identifier_field}}`, `{{correlation_id}}`, `{{time_from}}`, `{{time_to}}`, `{{time_from_epoch}}`, `{{time_to_epoch}}` (ms), `{{environment}}`, `{{system_name}}` plus tool variables. Values are percent-encoded; unknown tokens stay literal and are returned in `unresolvedVariables`. |
| Primary tool | The first tool created becomes `primaryToolId`; Mode B prefers it, else the first tool with a base URL for the environment. Mode B with no tool for the environment returns 400. |
| Default time range | Missing `timeFrom`/`timeTo` default to the last hour. |
| Product delete | 409 while the product still has systems or workflows. Environment/tool delete: 409 while referenced. |
| Cascades | Deleting a workflow un-tags its dashboard links; deleting a system deletes its dashboard links. Done in services, not only by FK, so behaviour is identical on H2 and SQLite. |
| Mapping | Hand-written `DtoMapper` instead of MapStruct (small surface, no annotation-processor coupling). |
| Caching | Caffeine caches from the architecture doc are not implemented; the 2 s budget is met without them (see `InvestigationIT`). |
| `validate-tool` | Format check only. No outbound request, so it cannot be used to probe internal hosts and Flowark stays read-only. |
| Secrets | The AI API key is encrypted with AES-GCM using `FLOWARK_SECURITY_SECRET`, never returned by the API (only `aiApiKeySet`). |
| Actuator | Only `health` and `info` are exposed; enable `metrics`/`prometheus` explicitly behind a trusted network. Micrometer counters `flowark.investigations.*` are registered. |
| Frameworks | Spring Boot 3.5.16 (3.3 is out of support). |
| Demo data | `DemoDataSeeder` (package `seed`) loads a populated data set through the normal services on startup when `flowark.seed.enabled` is true (default). One transaction, idempotent (skips if "Flowark Demo" exists). Written in Java rather than SQL so JSON columns and validation stay consistent and the same seed works on H2 and SQLite. |
| Connection pool | HikariCP is explicit: pool `flowark-hikari`, 10 max / 2 idle, 30 s connection timeout, leak detection at 60 s. SQLite profile uses a single connection. |
| Paging | Only systems and workflows are paged (optional `page`, `size`, `sort`; size at most 200; sort fields whitelisted). Everything else is a plain list. Paging parameters use springdoc's `@ParameterObject` so Swagger UI shows them as separate optional parameters. |
| Migrations | Applied Flyway migrations are never edited. A schema change is a new `V<n>` script for both `h2` and `sqlite` (see V2), so existing H2-file and SQLite databases upgrade in place. |
| API documentation | Every endpoint, model type and field is documented in the OpenAPI spec (summary, usage description, errors, examples). `OpenApiDocsIT` fails when something is missing; Swagger UI is the reference for clients. |
| Tool hosting | Whether a tool is SaaS or self-hosted is detected from its address in each environment, never chosen: dialect files declare `hostings` (label, kind, address patterns, one default) and the link engine picks the file whose hosting matches (a pin such as `dynatrace@3` still wins). Users see "Dynatrace SaaS" or "Dynatrace Managed (self-hosted)", never a dialect version. Dynatrace SaaS uses `dynatrace@2` (platform apps, verified on a live tenant); Managed uses `dynatrace@3` (classic Log Monitoring, log search only, marked not verified). Datadog is `datadog@2`: the dialect declares the identifier fields with Datadog's `@` prefix (`@correlationId`, `@objectId`), so the workflow-wide log search works without a product-declared field; `datadog@1` stays pinnable. Details in `docs/design/linking-engine.md` §8. |
| Gradle DSL | Groovy (`build.gradle`, `settings.gradle`), not Kotlin DSL, so the build works where Kotlin DSL is not approved. The Kotlin snippet in the architecture doc (section 6.6) is illustrative only. |

## Product definition model (v0.2)

A product is described by one **product definition document** (`flowark/v1`, JSON, schema in
`docs/schema/product-definition-v1.schema.json`, served at `GET /api/v1/schemas/product-definition`). The individual
CRUD APIs stay; the document is the canonical shape both are views of.

| Topic | Decision |
|---|---|
| Relations | Product 1-* Environment, Tool, Platform, System, Workflow. A system runs on exactly one platform (`platformId`, required); a platform exists in a list of environments (empty = all). Changed in v0.5: a system may narrow this with its own optional `environments` list (see below). |
| Platform | `deploymentModel` cloud / saas / on-prem / other; `provider` (azure, aws, gcp, other) only for cloud; `type` (aks, eks, gke, lambda, function, ecs, linux, weblogic, tomcat, kafka, other); `locations[]` of `{name, label?, default}` with at most one default; own `attributes`, `dashboards`, `metadata`. |
| System | `type` is a coarse lowercase category (`application`, `database`, `messaging`, ... open vocabulary, required). Owner, language, framework, version, repository, icon, `identifierField`, `logIndex`, `boundary`, `externalInfo` and the like are free-form `metadata`. Older fine-grained types (microservice, message_broker...) are mapped to a category on import and migration and kept in `metadata.kind`. |
| Attributes | `attributes[]` entries `{type?, toolId\|tool?, fields[]}`; a field is `{environmentId\|environment?, region?, name, value}`. An entry needs a field or a tool; an entry with only a tool binds the tool. Stored by id (names are resolved on write). Allowed on product, environment, tool, platform, system and workflow. |
| Dashboards | Static dashboards are embedded (`dashboards[]` on product, platform, system and workflow), optionally scoped by tool, environment, region and tagged to a workflow. The dashboard-links API and table are gone. |
| Tool | `category` logging / apm / metrics / tracing / other; `vendor` is an open lowercase key (built-in link templates for splunk, datadog, elk, dynatrace, grafana, cloudwatch; anything else needs `searchUrlTemplate`). Product `defaultToolId` replaces `primaryToolId`. |
| Resolution | Available when the platform (and, from v0.5, the system's own `environments` list) includes the environment. Covering tools = tools named in the system's and its platform's attributes, else the product default tool (never for `boundary: external` systems; from v0.5 only for `application` systems, minus `excludedToolIds`). Layers environment < platform < product < system < workflow; a later layer overrides by field name. Inside a layer: tool-bound > type-only > untyped, then environment+region > environment > unscoped. Equal-specificity conflicts are warnings. |
| Regions | Only for `multiRegion` environments. The request's `region` (must be a platform location) or the platform's default location; none means only region-less fields plus a warning. A platform without locations is not regional. A region on a single-region environment is ignored with a warning. |
| Links | `{{filters}}` and `{{attr.<field>}}` template tokens; each vendor adapter renders clauses in its syntax (Grafana and CloudWatch templates take no filters). Results carry `context` (every field with its layer and whether it entered the query) and `filters`. Fields can be left out per run with `excludeFields`. `GET .../investigations/context` previews this. |
| Configuration API | `GET /configuration` exports, `POST /configuration/validate` and `PUT /configuration` (`mode=merge\|sync`, `prune`, `dryRun`) apply atomically through the normal services. Items match by `id`, else name; references use ids or names; errors have JSON pointers and "did you mean" hints. `sync` deletes what the document omits and needs `prune=true`; in-use items fail the whole request. JSON only, with comments and trailing commas tolerated. |
| Storage | The document is storage neutral: `ProductDefinitionStore` is the port, `RelationalProductDefinitionStore` the only adapter. A document database would store one JSON per product. |
| Enterprise scope | Environments and platforms will move to an enterprise shared by many products. Services read them through `EnvironmentCatalog` / `PlatformCatalog` (an architecture test enforces it), the product layer holds product-specific values, everything is referenced by id or name, and schema definitions are standalone. |
| Migration | V3 adds the columns and `platforms`; the Java migration V4 builds platforms from the old platform text and environment sets, turns `tool_id` into a system attribute entry, moves the old fields into metadata and `dashboard_links` into system dashboards. Replaced columns stay unused because SQLite cannot drop foreign-key columns. |
| Wizard | Completing the wizard exports the current definition, merges the wizard's name, mode and tools (default address and category only) into it and applies it with mode merge. |

## Resolved conflicts

| Conflict | Resolution |
|---|---|
| Architecture §10.3/§12.2 use an old PR numbering | Derive test scenarios from PRD v2; keep the `shouldXxx` naming style |
| JSON casing (snake vs camel) | camelCase. Mustache template tokens stay `{{correlation_id}}` per Architecture §8 (not JSON) |
| `connections` lacks request/response/correlation | Add JSON columns `request`, `response`, `correlation_mapping`, `log_hints`; relational rows are the source of truth |
| `workflows.topology` JSON duplicates connection data | `topology` stores layout only (node positions, viewport) |
| Workflows need favorite and tags | `workflows.is_favorite`; tags in `workflow_tags` |
| Investigation needs environment + time range + modes | Request `{identifier?, workflowId?, systemId?, environmentId, timeFrom, timeTo}`; mode derived server-side; at least one of identifier/workflowId/systemId |
| Architecture §1.2 lists other investigation modes | Stale; PRD A/B/C stand |
| `ai-extract` endpoint (503) vs PRD PR-10 prompt template | `GET .../workflows/ai-prompt-template`; no AI call in MVP |
| `investigation_sessions` table and endpoints | Deferred to Phase 2 |
| System create request in §5.3 differs from schema | Superseded by the product definition model: `name, description, platformId, type, attributes, dashboards, metadata` |
| System types differ between PRD and Architecture | Superseded: `type` is a coarse lowercase category (application, database, messaging...); details live in `metadata` |
| Duplicate names "in same environment" vs `UNIQUE(product_id, name)` | Keep `UNIQUE(product_id, name)`; imports report duplicates with skip/update policy |
| JSON column storage varies per vendor | Portable `AttributeConverter` to `TEXT` on H2 and SQLite |
| Flyway path under the Java package | `src/main/resources/db/migration/{h2,sqlite}/` |
| Mode B needs a primary tool | `products.default_tool_id` (was `primary_tool_id`) |
| PRD PR-15 step 4 and the architecture's `log_schema_fields` define identifiers per tool / product | The identifier field and log index are per system today (metadata `identifierField`, `logIndex`). The Attributes & Tools design (below) moves them into attributes with roles; `log_schema_fields` is not created. |
| Architecture §5.2 returns a page of products and §4.1 gives environments a `sort_order` | Products are a plain list ordered by name; environments have no sort order and are listed in creation order. |
| Wizard must save intermediate progress | `products.setup_state` (JSON) and `setup_completed` |
| PRD PR-13/PR-14 (dashboard links registry and import) and §5.6 | Replaced by embedded `dashboards[]` on systems, platforms, workflows and the product; bulk setup goes through the configuration API |
| PRD PR-04/PR-05 environments per system | A system's environments come from its platform; the systems import takes a `platform` column instead of `environments` |

## Web app and API additions (v0.3, built)

| Topic | Decision |
|---|---|
| Web stack | React 18 + Vite 6 + TypeScript, TanStack Query, react-router 6, fetch client, Vitest + Testing Library. No Zustand, Axios, Tailwind or React Flow: the topology is plain SVG. Dev server on port 5173 (the API CORS allow-list default); `/api` is proxied to `FLOWARK_API_URL` (default `http://localhost:8080`). |
| Navigation | Investigate; Monitor (Dashboard and Flow Pulse greyed, post-MVP); Configure: Setup, Platforms, Systems, Workflows, Settings (and Attributes & Tools once built). Wireframe icons in the sidebar. |
| Buttons | Every step and editor uses Back, Save (stays, shows Saved) and Save and continue. Table rows use icon buttons (edit, remove) that never wrap. |
| Settings | As the original wireframe: Essential (Product, Environments, Teams with a contact e-mail per team) is active; Analysis (Connectors, PII Masking) and Advanced (AI Model, API Keys, Deployment) are listed greyed as post-MVP. Tools live in Setup step 4 and the product JSON in Setup step 1. Team e-mails are stored on the product settings only (`teamEmails`, migration V6). |
| Platforms table | Search, click-to-sort headers, drag-to-resize columns (widths kept in the browser). |
| System icons | Brand icons from the `simple-icons` set (CC0 data), chosen by `metadata.icon` (key or URL), then framework, language, platform, type; generic glyphs otherwise. |
| System workflows | `SystemDto.workflows` lists the workflows each system is in (shown comma separated in Systems). |
| Workflow import | Unknown systems are rejected unless `createMissingSystems` is set; then they are created as `application` on `platformId` or a platform named Unspecified, flagged `metadata.needsReview`. |
| Calls between the same systems | Several connections between the same two systems are allowed when their labels (table, topic, path) differ; only an exact repeat (case-insensitive label) is rejected (migration V6 rebuilds the unique key). |
| Topology | Nodes show icon and name; arrows show protocol, mode and endpoint, table or topic. Everything else is in hover cards. Calls with the same direction, protocol and mode are folded into one arrow ("6 tables"); clicking a system expands them, one arrow per call. The connections table shows request (fields, parameters, headers) and response (codes, fields). |
| App mock | `npm run build:mock` builds the web app itself into one HTML file (`docs/wireframes/flowark-app-mock.html`) that answers API calls in the browser from recorded demo data, so mocks never drift from the app. Designed screens appear only there, marked Design. |
| Demo data | Adds the "Settle Payment" workflow (several table writes, a Kafka hop, a callback and a second update). Existing demo databases get it on startup when the systems it needs exist. |

## Attributes & Tools and the linking engine (v0.4, designed, not built)

Design documents: `docs/design/attributes-api.md`, `docs/design/linking-engine.md`; mocks:
`docs/wireframes/flowark-attributes-v4.html` (UI) and `docs/wireframes/flowark-attributes-api.html` (API, Swagger
style), built from the web app's styles by `docs/wireframes/src/build-mocks.py`.

| Topic | Decision |
|---|---|
| Screens | A new Configure item "Attributes & Tools" with two tabs: **Learn from logs** (Pull from product, Paste tool samples, Template library; every filter optional; one editable table; Save, Save and view query) and **System attributes & query** (searchable list with inline edit, which value wins per layer, final link per tool). |
| Layers | Tool (new, tool-wide defaults) < environment < platform < product < system < workflow. |
| Roles | Optional `role` on attribute fields (correlation id, object id, service, environment tag, cluster, namespace, index, logger, stream, log group...). Identifiers are chosen by role; a tool-bound field with the same role replaces the generic one for that tool. |
| Detection | `POST /attributes/detect` is deterministic and rule based (format parsers, a rule table kept as data, matching against stored values, environment names and the chosen filters). No AI in the MVP; an optional AI suggester may come later in AI-assisted mode, only for rows marked "confirm". |
| Tools and link kinds | One tool entry per purpose: a vendor used for logs and APM is two entries (for example Dynatrace Logs and Dynatrace APM). A tool's optional `links` (log search, service health, trace) defaults from its category; the UI offers Log aggregator, APM only, APM and traces, Traces only. Attributes bind to an entry by `toolId`. |
| Investigate | Links-Only. Per system, links grouped by kind (Logs, Health, Trace) from every covering tool entry with an address in the environment; a reason for every missing link; an optional workflow-level trace; static dashboards listed below. Additive API changes: `links` on tools, `kind` on links and missing links, `identifierRole` on the request. |
| Engine | Separate modules `flowark-linking` (plain Java, no Spring) and `flowark-dialects` (one YAML dialect per vendor with golden examples). New tools need nothing (generic dialect), a URL pattern on the tool, or a dialect file. Simplified in v0.5 (below). |
| Compatibility | Dialect `formatVersion` in every file, semantic dialect versions (looked up by vendor and major version), golden examples for every version run in the build, placeholders never renamed. A format upgrader and a binary compatibility check are added when a second file format or outside plug-ins exist, not before. |
| Vendors | Day one: Splunk, Datadog (logs, APM), Dynatrace (logs, APM), Elastic (Kibana, APM), New Relic (logs, APM), Grafana Loki and Tempo, OpenSearch, Jaeger, AWS CloudWatch Logs and X-Ray, Azure Log Analytics and Application Insights, GCP Cloud Logging and Cloud Trace, plus the generic dialect. |
| Schema | The JSON Schema and the product definition gain `role` and the tool `links` when this is implemented, not before. |

## Linking engine review (v0.5, built)

Built 2026-11-10 (status at the end of this section). Outcome of the class design review (2026-11-09). Class diagrams and sample dialect files:
`docs/wireframes/flowark-linking-classes.html` (built by `docs/wireframes/src/build-linking-classes.py`). Where this section and
v0.4 differ, this section applies.

| Topic | Decision |
|---|---|
| Engine size | About 13 types, not a full pattern catalogue. `flowark-linking`: `LinkEngine` (entry point), `LinkRequest`, `ProductSnapshot` (lists of the existing `flowark-model` DTOs, no copies), `AttributeResolver` (today's `ContextResolver` moved: layers, merge, region, availability, coverage), `ResolvedField`, `LinkBuilder` (the nine steps as plain methods), `LinkResult`, `SystemLinks`, `LinkResponse`, `Dialect`, `YamlDialect`, `DialectRegistry`, `UrlTemplate` (today's `LinkRenderer`) and the `UrlEncoding` enum. `flowark-dialects` holds only YAML files and one test class. |
| Patterns | Strategy (`Dialect`, one per vendor) and a registry with a generic fallback (`DialectRegistry`). Not used for now: chain of layer classes, specification objects, clause composite (MVP queries are AND only), template-method pipeline, builders, decorator, ServiceLoader plug-ins, format upgrader. Each can be added later without changing callers. |
| Engine and APIs | The engine is a Java library called in-process by `flowark-api-service`. It calls no REST API, never calls the tools and never reads the database: the API reads the product (environments, tools, platforms, systems, workflow) through its repositories, builds a `ProductSnapshot` and passes it in. Callers: `POST /investigations`, `GET /investigations/context`, and the designed `GET /systems/{id}/attributes` and `GET /attributes` (resolver only). |
| Request scope | Environment is required; at least one of identifier, workflow, system. Workflow: its systems in flow order with the workflow layer. System: that system, no workflow layer. System + workflow: that system with the workflow layer and workflow dashboards. Identifier only: no system rows (see below). |
| Identifier per link kind | Log search: optional (without one, search by the fields and the time window). Health (service page) and Problems: never need one. Trace: needs one; without it the result is a missing link with reason `IDENTIFIER_REQUIRED`, and there is no workflow-level trace. |
| Identifier-only search (mode B) | Kept in the MVP. Fields come from the tool, environment and product layers plus the identifier. One log search per logging tool entry and one trace search per trace tool entry with an address in the environment. No workflow view (finding the workflow would mean reading the tools); the screen offers workflow chips that keep the identifier and switch to per-system links. Post-MVP: suggest a workflow from the identifier's shape, and draw the path from a trace API (Deterministic mode). |
| Index and other "where to search" fields | A field with role `index` (or `log_group`, `data_view`) can be set at any layer by company policy. Normal runs take it from whichever layer sets it. Identifier-only runs use it as is when set on the tool, environment or product; when it is only on platforms or systems, the distinct values in that environment are searched together (`(index=a OR index=b)`); when it is nowhere, no index clause is written (a tool-wide default such as `index=*` can be set). The dialect lists these roles in `sourceRoles`. Narrowing fields (cluster, namespace, VM) are left out of identifier-only runs. |
| Where a system is deployed | Optional `environments` on a system (ids or names; editor, API and product JSON). Empty means the platform's list; a platform with an empty list means every environment. It may only narrow the platform's list (400 otherwise). MVP: maintained by hand (and through the product JSON, which carries the field). Post-MVP: a deployment push endpoint for pipelines (with a per-product API key), a separate collector that reads Kubernetes, Argo CD, Backstage or a CMDB and pushes, and staleness flags. |
| Not deployed in the environment | The system is not dropped. Its row is returned with `deployed: false` and a warning ("not deployed in prod"); links are still built so the UI can show them on request ("Show anyway"). This lets teams investigate systems and workflows that exist only in lower environments, in those environments, with normal links. |
| Workflow differs per environment | Optional `environments` on a workflow connection (empty = everywhere). A connection is hidden in an environment where either end is not deployed, so added calls need no list; only a call that a new version replaces gets one (for example old `A -> B` in `[prod]`). No workflow versions. Topology and Investigate follow the chosen environment. |
| Tool coverage | Tools bound on the system + tools bound on its platform + the product default tool (only for `application` systems, never for external ones) minus the system's `excludedToolIds` (new, optional; must be tools of the product). An excluded tool gives no link and no missing-link reason. |
| Systems without their own logs | A database, queue or similar with no covering logging tool gets no log link. In a workflow its row says where its logs are: reason `LOGS_FROM_CALLER` naming the calling system(s) from the workflow connections (for example payment-service, `database_write`). Investigated alone, it shows only its health link (if an APM entry covers it) and its dashboards. Later: add the connection's table or topic as a filter on the caller's search. |
| Dashboards | Listed per system: the system's own dashboards always; inherited platform and workflow dashboards are dropped when their tool is in `excludedToolIds`; all are filtered by environment and region. Workflow dashboards only when a workflow is in the request. |
| New tools | A YAML dialect file in `flowark-dialects` (rebuild) or in `FLOWARK_DIALECTS_DIR` (restart, no rebuild). A tool with its own URL pattern needs no file. Engine code changes only for a new URL encoding (today: percent, none, rison, AWS console, json) or a new link kind. The UI vendor list is hard-coded today (`StepTools.VENDORS`); see open items. |
| Dialect files | One file per vendor and major version covering every link kind the vendor offers (a kind not in the file is not offered): `roleFields`, `sourceRoles`, `variables`, and per kind `identifierRoles`, `requiredRoles`, `fieldRoles`, `queryPrefix` (may hold `{{placeholders}}`, filled unencoded: Loki writes its stream selector there), `querySuffix` (text after the last clause: the closing brace of a TraceQL query), `clause` (format, quote, escape), `join`, `anyOf`, `list.join`, `time.style`, `url.pattern`, `url.encoding` (`query`, `none`, `rison`, `aws_console`, `json`: the value is escaped for a JSON string, then percent-encoded, for URL state kept as JSON such as Grafana Explore). Unknown vendors use `generic` (the link opens the tool, the query is shown to copy). Old vendor keys stay as aliases (`elk`, `kibana` -> elastic; `cloudwatch` -> aws-cloudwatch; `grafana` -> grafana-loki; `custom` -> generic with the tool's pattern). |
| Golden examples | `v1.examples.yaml` beside each dialect: input fields (as the resolver produces them), identifier, window, tool address, and the exact query and URL expected (or the missing reason). Used only by the build (`DialectExamplesTest`), never at run time. A changed output of a published version fails the build. |
| Placeholders | Kept: `{{base_url}}`, `{{filters}}`, `{{index}}`, `{{identifier_field}}`, `{{correlation_id}}`, `{{time_from}}`, `{{time_to}}`, `{{time_from_epoch}}`, `{{time_to_epoch}}`, `{{environment}}`, `{{region}}`, `{{system_name}}`, `{{attr.<name>}}`, bare tool variables. New: `{{query}}`, `{{from}}`, `{{to}}` (dialect time style), `{{identifier}}`, `{{role.<role>}}`, `{{var.<name>}}`. Unknown placeholders are reported at save time and give `UNRESOLVED_PLACEHOLDER` at run time. |
| Errors only (MVP) | A switch on Investigate (request `errorsOnly`) adds an error clause to every log search: system rows, the workflow-wide search and identifier-only searches. Health, Problems and Trace links are unchanged. The clause comes from attribute fields with role `level`, whose value is the error value (for example product `level=ERROR` or `severity=error`); fields with role `level` are used only when the switch is on. Without such a field the dialect's default is used (`roleFields.level` and `errorValues`, for example Splunk `level` / `ERROR`, Datadog `status` / `error`). Several error values are ORed. Links only: Flowark counts nothing. |
| Workflow-wide log search (MVP) | For a request with a workflow and no system (modes a and b), one extra log search per logging tool entry that covers the workflow's systems. Fields that are the same for all those systems are written once; each system's own fields form a group, and the groups are ORed (`index="prod" ((app="a" cluster="x") OR (app="b"))`), then the identifier and the error clause. Systems not deployed in the environment, excluded for that tool, external or without their own logs are left out. A system covered by another logging tool goes into that tool's search. The dialect gives the group and OR formats (`group`, `anyOf`). |
| Problems link (MVP) | New link kind `problems`: the APM tool's problems or alerts page filtered to services. Offered for APM entries whose dialect has a `problems` pattern ("APM only" = service, problems; "APM and traces" = service, trace, problems). Workflow requests get one Problems link per APM entry with the services (role `service`) of the workflow's deployed systems it covers (new placeholder `{{services}}`, joined per the dialect's `list` format). System requests show it in the system's Health panel. No service field at all gives `NEEDS_ATTRIBUTES`. |
| Post-MVP (Flow Pulse) | Error counts, open problems and SLO burn read from the tools' APIs and shown as status per system and on the flow; scheduled checks and alerts. Uses the same fields, `level` role and dialects. |
| API changes (additive) | System: `environments`, `excludedToolIds`. Connection: `environments`. Investigation result: per system `deployed`, `kind` on links and missing links, reasons `NO_ADDRESS_IN_ENVIRONMENT`, `NEEDS_ATTRIBUTES`, `IDENTIFIER_REQUIRED`, `KIND_NOT_SUPPORTED`, `NOT_DEPLOYED`, `EXTERNAL_SYSTEM`, `LOGS_FROM_CALLER`, `UNRESOLVED_PLACEHOLDER`; request `identifierRole` and `errorsOnly`; result `workflowLinks` (workflow-wide log searches, whole-transaction trace, problems links); link kind `problems`. Tool: `links`. JSON Schema and golden fixtures follow when built. |

Open items (proposals, not decided): `GET /api/v1/catalog/dialects` so the Tools step lists vendors and their link options
from the dialect files instead of a hard-coded list; an optional version pin on a tool (`dialect: "splunk@1"`); whether
golden examples also ship in the jar for a before/after preview when a tool moves to a new major version.

### Linking scenarios (for API and UI automation)

`API` = integration test against the investigation endpoints; `UI` = component or end-to-end test of Investigate,
Systems, Workflows or Setup; `Build` = dialect test in `flowark-dialects`. Data: product with environments dev, test,
prod (prod multi-region with platform locations), tools Splunk (logging), Dynatrace Logs (logging, `links: [log_search]`),
Dynatrace APM (apm, `links: [service, trace]`), Grafana (metrics); workflow Settle Payment.

| ID | Scenario | Given | Expected | Test |
|---|---|---|---|---|
| LE-01 | Nothing but environment | environment only | 400, at least one of identifier, workflow, system | API |
| LE-02 | Workflow + identifier | Settle Payment, `corr-abc-123`, prod | One row per system in flow order; Logs, Health and Trace links from each covering entry; one workflow-level trace from Dynatrace APM; dashboards below | API, UI |
| LE-03 | Workflow, no identifier | Settle Payment, prod | Logs links with fields and time window but no identifier clause; Health links; Trace missing with `IDENTIFIER_REQUIRED`; no workflow trace | API, UI |
| LE-04 | System + identifier | payment-service, `corr-abc-123`, prod | One row; no workflow-layer fields; no workflow dashboards | API |
| LE-05 | System only | payment-service, prod | As LE-03 for one system | API, UI |
| LE-06 | System + workflow | payment-service + Settle Payment, object id `PAY-42` | One row; the workflow's object-id field is used; workflow-tagged dashboards included | API |
| LE-07 | Identifier only | `corr-abc-123`, prod | No system rows; one log search per logging entry and one trace search per trace entry; workflow chips that keep the identifier | API, UI |
| LE-08 | Identifier only, index on the product | product field `index=payments` | Query contains `index="payments"` | API |
| LE-09 | Identifier only, index on systems | systems carry `index=payments` and `index=orders`, no product index | Query contains `(index="payments" OR index="orders")`; cluster and namespace fields are not in the query | API, Build |
| LE-10 | Identifier only, no index anywhere | no field with role index | No index clause; with a tool-wide `index=*` that value is used | API |
| LE-11 | Identifier only, no usable tool | no logging or trace entry with an address in prod | 400 (as today) | API |
| LE-12 | Object id instead of correlation id | `identifierRole: object_id`, `PAY-42`, Settle Payment | The workflow's object-id field is the identifier clause; the correlation field is not used | API |
| LE-13 | Tool-bound identifier field | product `correlationId` (any tool) and Datadog-bound `@correlationId` | Datadog link uses `@correlationId`, other tools `correlationId` | API |
| LE-14 | Index at any scope | `index` set only on the environment prod | Every prod log search uses it; dev does not | API |
| LE-15 | Deployed everywhere by default | system and platform without environment lists | Available in every environment | API |
| LE-16 | Platform not in prod | platform environments `[dev, test]`, investigate the workflow in prod | Row returned with `deployed: false`, warning "not deployed in prod"; links present; UI shows the row greyed with "Show anyway" | API, UI |
| LE-17 | System not yet in prod on a shared platform | AKS in all environments, system `environments: [dev, test]` | Same as LE-16 | API, UI |
| LE-18 | Lower environment | LE-17's system investigated in dev | Normal row, no warning | API |
| LE-19 | System list wider than its platform | system `environments: [prod]`, platform `[dev, test]` | Save rejected with 400 and the field path | API, UI |
| LE-20 | Workflow grows in lower environments | 5 systems in prod, a 6th with `environments: [dev, test]` | Prod: 5 rows + 1 not-deployed row; dev: 6 rows | API, UI |
| LE-21 | Replaced call | old `A -> B` with `environments: [prod]`; new `A -> New -> B` | Prod topology A -> B; dev topology A -> New -> B; added calls hidden in prod without a list | API, UI |
| LE-22 | Platform tool reaches its systems | Splunk bound on platform AKS prod | Every system on it gets Splunk links | API |
| LE-23 | Excluded tool | payments-db `excludedToolIds: [Splunk]` | No Splunk link and no Splunk missing reason for payments-db | API, UI |
| LE-24 | Database without a tool | payments-db (type database), nothing bound, product default Splunk | No default-tool link | API |
| LE-25 | Application without a tool | application system, nothing bound | Product default tool links | API |
| LE-26 | External system | `boundary: external` | No links, reason `EXTERNAL_SYSTEM` | API |
| LE-27 | Excluding an unknown tool | `excludedToolIds` with an id of another product | 400 | API |
| LE-28 | Logs from the caller | payment-service writes payments-db (`database_write`), Settle Payment in prod | payments-db row: `LOGS_FROM_CALLER` naming payment-service; UI links to that row | API, UI |
| LE-29 | Database investigated alone | payments-db with Dynatrace APM and dashboards | Health link and its dashboards only; no caller pointer | API |
| LE-30 | Dashboards and exclusions | platform dashboard bound to Splunk, payments-db excludes Splunk | That dashboard not listed for payments-db; the system's own dashboards listed | API |
| LE-31 | Dashboards by environment and region | dashboards scoped to prod and to a region | Only matching ones listed | API |
| LE-32 | Workflow dashboards | system-only request | No workflow dashboards | API |
| LE-33 | APM entry without a service field | Dynatrace APM covers a system with no `service` role field | Health missing with `NEEDS_ATTRIBUTES` | API, UI |
| LE-34 | Category default links | logging tool with empty `links` | Log search only | API |
| LE-35 | Kind not offered by the vendor | Splunk entry with `links: [service]` | Missing with `KIND_NOT_SUPPORTED`; the Tools step does not offer it | API, UI |
| LE-36 | No address in the environment | Dynatrace APM has no prod address | Missing with `NO_ADDRESS_IN_ENVIRONMENT` | API |
| LE-37 | Region default | prod multi-region, no region requested | Platform default location used and returned | API |
| LE-38 | Unknown region | region not among the platform's locations | 400 | API |
| LE-39 | Equal-specificity conflict | two values for one field at the same layer and specificity | Warning naming both; result still built | API |
| LE-40 | Unknown vendor | vendor `acme-logs`, no pattern | Generic dialect: link opens the base address, query shown with Copy | API, UI |
| LE-41 | Tool with its own pattern | `custom` with `{{base_url}}/search?q={{identifier}}&from={{time_from}}` | Pattern filled; old placeholder names still work | API |
| LE-42 | Unknown placeholder | pattern with `{{foo}}` | Rejected on save; at run time `UNRESOLVED_PLACEHOLDER` | API |
| LE-43 | Old vendor keys | tool vendor `elk` | Uses the elastic dialect | API |
| LE-44 | Extra dialect folder | valid YAML in `FLOWARK_DIALECTS_DIR`, restart | Vendor available without a rebuild; an invalid file is skipped with a logged warning | API |
| LE-45 | Golden examples | a dialect change alters a published example's URL | Build fails naming the example | Build |
| LE-46 | Quoting | value with a double quote | Escaped per the dialect (Splunk `\"`) | Build |
| LE-47 | Errors only | Settle Payment, `errorsOnly: true` | Every log search (rows and workflow-wide) ends with the error clause; Health, Problems and Trace links unchanged | API, UI |
| LE-48 | Error field from attributes | product field `severity=error` with role `level` | Error clause `severity="error"` instead of the dialect default | API |
| LE-49 | Several error values | `level` fields `ERROR` and `FATAL` | `(level="ERROR" OR level="FATAL")` | API, Build |
| LE-50 | Errors only off | same data, `errorsOnly: false` | No `level` field in any query | API |
| LE-51 | Workflow-wide log search | Settle Payment in prod | One Splunk search: shared fields once, one group per covered system ORed; Fraud Check (not deployed), Payments DB (excluded), Order Events (no own logs) and Card Network (external) left out | API, UI |
| LE-52 | Workflow-wide, with and without identifier | modes a and b | Mode a adds the identifier clause; mode b uses fields and time window only | API |
| LE-53 | Two logging tools in one workflow | some systems on Splunk, others on Dynatrace Logs | One workflow-wide search per tool, each over its own systems | API |
| LE-54 | Problems for a workflow | Dynatrace APM covers 5 deployed systems with service fields | One Problems link listing those 5 services | API, UI |
| LE-55 | Problems without service fields | APM entry covers systems but none has a `service` field | Problems missing with `NEEDS_ATTRIBUTES` | API |
| LE-56 | Problems for one system | system request, APM entry covers it | Problems link for that service in the Health panel | API, UI |
| LE-57 | Vendor without a problems page | APM dialect has no `problems` pattern | Not offered in the Tools step; no Problems link | API, UI |
| LE-58 | Identifier only with errors | `corr-abc-123`, `errorsOnly: true` | Each log search has the identifier and the error clause | API |

### Linking engine: as built (2026-11-10)

| Topic | What was built |
|---|---|
| Modules | `apps/flowark-linking` (plain Java: `Dialect`, `YamlDialect`, `DialectRegistry`, `UrlTemplate`, `UrlEncoding`, `LinkBuilder`, `BuildRequest`, `Built`, golden `GoldenRunner`) and `apps/flowark-dialects` (YAML only: generic, splunk, datadog, dynatrace, elastic, aws-cloudwatch, grafana-loki, tempo, jaeger, each with `v1.examples.yaml`). The API depends on the engine and has the dialects at runtime only. |
| Resolver | `ContextResolver` stayed in the API (it works on JPA entities). It gained the tool layer, roles, owners, deployment (`deployed`), exclusions, the application-only default tool and role-based replacement of identifier fields. The engine takes the resolved fields, so moving the resolver later changes no caller. |
| Old code | `deeplink` (`DeepLinkEngine`, `LinkRenderer`, `VendorAdapters`) is gone. Old vendor keys are aliases (`elk`, `kibana`, `cloudwatch`, `grafana`, `custom`). |
| Dialects shipped | Only vendors whose URLs were already in use plus their documented APM pages (Datadog, Dynatrace, Elastic). New Relic, OpenSearch, Jaeger, Tempo, Azure and GCP are not shipped: their URL formats must first be confirmed against each vendor's documentation and locked with golden examples. The mechanism is the same (a YAML file). |
| Reasons | Wire values are lowercase (`identifier_required`, `not_deployed`...), like every enum. An unresolved placeholder keeps the link (literal placeholder, listed in `unresolvedVariables`) instead of dropping it, as before. |
| Tool links | `links` on a tool (migration V7); empty means: a tool with a `searchUrlTemplate` searches logs, else the category default (logging log_search, apm service + problems, tracing trace, others none). An APM entry that is also used for logs says so (`links: [log_search]`); the demo does this for Datadog and Grafana. |
| Errors only | Request `errorsOnly`; clause from fields with role `level`, else the dialect default (`roleFields.level` + `errorValues`). |
| Not deployed | Request `showUndeployed` (the "Show anyway" button) builds links for undeployed systems; by default the row has `deployed: false` and a `not_deployed` missing link. |
| Workflow-wide links | `workflowLinks` in the result: one log search per logging tool, one trace per trace tool (missing without identifier), one problems link per APM tool; for identifier-only requests it also carries the other logging tools and the trace links (`aggregatedLink` stays the preferred logging tool). |
| Topology | `GET .../topology?environmentId=` flags `deployed: false` nodes and leaves out calls that do not happen in the environment. |
| Attributes API | `GET /systems/{id}/attributes`, `GET /attributes`, `POST /attributes/detect` (rule table in `AttributeDetector`, no AI), `POST /attributes/changes?dryRun=`; `GET /catalog/dialects`. Product definition: `links` on tools, `environments` and `excludedTools` on systems, `environments` on calls, `role` on fields (schema updated); a field name may start with `@`. |
| UI | Investigate shows the results of all six cases (topology, workflow cards, system table, receives and sends, Errors only, Show anyway); Attributes & Tools has both tabs; the Tools step offers the purposes a vendor supports; Systems has Deployed in and Tools that do not apply; Workflows has calls per environment and a topology environment choice. |
| Tests | 227+ Gradle tests (engine, dialect golden examples, `LinkingIT`, `AttributesIT`); Vitest unit tests; Vitest integration tests through MSW against the recorded backend (`src/integration`); Playwright end-to-end tests against the real API (`e2e`, `npm run e2e`). |

Not built from the design: deployment push and nightly collector (post-MVP as decided), a version pin on tools and the golden examples in the API (open items), the engine-side move of the resolver.


## Organization scope (v0.6, built)

Built 2026-11-10. Environments and tools moved from the product to an organization shared by the organization's
products, so a multi-tenant deployment defines Splunk, production and so on once instead of per product.

| Topic | What was built |
|---|---|
| Model | New `Organization` (name, description, metadata), with `Environment` and `Tool` keyed by `organizationId` instead of `productId` (unique name within the organization). `product_environments` and `product_tools` link a product to the organization items it uses, each row optionally carrying the product's own attribute entries as an override on top of the organization's. A product has exactly one `organizationId`, set on create (named, or implied when the deployment has only one organization, or a new "Default organization" when it has none). |
| Catalog | `EnvironmentCatalog` kept its product-keyed `list`/`find`/`findByName` (now answered from the link table) and gained organization-keyed `listInOrganization`/`findInOrganization`/`findByNameInOrganization`, `overrides(productId, id)` and `productIds(id)`. A new `ToolCatalog` mirrors it; `RelationalToolCatalog` replaces the direct `ToolRepository` use in `ContextResolver`, `InvestigationService`, `AttributesService`, `AttributeSupport`, `SystemService` and `ProductService`. `ArchitectureTest` now guards both repositories the same way. |
| Services | `OrganizationService` (CRUD; delete refused while it has products, environments or tools). `EnvironmentService`/`ToolService` keep their product-scoped methods (`create`/`update`/`delete` on `/products/{id}/...`) for backward compatibility: create now creates in (or links to) the product's organization, update changes the organization row for every product that uses it, delete only stops the product using it. New `use`/`stopUsing` methods and a `ProductScopeService` back the scope endpoints. |
| Resolver | `ContextResolver` applies a tool's and an environment's organization attributes, then immediately applies the product's own override for that tool/environment in the same layer, so the override wins by field name without adding a layer. |
| Endpoints (additive) | `/api/v1/organizations` CRUD; `/api/v1/organizations/{id}/environments` and `/tools` (the organization's own CRUD, replacing the product paths as the place names are enforced unique and deleted); `/api/v1/products/{id}/scope` (GET: every organization environment/tool, whether this product uses it, its override, how many products use it) and `PUT`/`DELETE` `/scope/environments/{id}` and `/scope/tools/{id}` to start/stop using one and set its override. `POST /products` takes an optional `organizationId`; `GET /products?organizationId=` filters. The existing `/products/{id}/environments` and `/tools` (GET/POST/PUT/DELETE) are unchanged in shape, so nothing that used them needed to change. |
| Migration | V8 adds the tables (additive); the Java migration V9 creates one organization per existing deployment, merges same-named environments across products into one row (case-insensitive; a merged copy's own attributes become that product's override) and merges tools that are otherwise identical (vendor, category, URLs, template, variables, link kinds), renaming a differing duplicate `Name (Product)`; every id stored inside JSON (`attributes`, `dashboards`, system `environments`/`excludedToolIds`, connection `environments`, defaults) is remapped to the kept id. V10 drops `product_id` from `environments` and `tools` (SQLite rebuilds the three tables, since it cannot drop a foreign-key column). |
| Seed | One "Demo Organization"; "Flowark Demo" uses all 3 environments and 8 tools, "Logistics Platform" uses `production` and `Datadog` from the same organization, removing the name collisions the two products used to have. |
| Web | New `/organizations` page: create an organization, manage its environments and tools, and create products in it (there was no product-creation screen before). A fresh deployment with zero products shows only this page until the first organization and product exist. `types.ts`/`hooks.ts` gained the organization and scope types and hooks; existing pages (Setup, Settings, Investigate, Systems) needed no change, since the product-scoped endpoints they call kept their shape. |
| Tests | New `OrganizationIT` (CRUD, sharing one environment/tool across two products, overrides, delete guards, cross-organization isolation, implicit/required `organizationId`) and a `MigrationIT` case that upgrades two products with a colliding environment name and a differing tool and checks the merge, the rename and the remapped references. New web integration test `organizations.test.tsx`. All existing Gradle and Vitest tests pass unchanged; Playwright e2e passes unchanged. |

Not built: authentication and per-organization roles, moving the resolver into the engine module, a document-level
"organization definition" JSON Schema and reference-only product documents (the `/configuration` document still
exports and applies a product's full environment and tool definitions, which now live in the organization — applying
one product's document therefore still creates or updates the organization's rows, it just no longer deletes an
environment or tool that another product uses, since `prune` only removes the product's reference).

## Organization platforms and JSON definitions (v0.7, built)

Design and screens: `docs/design/organization-platforms-and-workflow-json.md`. What was built:

- **Platforms belong to an organization.** `platforms.organization_id` (not null) and `owner_product_id`: set means the
  platform is private to that product, null means it is shared and each product chooses it (`product_platforms`, with the
  product's own attribute entries as an override, applied by `ContextResolver` and shown by `AttributesService` as
  `product_platform`). Names are unique within the organization, private ones included. Migration V11 (SQL on H2, a table
  rebuild on SQLite like V10): every existing platform stays private to its product, so nothing changes until someone shares one.
- `PlatformCatalog` has a product side (private + used) and an organization side, like environments and tools.
  `/products/{p}/platforms` keeps working: create makes a private platform (or starts using the shared one with that name),
  update of a shared platform changes it for everyone, delete removes a private platform or only stops using a shared one.
- New endpoints: `/organizations/{o}/platforms` (CRUD, 409 while a product uses it or a system runs on it) and
  `PUT|DELETE /products/{p}/scope/platforms/{id}` (`ProductScopeDto.platforms`, `ScopeItemDto.privateToProduct`).
  `PlatformDto` gained `organizationId`, `ownerProductId`, `productIds`, `productAttributes`.
- **Item JSON.** For organization platforms, a product's private platforms, systems and workflows:
  `GET {base}/definitions`, `GET {base}/{id}/definition`, `POST .../validate`, `PUT .../definitions` (`DefinitionRequest`:
  `content` text, `mode` merge or sync, `dryRun`, `prune`, `createMissingSystems`, `platformId`; answer `DefinitionPreview`).
  Items are the `$defs` platform, system and workflow of the product definition schema, with names instead of ids and no `id`;
  they are validated with `DefinitionSchemaValidator.validateItem`, then applied through `DefinitionApplier.applyItems` (the same
  services as the product document), so every rule holds. One transaction; validation and dry runs roll back; sync deletes need
  `prune` and are subject to the services' guards; a workflow naming missing systems is refused (409) unless
  `createMissingSystems` creates them on `platformId`, flagged `needsReview`.
- Only private platforms get JSON from a product page; an upload naming an organization platform is refused.
- Tests: `OrganizationPlatformIT`, `DefinitionIT`, `DefinitionAtomicityIT` (not transactional: dry runs and refused applies
  write nothing), `MigrationIT` (V11), and `apps/flowark-web/e2e/crud.spec.ts` (create, view, update, delete of every object
  from the UI against the real API).

## Platform types by kind (v0.8, built)

A platform's `type` now says **what kind of platform** it is, not which vendor product. Version 1 had a short vendor
list (`aks`, `eks`, `gke`, `lambda`, `function`, `ecs`, `linux`, `weblogic`, `tomcat`, `kafka`, `other`) that could
not describe most real estates.

| Decision | Resolution |
|---|---|
| Types | Compute: `kubernetes`, `serverless` (functions), `container_service` (ECS including Fargate, Cloud Run, Container Apps), `app_platform`, `application_server`, `virtual_machine`, `bare_metal`, `mainframe`, `static_hosting`. Integration: `integration`, `api_gateway`, `workflow_orchestration`. Messaging: `event_streaming`, `message_queue`, `event_bus`. Data: `relational_database`, `document_database`, `key_value_database`, `cache`, `search`, `data_warehouse`, `data_processing`, `graph_database`. Storage: `object_storage`, `file_storage`. AI: `ai_service`. SaaS, by purpose (with `deploymentModel: saas`): `crm`, `erp`, `payments`, `identity`, `communications`, `itsm`, `external_api`. Fallback `other`. |
| Vendor product | Not a field. It is in the platform name, in `provider` for cloud, and optionally in free-form `metadata.technology` (`eks`, `openshift`, `weblogic`), which the discovery prompt fills. Nothing in Flowark reads the platform type or `technology` to build links. |
| Breaking enum change | The one deliberate exception to "model changes are additive". `PlatformType` reads the version 1 values through `@JsonCreator` (`PlatformType.LEGACY`) and never writes them. The JSON Schema lists only the new values, and `DefinitionSchemaValidator` validates a copy with the old values mapped, so old product documents and item JSON still validate and apply. |
| Migration V12 | `PlatformTypeMigration` (Java, shared by H2 and SQLite) rewrites each stored version 1 value to its kind: `aks`, `eks` and `gke` become `kubernetes`; `lambda` and `function` become `serverless`; `ecs` becomes `container_service`; `linux` becomes `virtual_machine`; `weblogic` and `tomcat` become `application_server`; `kafka` becomes `event_streaming`. The old value is kept in `metadata.technology` unless the platform already has one. The mapping is frozen in the migration, not taken from the enum. |
| UI | The platform form groups the types (`<optgroup>`) with readable labels and typical products as hints (`PLATFORM_TYPE_GROUPS` in `api/types.ts`). Tables show the label. The mock maps the old values the way the API does. |
| Seed | EKS and AKS are `kubernetes`, Lambda is `serverless`, MSK is `event_streaming`, MuleSoft CloudHub is `integration`, Stripe is `payments`, Azure SQL MI is `relational_database`. "AWS data services" stays `other`, because it groups several services. |
| Discovery prompt | `onboarding/systems-discovery`: one platform per kind of managed service, per provider and region (`AWS RDS eu-west-1` as `relational_database`), typed by kind, with `metadata.technology` recommended. |
| Tests | `ContractSerializationTest` (old values read, new written), `PlatformIT` (an old value stored as its kind, unknown values refused), `DefinitionIT` (old values in item JSON validate and apply), `MigrationIT` (V12 on H2 and SQLite, keeping an existing `technology`), and web `pages.test.tsx` (grouped picker saves `crm`). |

## Entry types and protocols (v0.9, built)

Workflows can now start from anything, not only an HTTP call, and connections can name every kind of system Flowark
supports. These are what the workflows discovery prompt needs.

| Decision | Resolution |
|---|---|
| Entry type | `EntryPoint.type` (`EntryType`): `http`, `grpc`, `soap`, `graphql`, `websocket`, `message`, `schedule`, `event`, `file`, `database_trigger`, `manual`. A missing type means `http`, so old requests and documents are unchanged. `endpoint` is read by type: a path, `Service/Method`, an operation, a topic or queue, a cron expression, an event, a file pattern, a table, a job name. |
| Method | Required for `http` and refused for every other type, enforced in three places: `@HttpMethodForHttpEntries` (model), `WorkflowService.apply` (a 400 for every path, JSON included) and the schema (`if`/`then`/`else`). This was the only relaxed constraint: `entry_method` became nullable. |
| Protocols (additive) | Added `soap`, `graphql`, `websocket`, `jms`, `service_bus`, `event_hubs`, `pubsub`, `eventbridge`, `event_grid`, `nats`, `pulsar`, `mqtt`, `cache_read`, `cache_write`, `object_storage_read`, `object_storage_write`, `file_read`, `file_write`, `smtp`, `other`. The server does not branch on protocol values. The web app groups them by family. |
| Migration V13 | `workflows.entry_type VARCHAR(30) NOT NULL DEFAULT 'HTTP'`, and `entry_method` nullable. H2 uses plain SQL. SQLite rebuilds `workflows` (`SqliteWorkflowEntryTypeRebuild`, as in V10 and V11, with foreign keys deferred and then checked). |
| API | `entryType` filter on the workflow list; `TopologyNode.entryType`; `WorkflowImportPreviewItem.entryType`. The export always writes `type` and writes `method` only for http. The in-app AI prompt (`PromptTemplates`) knows the entry types and protocols. |
| Seed | "Nightly Settlement Report" (a `schedule` entry: Payments DB read, then publish to `settlements.daily`). The Redis read in "Payment History" is `cache_read`. |
| UI | Entry type select, method only for http, endpoint label and placeholder by type (`ENTRY_TYPES`), `entryLabel()` on the cards and import preview, grouped protocol select (`PROTOCOL_GROUPS`), and `protocolFamily()` for the topology and Investigate wording. |

## Workflows discovery prompt (v0.9, built)

`onboarding/workflows-discovery` is the second onboarding prompt, built and checked like systems discovery. The
rules that both prompts share now live in `onboarding/common/rules`.

| Decision | Resolution |
|---|---|
| Input | The systems inventory (`systems.json` and `resources-used.json`, or a Flowark download). Workflows only name inventory systems. A missing system is reported and goes back to systems discovery; `createMissingSystems` is never used. |
| Scope | End to end. A workflow starts at an `edge` entry and follows calls into other product repos, and through topics to the product's consumers, until it reaches an external system. Only calls that leave a system are output. |
| No duplicates | An **entry registry** of every entry point in every repo is built before any workflow. `edge`: own workflow. `inlined`: only called internally, so it appears inside its callers' workflows. `orphan`: no caller found, own workflow with `needsReview`. `skip`: confirmed admin or health. Deduplication is by entry id (`<system> <type> [METHOD] <endpoint>`), never by resource, so tables and topics repeat across workflows. |
| Skips | Health, metrics, docs, admin and ops endpoints are proposed in one batch question. Simple flows (one read) are kept and tagged `simple`. |
| Checks | `onboarding/check.py` (with `check_workflows.py`) checks every example: the schema `$defs/workflow`, inventory names, method only for http, protocol vs target type (database, cache, storage, messaging), `metadata.entryId`, and one workflow per `edge`/`orphan` entry with none for `inlined`/`skip`. |

## Onboarding prompts in the UI (v0.10, built)

The two discovery prompts (`onboarding/`) are served by the API and offered on the pages where their output is uploaded.

| Decision | Resolution |
|---|---|
| Single source | `onboarding/` stays the only source. `build.py` also writes `dist/index.json` (name, title, description, order, runAfter, file names, Copilot size). |
| Packaging | `apps/flowark-api-service/build.gradle` copies `onboarding/dist` onto the classpath under `onboarding/` (like the model's `docs/schema`), so users get the prompts that match the Flowark version they run. Rebuild with `python onboarding/build.py` before `./gradlew build` after changing the rules. |
| API | `GET /api/v1/onboarding/prompts` (the list, in the order to run them), `/{name}/copilot` (`text/markdown`, attachment) and `/{name}/claude` (a zip of `flowark-<name>/` built from the classpath files, cached). Unknown name: 404. `OnboardingController`, `OnboardingPromptDto`, `OnboardingIT`. |
| Context | No new endpoint: the product's configuration export (`GET /products/{id}/configuration`) is `flowark-context.json`. The prompts read it at Setup when given (`common-05-repository-access`) and ask only for what it does not answer. |
| UI | `DiscoverWithAi` cards: Copy for Copilot, Download for Copilot, Download Claude skill (.zip), Download context, and a collapsed how-to (Copilot in the browser, VS Code agent mode, Claude Code, claude.ai, Bitbucket). Systems and Platforms pages: the systems prompt (collapsed); Workflows page: the workflows prompt; Setup step 1: both, in order. |
| Old card | The "Extract a workflow with AI" card and `useWorkflowPrompt` are removed from the UI. The endpoint `GET /products/{id}/workflows/ai-prompt-template` stays (published API). |
| Mock | `record-mock-data.mjs` records the list, both Copilot files and both zips (base64); `mock/install.ts` serves them, so copy and download work offline. |


## One product discovery prompt, AI first in Setup (v1.0, built)

Supersedes the placement and the two-prompt rules of "Onboarding prompts in the UI (v0.10)" above. Setting up a product
was too hard: two prompts, run in order, uploaded on three pages, behind a folded section.

| Decision | Resolution |
|---|---|
| One prompt | `product-discovery` replaces `systems-discovery` and `workflows-discovery`. One run, two parts (A platforms and systems, B workflows), one output: `flowark-product.json`, a product definition document with `version`, `product`, `attributes` (product-wide log fields, only with evidence), `platforms`, `systems`, `workflows`. Never `environments` or `tools`: they stay the organization's and are referred to by name. |
| Sources | `onboarding/product-discovery/rules` holds the role and phases (00) and the one output contract (90). The rule and example folders of the two old prompts stay as the parts; their own 00 and output contract files are not published. `build.py` publishes the parts as `systems-*` and `workflows-*` and rewrites every rule reference. |
| Size | The single Copilot or Cursor file is about 160 KB (around 40k tokens); the build limit is 165 KB (was 110 KB per prompt). The user agreed to about 160 KB; the last 5 KB came with the log-field rules below. |
| Assistants | GitHub Copilot (prompt file), Claude Code (skill zip) and Cursor (a `.mdc` project rule, `alwaysApply: false`). claude.ai is no longer offered in the UI. |
| API | `GET /api/v1/onboarding/prompts` lists the one prompt; `/{name}/cursor` is new (404 when a prompt has no Cursor form). `OnboardingPromptDto` gained nullable `cursorFileName` and `cursorBytes` (additive). The old names answer 404. |
| UI | Setup step 1 is **Set up with AI** (`SetupWithAi` in `components/DiscoverWithAi.tsx`): the sparkle of AI Assist, three assistant tiles with their marks, then 1 pick the assistant (copy or download, Download context), 2 run it (full instructions per assistant, Bitbucket, what it reads and writes), 3 bring the result back (`ConfigurationApply`: Validate, Dry run, Apply). The Platforms, Systems and Workflows pages have no AI card; their Manual and Upload JSON stay. Attributes & Tools is unchanged. |
| Platforms | A platform in the document becomes the product's own (or starts using the organization platform of that name); shared ones are created under Organizations. |
| Later | The static wireframes, the app mocks and the docs s

## AI Assisted is the default mode (v1.0, built)

| Decision | Resolution |
|---|---|
| Default | A **new** product starts in `ai_assisted` (`Product.investigationModeDefault`); it is the MVP mode. Existing products keep their mode: no migration. Until a model and a connection are set, Ask falls back to links with its usual explanation (`not_configured`, `ai_disabled`). |
| Setup step 3 | AI Assisted is the first card, tagged MVP and Default; Links-Only is "No data read"; AI Assisted RCA stays Post-MVP. |
| Finish setup keeps the mode | The wizard used to write its stored `defaultMode` (always `links_only`) over the product's mode on Finish, which silently put an AI Assisted product back to Links-Only. `SetupService` no longer writes the mode: step 3 saves it on the product (`PUT /products/{id}`). `SetupData.defaultMode` is informational and may be `ai_assisted` or `links_only`. |

## Attributes without a sample log per system (v1.0, built)

A field **name** is the same for every system on a platform in a given tool; only the **value** differs per system.

| Decision | Resolution |
|---|---|
| The prompt finds the fields | `onboarding/systems-discovery/rules/60-attributes-and-metadata.md` has "Where a field comes from", in order: the log shipper or agent configuration in a repository, the deployment descriptor's logging settings, the application's own logging configuration, **one sample line per tool and platform kind** asked once in Setup, then vendor defaults (listed in the report as "to check"). Never a line per system. |
| Every platform and stack | Besides Kubernetes, serverless, ECS and application servers: Docker and Compose on a server, a local environment (only when it is one in Flowark), cloud container services and app platforms, static front ends (no server logs: access logs or browser monitoring, else no attributes). Example `10-docker-compose-python-and-static-ui`. |
| Flowark checks them | `POST /api/v1/products/{id}/systems/{systemId}/attributes/check` (`AttributeCheckService`): for each log tool that covers the system, the scope-only log search the linking engine builds is run through the tool's read-only connector; the answer per tool is `found`, `none`, `failed` or `not_checked` with the reason. One row at most per search, **counts only, never a record**, no model call, no spend, nothing stored. |
| Gates | Not run when the product is Links-Only, the agent service is not set up, reading is off for the environment (the per-environment AI switch), no connection is saved, or the vendor is not Dynatrace, Datadog or Splunk (1.0.0 adapters). The spend cap does not apply: no model is called. |
| Agent contract | `ConnectorTestRequest` gained optional `query`, `ConnectorTestResult` optional `matches` (`docs/schema/agents/adapter.schema.json`, additive). With a query the test read runs `search_logs` with it, `maxRows` 1, in place of the vendor's probe. |
| UI | Attributes & Tools is **one page, no tabs** (the three tabs were confusing): the systems with the result of **Check all systems** per log tool; the open system below it with its attributes (the values that win and where each is set), the search Flowark runs and **Check again**; a paste box for ONE sample log that opens by itself when nothing was found (Flowark proposes the level of each field and **Save and check again**) and is otherwise folded; and **More** (every layer, effective fields, other link kinds, search with an identifier). The prompt has normally filled the attributes already, so the page confirms them and fixes the few that are wrong. |
| Read-only principle | This is a read in AI Assisted mode, like Ask. Links-Only still reads nothing, and `validate-tool` still checks the URL format only. |
ite are updated after the user has reviewed the running UI. |


## Values per environment and the attributes assistant (v1.0, built)

One log line shows one system in one environment. Rules can carry the field names to the other systems of a platform (the
name is the same, the value is each system's own name), but no rule can know the cluster or server of another environment,
nor a deployed name that breaks the pattern: that comes from the repositories or from the user.

| Decision | Resolution |
|---|---|
| Setup prompt asks | `systems-60-attributes-and-metadata` "Values per environment": before emitting, the assistant builds a table of every environment-scoped value (cluster, namespace, servers, index, log group) per Flowark environment, found (with evidence) or missing, and asks for the missing ones in ONE message with its guesses in brackets; also for systems whose deployed name breaks the pattern. Answers go to the checkpoint (`answers.environmentValues`). Never copies one environment's value into another. Asked at the end of Phase 4 and again in Phase 7. |
| Same fields for other systems (no AI) | In the rule-based paste box, a field whose value is the open system's name (as written or as a slug) is offered to every other system on the same platform with that system's own name (not to databases, caches, brokers, storage); the user unticks or corrects, and "Save for N systems and check again" saves them together and checks every system. |
| Attributes assistant (AI) | `POST /api/v1/products/{id}/attributes/assist` (`AttributeAssistService`) -> agent `POST /v1/attributes/assist` (`attributes_assist.py`, contract `attributes.schema.json`). One request per turn, no stream and no state: the API sends the sample, the product's environments, tools, platforms and systems (with their stored fields), what the rule detector read, and the questions answered so far; the agent asks the small model (`models.log`, Haiku) once and returns what it understood plus ONE question (options, own text) or a proposal of changes. At most 3 questions, then it proposes. Changes naming anything outside the request are dropped by the agent and again by the API. Nothing is saved: the user unticks and saves through `POST /attributes/changes`, then every system is checked. |
| Tested with the real model | Claude Haiku 5.5 on the demo product: the right level for every field, a conflict with a stored value noticed by itself, about $0.01-0.02 a turn and two turns a conversation. Three fixes came from it, in code rather than prompt alone: a value known in one environment only becomes a question (the model sometimes just skipped it); a repeated question is sent back with "propose now"; a field that the stored data shows per system (a namespace per application) stays on the system. |
| Gates and cost | Like Ask: an AI Assisted product, agent service set up, AI on for the sample's environment, spend cap not reached; otherwise `status: unavailable` with the reason, and the page offers the rule-based box. No model configured is an answer, not an error. Each turn's cost is added to the month's spend. No tool is read. |
| Rule detector | Cluster and namespace names written with underscores (`kube_cluster_name`, `kube_namespace`, Datadog) are now read as cluster and namespace, not as system fields. |
| UI | In an AI Assisted product the open system shows the assistant (chat bubbles, answer chips, a review table by place with ticks, "Save N change(s) and check all systems", AI cost so far); "Find the fields without AI instead" switches to the rule-based box and back. A Links-Only product sees only the rule-based box. |

## Product documentation site, Docker and IDE configurations (v0.11, built)

| Decision | Resolution |
|---|---|
| Format | A static HTML site (`docs/site`), generated from HTML chapter fragments in `docs/site-src` by `build.py` (standard library only). Not Markdown, not a wiki: GitHub Pages or any static host. Theme and fonts follow the web app. |
| Staying true | Lists of enum values, dialects and prompts are generated from the source; `build.py --check` checks API paths against the saved OpenAPI spec, properties, environment variables, npm scripts, modules, files, links and images. |
| Screenshots | `apps/flowark-web/docs-capture/capture.spec.ts` (`npm run docs:capture`) performs every documented step against a fresh demo API and saves light and dark PNGs. A failing step means the guide is out of date. |
| Commands | `verify.py` runs the `data-verify` blocks on a clean copy (what a fresh clone holds) and records the result; pages show "verified <date>". Docker blocks are skipped where Docker is missing. |
| On command | The `update-docs` project skill finds what changed since the commit stamped in the site footer and updates chapters, screenshots and checks. |
| Docker | API image: multi-stage, JDK 21 build (rebuilds `onboarding/dist`), JRE 21 runtime, non-root, `sqlite` profile on `/data`, `SERVER_FORWARD_HEADERS_STRATEGY=framework`. Web image: nginx-unprivileged serving `dist/`, proxying `/api`, `/v3/api-docs` and `/swagger-ui` to `FLOWARK_API_URL`. Compose: web on 5173, API on 8080, volume `flowark-data`, `./dialects` on `/dialects`. Helm is guidance only (`kubernetes.html`). |
| Repo hygiene | `.gitignore` now keeps `gradle/wrapper/gradle-wrapper.jar`, `onboarding/dist/`, `.vscode/launch.json` and `.vscode/extensions.json`; without them a fresh clone could not build or serve the prompts. `.gitattributes` keeps `gradlew` LF. |
| Dialect check | `./gradlew :apps:flowark-dialects:checkDialects -PdialectsDir=<folder>` runs the golden examples of a drop-in dialect folder (`ExtraDialectsTest`, skipped in the normal build). |
| Bugs found | The organization Tools tab crashed with no tools (`ToolsEditor`); Setup step 4 did not send the tools a hand-made product uses (`SetupPage`). Both fixed with tests. |

## Data export and MySQL / Oracle (v0.12, built)

PR-18. A one-time move of everything in a database that was only for trying Flowark (in-memory H2, H2 file, SQLite) into
PostgreSQL, MySQL (and variants) or Oracle.

| Decision | Resolution |
|---|---|
| API | `GET /api/v1/export/status` (where the data is, rows per table), `/preview?target=&content=` (head and tail of the script, size, checksum, rows per table) and `/script?target=&content=` (the download, streamed). `target`: `postgresql`, `mysql`, `oracle`; `content`: `data` (default) or `full`. The earlier ANSI `GET /export/sql` and its hard-coded DDL are removed. |
| Engine | `com.flowark.api.export`: `SchemaReader` reads tables, columns, keys, unique constraints and the project's own `idx_` indexes from JDBC metadata (nothing is listed by hand, so a new migration is exported without a change here); tables are written parents first (Kahn); one `SqlDialect` per target. Read-only; the target database is never contacted. |
| Dialects | Quoted lower-case identifiers everywhere. PostgreSQL: identity columns, `RESTART WITH`, DDL and counters inside the transaction. MySQL: backticks, `AUTO_INCREMENT`, `DATETIME(6)`, `utf8mb4_unicode_ci` (exists on MariaDB too), index key prefixes where InnoDB's 3072-byte key limit would be passed. Oracle: `NUMBER`/`VARCHAR2(n CHAR)`/`CLOB`, identity `START WITH LIMIT VALUE`, `WHENEVER SQLERROR EXIT FAILURE ROLLBACK`. MySQL and Oracle commit each DDL statement, so for them the tables come first and the counters after `COMMIT`. |
| Oracle text | Oracle stores `''` as NULL (written as NULL). A newline is never written inside a literal: SQL*Plus ends a statement at a line that ends with `;` or holds only `/`, even inside quotes, so text is written as pieces joined with `\|\|` and `CHR(10)`; long text is cut at 1500 bytes and CLOBs use `TO_CLOB`. |
| Schema and data | Adds the tables and Flyway's own `BASELINE` row at the source's schema version, so Flowark validates the new database and reports "up to date". |
| MySQL and Oracle support | Required, otherwise a script for them has nothing to run on. Profiles `mysql` (also MariaDB: `FLOWARK_DB_URL=jdbc:mariadb://...`) and `oracle`, the drivers and Flyway modules, `hibernate.globally_quoted_identifiers=true` (names are created quoted and lower case; Oracle would upper-case them and refuses reserved words such as `MODE`). They start from one baseline migration, `db/migration/{mysql,oracle}/V13__baseline.sql`, generated from the H2 schema by the export code itself (`BaselineMigrationIT` fails when it is stale; regenerate with `-Dflowark.updateBaselines=true`). Later migrations are added to every folder. |
| Secrets | Never exported. `product_settings.ai_api_key_encrypted` (a leftover; secrets belong in the company vault) is written as NULL. |
| Timestamps | The entities hold `LocalDateTime.now(UTC)`; Hibernate runs with `jdbc.time_zone=UTC` and treats a `LocalDateTime` as a time in the JVM's zone, so on a JVM that is not in UTC the raw column value is shifted by the zone's offset (Flowark reads it back correctly). The export writes the UTC time Flowark shows, read through a UTC calendar with that shift undone. The Flowark that runs on the new database must run in UTC (containers do), or it shows the times shifted. Not fixed here: setting the JVM zone to UTC at start would remove the quirk. |
| Order | The app does not sort most lists, so a database may return rows in the order of its own index (MySQL: by the unique name index). Not a data difference. |
| Checksum | The last line of a script is `-- Checksum (SHA-256 of everything above): <hex>`; the preview returns the same value. |
| Verification | `scripts/export-verify/verify.sh` (Docker): for PostgreSQL 17, MySQL 8.4, MariaDB 11 and Oracle Free 23, each with "data only" and "schema and data", it loads the script with the database's own client (`psql`, `mysql`, `mariadb`, `sqlplus`), starts Flowark on the result and compares rows per table, every product definition, organizations with ids and timestamps, and that a new record gets a free id (`compare.py`). The data includes awkward values (`awkward-data.py`). |
| Known limits | Oracle: a NOT NULL text column that holds `''` cannot be loaded (Oracle has no empty string). Defaults of columns are not copied (Hibernate always writes every column). MySQL and Oracle scripts are not fully transactional (DDL). |

## API logging (v0.13, built)

| Topic | Decision |
|---|---|
| Controllers | `@Slf4j`; every endpoint logs INFO when called (`create workflow {} for product {}`); writes log INFO on success (`workflow {} (id {}) created for product {}`); reads log their result (counts) at DEBUG. `ArchitectureTest` fails a controller without a logger. |
| Errors | Everything reaches `GlobalExceptionHandler`. 4xx (not found, validation, conflict) is one WARN `<operationId> rejected (<status>): <reason>` with **no** exception object. Unexpected errors and `DataIntegrityViolationException` (a conflict the service checks missed) are ERROR with the exception object, so the stack trace is logged. The operation name is the controller method's `@Operation(operationId)`, else `Class.method`, else method and path. |
| Internal methods | DEBUG only where it helps diagnosis: layer, region and tool chosen per system, why a system has no link, rows read in an import, sync diffs, the configuration plan, export tables. |
| What is never logged | Bodies, query strings, investigation identifiers, attribute values, URLs, secrets. Request text goes through `LogText.safe` (one line, 200 characters). |
| Switching on DEBUG | `LOGGING_LEVEL_COM_FLOWARK_API=DEBUG`. The request id is in every line (`RequestLoggingFilter`). |

## Agent trail in the UI (MVP, decided 2026-12-04)

The record "AI activity is not stored and not shown in the UI" (docs/design/ai-agents.md section 6) is **changed for the UI part**:
every AI Assist run shows an **Agent trail** link next to Manual search once it ends (answered, failed, timed out, cancelled or answered with
the links), opening a drawer from the right with the whole run: the request, each orchestrator model call (model, time, tokens, cost,
prompt and reply), each clarifying question and the answer, each call to the Flowark API, each subagent (log, trace, health; "Judged in
code, no AI" or the model it used) with its tool reads, the exact CLI command of each attempt (never a secret), retries, timeouts and the
circuit breaker, and the totals. **Still nothing is stored**: the trail travels as the last `trace` event of the run's stream and lives in
the page until the next question. Text (prompts, replies, rows) is in the trail only at logging level `full`, PII-masked and capped.
Storing trails for later (history) is a later step: as OpenTelemetry traces with the GenAI semantic conventions, sent over OTLP to a trace
store (Tempo, Jaeger) or an LLM observability tool (Langfuse, Phoenix), with retention and access limits.

## AI agents in Flowark 1.0.0: which tools (decided 2026-12-04)

For **Flowark 1.0.0, the first version, AI Assist (the agents that read your tools) supports only three tools**:

| Tool | Read through | Status in 1.0.0 |
|---|---|---|
| Dynatrace | `dtctl` | supported |
| Datadog | `pup` | supported |
| Splunk | `splunkctl` | **supported as experimental**: `splunkctl` is not GA (Splunk labels it experimental, no support contract), so Flowark labels Splunk reads experimental and "not GA" (Settings -> Connectors badge and note, and an assumption in every answer that read Splunk) until `splunkctl` is GA |

**Everything else is links only in 1.0.0**: Grafana (Loki, Tempo, Prometheus), Elastic and Kibana, Jaeger, CloudWatch and every other tool and
profile that was tested with ShopFlark. Their direct links keep working and a product that uses them can still use Investigate by fields
(Manual search); the agents do not read them, so asking in plain words about such a product answers from links only ("not supported, use the
links", the rows are Not checked). Adding another tool later is a new adapter (CLI or MCP) with its own live test, not a setting.

A team that has Splunk as its logging tool and turns AI Assist on gets the Splunk reads with the experimental label. Splunk's own MCP
server (Splunkbase app 7931, described as beta) is the later, supported route once Flowark has an MCP transport; until `splunkctl` or that
server is GA the Splunk label stays.

## AI services beyond Anthropic (decided 2026-12-04)

The setup CLI `flowcli` asks which AI service to use, so the agent service (`apps/flowark-agent`) can talk to more than Anthropic. Only the
**model provider** is open. The observability vendors with AI agents stay Dynatrace, Datadog and Splunk (experimental); every other tool is links only
in 1.0.0 ("AI agents in Flowark 1.0.0"). Read-only toward tools is unchanged, and Flowark still stores no key or token, only references.

- **Selection.** `agent.llm.provider` is `anthropic` (default), `openai`, `google` or `gateway`. With `gateway`, `agent.llm.gateway.api-style` picks the client:
  `openai` or `anthropic`; `bedrock` is accepted by the schema but fails with "not supported yet". The old form still works: `route: gateway` with a
  `gateway.url` sends the provider's own client (or the one named by `api-style`) through that address; a route without a url goes direct, as before.
- **Clients** (`llm/`, LangChain, imported lazily, one pip extra each): OpenAI (`openai` extra; key, optional `agent.llm.openai.organization` and `.project`, sent as the
  `OpenAI-Organization` / `OpenAI-Project` headers), Google (`google` extra; the Gemini API with the key, or Vertex AI with `agent.llm.google.vertex: true`, `.project`, `.region`
  and `.credentials-file`, a service-account JSON path, else the platform's default credentials), and a company gateway in OpenAI or Anthropic style (`gateway.url`,
  `gateway.auth-header` and `gateway.auth-prefix` for the header that carries the key, `gateway.headers` for the rest). A key is optional for a gateway when its headers carry the credential.
  With a custom auth header the SDK still sends its own header with the key too; a gateway that rejects that needs its own proxy rule.
- **Header secrets.** Values of `gateway.headers` that start with `env:` or `file:` are resolved with `secrets.py` at call time, never cached, logged or written to the
  trace; provider error text has every resolved value replaced by `[redacted]`. A header that cannot be resolved fails the call with "gateway header X: secret reference
  env:NAME is not set", so the run ends in the usual fallback ("AI query failed, check directly") and the trail names the cause.
- **No guessed models or prices.** The Anthropic defaults (`claude-sonnet-5-5`, `claude-haiku-5-5` and their prices) apply only to the Anthropic clients (including an Anthropic-style
  gateway). For OpenAI, Google and an OpenAI-style gateway, `agent.models.orchestrator|log|trace|health` and `agent.pricing.<model>` must be set explicitly (a default
  is not enough); otherwise every call fails with the list of what is missing. A reported gateway cost still wins over the price list.
- **Config loading fix.** `application.yml` keys under `pricing` and `headers` are names, not settings, so they are no longer turned from kebab-case to snake_case (model ids such as `gpt-x-mini` kept their hyphens only in the environment before).
- **Image.** The Docker image stays on `--extra anthropic`: 1.0.0 is tested against Anthropic, and the other extras add heavy provider libraries. An installation that wants OpenAI or Google builds with
  `uv sync --extra openai` or `--extra google` (a build argument can be added when the first such installation exists). Without the extra the run fails with "install the openai extra".
- **Not verified live.** There are no keys here: the clients are tested with fakes, and the constructor arguments were checked against the installed `langchain-openai`,
  `langchain-google-genai` and `langchain-anthropic` only (no request was sent).

## Saved prompts: a native query behind a plain question (decided and built 2026-12-26)

A prompt made from a Dynatrace query stores the query behind a natural-language prompt. The stored query is what runs; AI never writes,
changes or rebuilds it (it only describes it), so "agents never write vendor queries" stays true. The query is visible and editable by
everyone who opens the product (no sign-in yet); hiding it from the form is for simplicity, not protection. People are shown no raw logs
or rows, only counts, time and a plain answer; the model gets at most 50 masked rows. **Dynatrace only first**, read through `dtctl` or
its MCP server. Design: `docs/design/saved-prompts-and-dynatrace-mcp.md`.

Known limits: Dynatrace MCP is tested only against a fake server; a value inside `in(...)` cannot become a blank; a count over logs
includes whatever the query does not exclude (for example health-check probes), so read the steps. Verified on a real tenant through
`dtctl`: log queries including a `lookup` join, the time window and the query error message.

## Post-MVP UI (designed in mocks, not built)

The decisions for the post-MVP screens (plain-word Investigate, Flow Pulse, Settings sections, sign-in and roles, audit log) are in
`docs/post-mvp-decisions.md`; the screens are in `docs/design/post-mvp-ui.md`. They cover the AI rules (opt-in, AI gateway, token
usage, PII masking, no whole logs sent), the read-only rule after the MVP (read and query calls only, a read-only credential per
tool), secrets (references into the organization's store, never stored) and access (SSO or username/password, groups to three roles,
a configuration-only audit log). Phase two (agent-driven Investigate: LangGraph agent service, MCP or CLI per tool behind read-only
adapters, AI steps and token usage written to the logs only, nothing stored; models, gateway, retries, prices and logging level are agent-service config with tested defaults, not UI) is designed in `docs/design/ai-agents.md`. The decision record that replaces "never call the
tools" for post-MVP work: Flowark makes read and query calls only, with a read-only credential per tool.
