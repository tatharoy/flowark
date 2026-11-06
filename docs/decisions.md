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
| Tool fields | `vendor` selects the adapter; optional `searchUrlTemplate` (must start with `{{base_url}}` or http(s)) overrides it; `variables` supply extra tokens (e.g. `datasource`, `region`). Tools carry no identifier field or log index: those are optional per system (`identifierField` defaults to `correlationId`, `logIndex` to all indexes). The `log_schema_fields` table is not created. |
| Product and environment lists | Products are not paged (a plain list ordered by name). Environments have no `sortOrder`; they are listed in creation order, so create dev, staging, production in that order. Both changes are in migration V2, which also drops the tool default columns. |
| Wizard step 4 | Step 4 (log schema) collects nothing now that identifier fields live on systems. It stays in the sequence so the five-step flow and saved progress keep working; a UI can show it as an info step or drop it. |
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
| Gradle DSL | Groovy (`build.gradle`, `settings.gradle`), not Kotlin DSL, so the build works where Kotlin DSL is not approved. The Kotlin snippet in the architecture doc (section 6.6) is illustrative only. |

## Product definition model (v0.2)

A product is described by one **product definition document** (`flowark/v1`, JSON, schema in
`docs/schema/product-definition-v1.schema.json`, served at `GET /api/v1/schemas/product-definition`). The individual
CRUD APIs stay; the document is the canonical shape both are views of.

| Topic | Decision |
|---|---|
| Relations | Product 1-* Environment, Tool, Platform, System, Workflow. A system runs on exactly one platform (`platformId`, required); a platform exists in a list of environments (empty = all). Systems are never linked to environments directly. |
| Platform | `deploymentModel` cloud / saas / on-prem / other; `provider` (azure, aws, gcp, other) only for cloud; `type` (aks, eks, gke, lambda, function, ecs, linux, weblogic, tomcat, kafka, other); `locations[]` of `{name, label?, default}` with at most one default; own `attributes`, `dashboards`, `metadata`. |
| System | `type` is a coarse lowercase category (`application`, `database`, `messaging`, ... open vocabulary, required). Owner, language, framework, version, repository, icon, `identifierField`, `logIndex`, `boundary`, `externalInfo` and the like are free-form `metadata`. Older fine-grained types (microservice, message_broker...) are mapped to a category on import and migration and kept in `metadata.kind`. |
| Attributes | `attributes[]` entries `{type?, toolId\|tool?, fields[]}`; a field is `{environmentId\|environment?, region?, name, value}`. An entry needs a field or a tool; an entry with only a tool binds the tool. Stored by id (names are resolved on write). Allowed on product, environment, tool, platform, system and workflow. |
| Dashboards | Static dashboards are embedded (`dashboards[]` on product, platform, system and workflow), optionally scoped by tool, environment, region and tagged to a workflow. The dashboard-links API and table are gone. |
| Tool | `category` logging / apm / metrics / tracing / other; `vendor` is an open lowercase key (built-in link templates for splunk, datadog, elk, dynatrace, grafana, cloudwatch; anything else needs `searchUrlTemplate`). Product `defaultToolId` replaces `primaryToolId`. |
| Resolution | Available when the platform exists in the environment. Covering tools = tools named in the system's and its platform's attributes, else the product default tool (never for `boundary: external` systems). Layers environment < platform < product < system < workflow; a later layer overrides by field name. Inside a layer: tool-bound > type-only > untyped, then environment+region > environment > unscoped. Equal-specificity conflicts are warnings. |
| Regions | Only for `multiRegion` environments. The request's `region` (must be a platform location) or the platform's default location; none means only region-less fields plus a warning. A platform without locations is not regional. A region on a single-region environment is ignored with a warning. |
| Links | `{{filters}}` and `{{attr.<field>}}` template tokens; each vendor adapter renders clauses in its syntax (Grafana and CloudWatch templates take no filters). Results carry `context` (every field with its layer and whether it entered the query) and `filters`. Fields can be left out per run with `excludeFields`. `GET .../investigations/context` previews this. |
| Configuration API | `GET /configuration` exports, `POST /configuration/validate` and `PUT /configuration` (`mode=merge\|sync`, `prune`, `dryRun`) apply atomically through the normal services. Items match by `id`, else name; references use ids or names; errors have JSON pointers and "did you mean" hints. `sync` deletes what the document omits and needs `prune=true`; in-use items fail the whole request. JSON only, with comments and trailing commas tolerated. |
| Storage | The document is storage neutral: `ProductDefinitionStore` is the port, `RelationalProductDefinitionStore` the only adapter. A document database would store one JSON per product. |
| Enterprise scope | Environments and platforms will move to an enterprise shared by many products. Services read them through `EnvironmentCatalog` / `PlatformCatalog` (an architecture test enforces it), the product layer holds product-specific values, everything is referenced by id or name, and schema definitions are standalone. |
| Migration | V3 adds the columns and `platforms`; the Java migration V4 builds platforms from the old platform text and environment sets, turns `tool_id` into a system attribute entry, moves the old fields into metadata and `dashboard_links` into system dashboards. Replaced columns stay unused because SQLite cannot drop foreign-key columns. |
| Wizard | Completing the wizard exports the current definition, merges the wizard's name, mode and tools into it and applies it with mode merge. |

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
| PRD PR-15 step 4 and the architecture's `log_schema_fields` define identifiers per tool / product | The identifier field and log index are per system (optional, default `correlationId` and all indexes). Tools and the product carry no defaults and `log_schema_fields` is not created; wizard step 4 collects nothing. |
| Architecture §5.2 returns a page of products and §4.1 gives environments a `sort_order` | Products are a plain list ordered by name; environments have no sort order and are listed in creation order. |
| Wizard must save intermediate progress | `products.setup_state` (JSON) and `setup_completed` |
| PRD PR-13/PR-14 (dashboard links registry and import) and §5.6 | Replaced by embedded `dashboards[]` on systems, platforms, workflows and the product; bulk setup goes through the configuration API |
| PRD PR-04/PR-05 environments per system | A system's environments come from its platform; the systems import takes a `platform` column instead of `environments` |
