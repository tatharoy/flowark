# CLAUDE.md — flowark-api-service

Spring Boot 3.5 / Java 21 REST API under `/api/v1/products/{productId}/...` and `/api/v1/organizations/{organizationId}/...`. Depends on `flowark-model` for all request/response types. Runs on H2 (default, tests), SQLite, PostgreSQL, MySQL (and MariaDB) and Oracle.

Organizations own environments and tools; each product belongs to one organization and uses some of its environments and tools (optionally overriding their attributes for itself). The product-scoped environment/tool endpoints and `EnvironmentService`/`ToolService` kept their shape and names so nothing outside them had to change; see "Organization scope" in `docs/decisions.md` for the full model and `OrganizationService`/`ProductScopeService`/`ToolCatalog` for the new pieces.

## TDD workflow

1. Pick a PRD requirement; write its scenarios as failing tests (names `shouldXxx`).
2. Implement the minimum to pass; refactor.
3. Levels: unit tests in `src/test` (`TabularReaderTest`, `TopologyLayouterTest`, `SupportTest`); integration tests in `src/integrationTest` extending `AbstractApiIT` (full context, MockMvc, each test rolls back): `FoundationIT`, `PlatformIT`, `SystemIT`, `WorkflowIT`, `InvestigationIT`, `ContextIT`, `ConfigurationIT`, `ConfigurationAtomicityIT`, `MigrationIT`, `SetupSettingsIT`, `HardeningIT`, `LinkingIT`, `AttributesIT`, `OrganizationIT`, `OrganizationPlatformIT`, `DefinitionIT`, `DefinitionAtomicityIT`, and `SqliteIT` (same flows on the `sqlite` profile). `AbstractApiIT.product(name)` creates a fresh organization for the product, so products created in different tests never share an environment or tool namespace; a test of sharing within one organization creates its products with an explicit `organizationId` instead.
4. Coverage gate: 80% lines on `service`, `importing` (currently about 95-100%). `./gradlew check` also runs Checkstyle and SpotBugs/Find Security Bugs.

## Layout (`com.flowark.api`)

- `config` — CORS, `SecurityHeadersFilter`, `OpenApiConfig` (API overview and quick start, tag descriptions, shared error responses, parameter descriptions) and `config/doc` (`@Errors`, `ApiExamples`)
- `catalog` — `EnvironmentCatalog` / `ToolCatalog` / `PlatformCatalog` ports and relational implementations; the only readers of those tables besides `EnvironmentService` / `ToolService` / `PlatformService` (`ArchitectureTest`). `EnvironmentCatalog`/`ToolCatalog` each have both a product-keyed side (the ones a product uses, with its attribute override) and an organization-keyed side (every one the organization owns)
- `definition` — the product definition document: `ProductDefinitionStore` port + relational adapter, `DefinitionExporter`, `DefinitionApplier`, `DefinitionSchemaValidator`
- `migration` and `db/migration/*` Java classes — the V4 (platforms), V9/V10 (organizations) and V12 (platform types by kind) data migrations, and the SQLite V13 rebuild (workflow entry type) (shared logic, one thin class per database folder)
- `domain/model`, `domain/repository` — JPA entities (JSON fields kept as TEXT and (de)serialised by `JsonSupport`), Spring Data repos
- `service` — all business logic; never touches HTTP
- links are built by `apps/flowark-linking` (`LinkBuilder`, `DialectRegistry`) with the YAML dialects of `apps/flowark-dialects`; `config/LinkingConfig` wires them (`FLOWARK_DIALECTS_DIR` adds extra dialect files). `ContextResolver` (layers, roles, deployment, tool coverage) feeds it; `InvestigationService` and `AttributesService` call it
- `importing` — `TabularReader` (CSV/XLSX/JSON/YAML into rows); each service validates rows, reports a summary, and commits in a separate call
- `support` — `JsonSupport`, `TextSanitizer`, `SecretCipher`
- `web` — thin controllers, `DtoMapper`, `GlobalExceptionHandler` (404/409/400/500 to model `ErrorResponse`)
- `export` — the data export (PR-18): `ExportService` writes the whole database as a SQL script for PostgreSQL, MySQL or
  Oracle (`SchemaReader` reads tables, columns, keys and `idx_` indexes from JDBC metadata, `SqlDialect` + one class per
  target writes them); `ExportController`: `GET /api/v1/export/status|preview|script`. See "Data export" in
  `docs/decisions.md` (v0.12) for the rules (never a secret, UTC times, Oracle newlines as `CHR(10)`, the baseline row).
- Flyway SQL in `src/main/resources/db/migration/{h2,sqlite,postgresql}/` (keep them in step). `mysql/` and `oracle/` hold one
  generated `V13__baseline.sql` each (`BaselineMigrationIT`); a new migration is added to every folder, and the baselines
  are regenerated with `./gradlew :apps:flowark-api-service:integrationTest --tests "*BaselineMigrationIT" -Dflowark.updateBaselines=true`

Implementation decisions that differ from or extend the architecture doc are in `docs/decisions.md`.

Profiles: `default` (H2 in-memory), `h2-file`, `sqlite`, `mysql` (also MariaDB, via `FLOWARK_DB_URL`), `oracle` (both with
`flowark.seed.enabled=false`, quoted lower-case identifiers) and `postgres` (Flyway migrations in `db/migration/postgresql/`,
`flowark.seed.enabled` defaults to `false`). `docker-compose.persistent.yml` at the repo root runs the `postgres`
profile with the demo data seeded once and the database persisted in a named volume, for ongoing local or shared
development; `docker-compose.yml`'s `postgres` profile is the same database with no demo data, for real use.

## Gotchas (learned the hard way)

- **Rollback is invisible inside `@Transactional` tests.** `AbstractApiIT` wraps each test in a transaction, so a service that marks the transaction rollback-only (dry run, failed apply) still shows its writes to the test. Tests that check atomicity or dry runs must not be transactional: see `ConfigurationAtomicityIT` (own cleanup in `@AfterEach`).
- **SQLite returns `Integer` for integer columns** from `ResultSet.getObject`; read ids with `getLong` + `wasNull` (the V4 migration had a `ClassCastException`). `MigrationIT` upgrades a V2 database with data on both H2 and SQLite, and (for V9) two products with a colliding environment name and a differing tool.
- **SQLite cannot drop a foreign-key column.** V10 rebuilds `environments`, `tools` and `tool_environments` (create-copy-drop-rename) instead of `ALTER TABLE ... DROP COLUMN`; see `SqliteOrganizationTablesRebuild` (`PRAGMA defer_foreign_keys`/`foreign_keys` toggled around its own non-transactional migration, then `PRAGMA foreign_key_check`).
- **Flyway 11 `JavaMigration` has no `isUndo`/`isBaselineMigration`.** The migration classes live in `db.migration.h2` / `db.migration.sqlite` (Flyway scans one package per location).
- **Find Security Bugs also flags tests:** hard-coded `"sa"`/empty passwords and SQL built by concatenation. Use constant SQL and `USER=sa` in the H2 URL.

- **Child collections are synced in place**, never `clear()` then re-add. Hibernate inserts before it deletes, so re-adding the same (tool, environment), (workflow, system) or connection key violates the unique constraint. See `ToolService.replaceEnvironments` and `WorkflowService.syncSystems`/`syncConnections`.
- **Do not rely on database `ON DELETE` cascades for behaviour.** Integration tests share one persistence context per test, so cascaded rows look stale. Unlink explicitly (or with `@Modifying(clearAutomatically = true, flushAutomatically = true)` queries); this also keeps H2 and SQLite identical.
- **Test database isolation:** all contexts using the default URL share the in-memory H2 `flowark`. `AbstractApiIT` sets `flowark.seed.enabled=false`; any test that needs seeded data must use its own database URL (see `SeedIT`).
- **Pageable needs `@ParameterObject`**, otherwise Swagger UI shows one required object and sends `sort=["name"]`, which the sort whitelist rejects. Sort fields are whitelisted in each controller through `Sorts.allow`.
- **OpenAPI parameter examples must match the schema type** (array parameters need an array example, integers a number). Otherwise Swagger UI logs `Could not parse parameter value string as JSON Object or JSON Array` and "Execute" spins forever without sending a request. `OpenApiConfig.typedExample` handles it and `OpenApiDocsIT` checks it; after changing parameter docs, click Execute in Swagger UI once.
- **Spring Data derived queries with underscores** (`existsByEnvironments_Id`) break Checkstyle's `MethodName`; write a `@Query` instead.
- **Find Security Bugs fails the build on** string-concatenated SQL (even in tests: use literal SQL) and on passing `null` to Spring methods (package `@NonNullApi`).
- **Jackson tests:** `IntNode(1)` is not equal to `LongNode(1)`; compare a round trip through JSON text, not `valueToTree`.
- **Instants in links** are truncated to seconds so deep links stay readable.
- JSON columns are plain TEXT handled by `JsonSupport`; keep `db/migration/h2` and `db/migration/sqlite` in step.

## Logging

- `RequestLoggingFilter` writes one line per `/api/**` call to the `flowark.api.request` logger: INFO for success, WARN for 4xx, ERROR
  for 5xx or an exception that escaped. Never the query string or body (identifiers, addresses and secrets). Control characters are
  stripped from the path (log forging).
- Each call gets a request id: `X-Request-Id` response header (exposed to the browser through CORS) and `[%X{requestId}]` in the log
  pattern, so an error seen in the UI can be found in the log.
- `GlobalExceptionHandler`: unexpected errors (and `DataIntegrityViolationException`) are ERROR with the exception object (full
  stack trace) and a generic body; rejected requests (400/404/409/...) are one WARN line `<operationId> rejected (<status>): <reason>`
  with **no** exception object. The operation comes from the controller method's `@Operation(operationId)`.
  Tests: `RequestLoggingIT`, `ApiLoggingIT`, `GlobalExceptionHandlerTest`.
- Controllers (`@Slf4j`, enforced by `ArchitectureTest`): every endpoint logs an INFO line when called (`create workflow {} for product {}`);
  writes log an INFO line on success (`workflow {} (id {}) created for product {}`); reads log the result (counts) at DEBUG.
- Services log at DEBUG where it helps diagnosis (layer/tool chosen, rows read, sync diffs, plans, export tables).
- Never log bodies, query strings, investigation identifiers, attribute values, URLs or secrets. Free text from a request goes through
  `LogText.safe` (one line, 200 characters). Switch the debug lines on with `LOGGING_LEVEL_COM_FLOWARK_API=DEBUG`.

## Business rules

- Workflow needs an entry point and at least one system; an entry point has a type (default http) and a method only when it is http (400 otherwise); connections reference workflow systems only; removing a system drops its connections.
- Missing correlation mapping is a non-blocking warning.
- A system in any workflow cannot be deleted (409, message lists workflow names). Deleting a workflow never touches systems.
- Workflow import: array only; systems not in inventory are flagged and the workflow rejected, unless the request sets `createMissingSystems` (then they are created as type `application` with `metadata.needsReview=true` on `platformId` or on a platform named Unspecified); partial selection works.
- A tool has an optional default `baseUrl`; per-environment URLs override it. The setup wizard sets the default address and category of its tools but never rewrites per-environment URLs. `SystemDto.workflows` lists the workflows a system is in.
- Platforms also belong to an organization: shared (products choose them, `product_platforms`) or private to one product (`owner_product_id`); names unique per organization. `ItemDefinitionService` + `DefinitionApplier.applyItems` read, validate and apply platforms, systems and workflows as JSON (`DefinitionController`); see "Organization platforms and JSON definitions" in `docs/decisions.md`. Tests of dry runs and refused applies must not be `@Transactional` (`DefinitionAtomicityIT`).
- Environments and tools belong to an organization, not a product; a product's own attribute entries for one it uses are an override stored on the `product_environments`/`product_tools` link row, applied by `ContextResolver` right after the organization's entries in the same layer. Creating one under a product path creates it in (or links it to) the product's organization; deleting under a product path only stops using it (`EnvironmentService.stopUsing`/`ToolService.stopUsing`), refused while something of the product still references it. The organization-scoped paths (`/organizations/{id}/environments`/`tools`) do the real delete, refused while any product uses it.
- A system runs on one platform and is available in the platform's environments (none listed = all). Attribute entries, dashboards and metadata are stored with ids (names are resolved on write by `AttributeSupport`).
- Link building is `ContextResolver` (layers, specificity, regions, deployment, exclusions) + `LinkBuilder` and the vendor dialect (`{{query}}`, `{{filters}}`, `{{attr.x}}`, `{{role.x}}`); external systems are not searched unless a tool is named; the product default tool covers systems that name none.
- Configuration API: `PUT /configuration` applies a document in one transaction (`merge` or `sync`+`prune`, `dryRun`); the plan is the diff of the exported document before and after. `validate` and dry runs roll back.
- Investigation: environment mandatory, at least one of identifier/workflow/system; mode A/B/C derived; Login URL is the tool's base URL for the selected environment; unlinkable systems go to `missingLinks`; results under 2 s.

## Test scenario catalog (from PRD v2)

Guide for new tests; the implemented equivalents live in the `*IT` classes above.

- **PR-04 create system**: shouldCreateSystemWithAllFields, shouldRejectMissingRequiredFields, shouldRejectDuplicateSystemName, shouldAppearInWorkflowSystemPicker
- **PR-05 import systems**: shouldImportValidRows, shouldReportInvalidRowsWithMessages, shouldReportDuplicates, shouldHonourSkipOrUpdatePolicy, shouldNotCorruptExistingSystems, shouldAcceptCsvJsonXlsx
- **PR-06 search/filter**: shouldMatchPartialCaseInsensitiveName, shouldCombineTypeAndEnvironmentFilters, shouldReturnAllWhenFiltersCleared
- **PR-07 edit/delete**: shouldUpdateSystemAndReflectInWorkflows, shouldBlockDeleteWhenInWorkflowNamingWorkflows, shouldDeleteUnlinkedSystem
- **PR-08 create workflow**: shouldCreateWorkflowWithEntryPointAndConnections, shouldRejectWorkflowWithoutSystemsOrEntryPoint, shouldRejectConnectionToSystemOutsideWorkflow, shouldWarnOnMissingCorrelationMappingWithoutBlocking, shouldDropConnectionsWhenSystemRemoved, shouldListFavoritesSeparately
- **PR-09 import workflows**: shouldRejectInvalidJson, shouldRejectNonArrayJson, shouldSummariseEachWorkflow, shouldFlagMissingSystemsWithoutCreatingThem, shouldImportSelectedSubset
- **PR-10 AI prompt**: shouldReturnPromptRequestingJsonArray, shouldDescribeEnrichedConnectionSchema
- **PR-11 topology**: shouldIncludeEveryNodeAndEdge, shouldMarkEntryPoint, shouldFlagEdgesWithoutCorrelation
- **PR-12 edit/delete workflow**: shouldUpdateWorkflowKeepingConnections, shouldDeleteWorkflowLeavingSystems
- **PR-13/14 dashboards** (embedded now): `SystemIT`, `InvestigationIT` (shouldReturnWorkflowHealthTableForModeC...) and `ConfigurationIT`
- **Definition model**: `PlatformIT`, `ContextIT` (layers, regions, exclusions), `ConfigurationIT`/`ConfigurationAtomicityIT` (export, round trip, plan, prune), `MigrationIT`
- **PR-01 mode A**: shouldReturnLinkPerSystemInScope, shouldPrefillIdentifierTimeRangeEnvironment, shouldIncludeLoginUrl, shouldListTaggedDashboardLinks, shouldReportSystemsWithoutTool
- **PR-02 mode B**: shouldReturnSingleAggregatedLink, shouldFailWhenNoToolConfigured
- **PR-03 mode C**: shouldListEverySystemInWorkflow, shouldMarkSystemsWithoutDashboardLink, shouldUseSelectedEnvironmentLinks, shouldNotListSystemsOutsideWorkflow
- **Investigation input**: shouldRejectWhenNoIdentifierWorkflowOrSystem, shouldRejectMissingEnvironment
- **PR-15 wizard**: shouldValidateEachStep, shouldPersistProgress, shouldAllowBackAndRerun, shouldProduceUsableConfiguration
- **PR-16 settings**: shouldGroupSettingsIntoThreeTiers, shouldValidateUrlsAndKeys, shouldNotBreakExistingWorkflows
- **Linking engine units** (`apps/flowark-linking`, `apps/flowark-dialects`): `LinkBuilderTest`, `UrlEncodingAndDialectTest`, `HostingTest`, and each dialect file's `v<major>.examples.yaml` golden examples
- **Organizations**: `OrganizationIT` (CRUD, two products sharing one environment/tool, an attribute override, delete guards, cross-organization isolation, implicit/required `organizationId` on create)

## Commands

```bash
./gradlew :apps:flowark-api-service:check
./gradlew :apps:flowark-api-service:test --tests "com.flowark.api.service.SystemServiceTest"
./gradlew :apps:flowark-api-service:integrationTest
./gradlew :apps:flowark-api-service:bootRun --args="--spring.profiles.active=sqlite"
```

## Agent-driven Investigate (phase two, M1)

Design: `docs/design/ai-agents.md`; contracts: `docs/schema/agents` (Java records in `flowark-model` package `agent`).

- `POST /products/{id}/ask` (`AskController`/`AskService`): kill switch per environment, monthly cap and "agent not configured" answer with a `fallback` event (and the MVP links in `data.result` when the question names an identifier, workflow or system). Otherwise it signs a run token (`RunTokenService`, HMAC, 10 min), starts the run through `AgentClient` (`HttpAgentClient`, SSE) and relays each event after `EventValidator` checked it against `events.schema.json`; invalid events are dropped and logged. Agent failure before any result gives `fallback`; after results an `error` event. Nothing about a run is stored.
- **Search anywhere**: `get_queries` with `identifierRole: any` sets `InvestigationRequest.searchAnywhere`, and the linking engine builds ONE log query that matches the identifier in its field or as free text (see `docs/design/linking-engine.md`); `AgentToolsParityIT` checks `get_queries` against `/investigations` (with `searchAnywhere`) for modes A, B, a system, errors only, a region, an external system and a multi-kind tool.
- `/api/v1/internal/agent-tools/*` (`AgentToolsController`/`AgentToolsService`): the Flowark tools, bearer run token, built on `InvestigationService`, `WorkflowService`, `SystemService`, `AttributesService`. Connectors come from `flowark.agent.connectors` (`AgentProperties`) in M1; they move to organization settings in M4.
- `/organizations/{id}/ai-model` (`AiModelSettingsService`): kill switch per environment, limits (time, reads), monthly cap and one running total per month (`ai_spend_months`, column `period`). Models, turns, tokens, retries, prices and the logging level are agent-service config.
- **Identifier kind and free text (M2e)**: `get_queries` takes an optional `identifierRole` (`correlation_id` | `object_id`; absent keeps Flowark's default) and passes it to `InvestigationService`, exactly as the fields form's `identifierRole` does, so both give the same queries and links (`AgentToolsParityIT` compares them for both kinds, every mode, errors only and regions). An **object id** with no mapped object-id field (and no standard field in the dialect) is searched as free text in the log message (`freeText` in the dialect's `log_search`: Dynatrace `contains(content, ...)`, Splunk and Elastic a plain quoted term, CloudWatch `@message like ...`) and the link warns `identifier searched as free text`; a correlation id keeps its field. `Answer` gained `verdict`, `AnswerScope` `identifierRole`, `Status` `not_applicable` (all additive, in the model).
- **Several clarifying questions (M2h)**: `Clarification` carries `index`, `max` (4) and `allowText`; `ClarificationAnswer` carries an optional `text` (max 300). The relay passes every `clarify` event of a run and a clarify is NOT a result for the fallback (an agent failure after only clarifies still gives the links fallback). `POST .../ask/{runId}/clarification` strips HTML from `text` (`TextSanitizer`), never logs it (only its length), defaults `optionId` to `other` when only text is sent, and answers 400 when there is neither a non-blank optionId nor text. Tests: `AskIT` (`shouldRelayTwoClarifyingQuestionsOfOneRunInOrder`, `shouldForwardEveryAnswerOfARunWithTheOptionIdOrTheText`, ...), `HttpAgentClientServerTest`.
- Tests: `AskIT`, `AgentToolsIT`, `AiModelSettingsIT` (a `FakeAgentConfig` replaces the agent client and runs the question inline in the test transaction through `AskExecutor`), `RunTokenServiceTest`, `HttpAgentClientTest`.
- Migration V14 is in h2, sqlite and postgresql; the MySQL and Oracle baselines were regenerated to include the tables.
- **Connectors (M2c)**: `/organizations/{id}/connectors` (`ConnectorController`/`ConnectorService`, table `ai_connectors`, migration V15 in h2,
  sqlite and postgresql; baselines regenerated). `GET` lists one `ConnectorDto` per tool of the organization (`configured:false` and no
  capabilities for a tool without one), `PUT /{toolId}` saves a `ConnectorRequest` (transport cli|mcp, capabilities from the six read
  operations, `mcpUrl` required for mcp, `secretRef` a REFERENCE: `env|file|vault|aws-sm|azure-kv|gcp-sm|cyberark:...`; a value that looks like a
  token or key, `dt0s16.`/`dt0c01.`/`sk-`/`xox`/`ghp_`/`AKIA` or over 300 characters, is refused with 400 "never the secret" and never echoed),
  `DELETE /{toolId}` (204), `POST /{toolId}/test` = the "Test read" through the agent service (`AgentClient.testConnector`,
  `POST {agent}/v1/connectors/test`); the result is `ok/message/durationMs`, shown once, never stored, and a failure or an agent service
  that is not set up is a 200 with `ok:false`.
- `ConnectorResolver` gives a run its connectors: the saved ones of the tools the product uses (vendor from the tool), then the
  `flowark.agent.connectors` properties only for tool names without a saved connector. `AgentToolsService` fills `DashboardRef.ref` from the
  dashboard URL and the tool's vendor (`support/DashboardReferences`: Dynatrace id, Grafana uid, Datadog id, Splunk name).
- Tests (M2c): `ConnectorIT`, `ConnectorNotConfiguredIT`, `ConnectorResolverIT`, `AskOverHttpIT` (the real `HttpAgentClient` against
  `StubAgentServer`, a JDK `HttpServer` in `src/test`, with the stream cut mid-event, a 500, the spend total and the links fallback),
  `HttpAgentClientServerTest` (stream, 500, nothing listening, cancel, clarification, test read), `DashboardReferencesTest`.

### Ask and the fields form show the same data (M2d)

- **No identifier (M2g)**: a question about a system or a workflow sends no identifier, so `get_queries` returns the scope filters only (with `errorsOnly`, the tool's error level), and every dialect now builds a valid query for it (`emptyQuery` in the dialect, `NoIdentifierQueriesTest`): Dynatrace v2 is `fetch logs | filter ...` or just `fetch logs`, CloudWatch starts `fields @timestamp, @message`, Splunk `search *`. `AgentToolsParityIT` compares it with `/investigations` for one system, a workflow, errors only, a region and an external system. `get_workflow` connections carry `successCodes` (the response's plus the log hints' status codes) and `successIndicators` (`field=value` and the plain value), which the agent uses to confirm an OK row.

- `AgentToolsParityIT` calls `POST /investigations` (the fields form) and `POST /internal/agent-tools/get_queries` with the same parameters and
  asserts they agree: mode, environment, window, the log-search (systemId, tool, query, url) tuples in order, the order of systems, the missing
  list, the dashboards (name, tool, url), the workflow-wide queries and the aggregated search; for identifier + workflow, identifier + one system,
  identifier only, workflow only, errors only, a multi-region environment with and without a region, an external system, and a tool with several
  link kinds (the agent gets only the log-search queries, the fields form keeps service, trace and problems links). `get_workflow` is compared with
  `GET /workflows/{id}` and `list_scope` with the systems and workflows lists.
- Found by it: `AggregatedLink` (identifier only) had no `query`, so the agent received the filters text; it now carries `query` (additive) and
  `get_queries.aggregated.query` is that text. Not a divergence but worth knowing: without an identifier (mode C) the fields form also builds
  log-search links, and their queries have no identifier filter (for example `fetch logs | filter`), so an agent should not run them as searches.
- `Answer.scope` (identifier, workflowId, systemId, environmentId, window) is an optional field of the answer, so the UI can show the links of the
  same scope.

## Prompt library

`PromptController` (`/products/{id}/prompts`, plus `/convert` and `/test`), table `prompts` (V16). `PromptService` merges the defaults
(`resources/prompts/default-prompts.json`, a row only after a change, version 0 until then) with saved ones; `PromptRunService` and
`DynatraceLogs` fill the blanks with service names (escaped, `QueryBlanks`) and call the agent; `ask` takes `promptKey`/`promptValues` and
sends `savedQuery`. Tokens are refused (`TokenScan`). Not transactional while the agent reads. Dynatrace only. Spec:
`docs/design/saved-prompts-contracts.md`; tests `PromptIT`, `PromptRunIT`, `QueryBlanksTest`, `TokenScanTest`.

## Onboarding prompts

`OnboardingController` serves `onboarding/dist` (copied onto the classpath as `onboarding/` by `processResources`):
`GET /api/v1/onboarding/prompts`, `/{name}/copilot`, `/{name}/claude` (a zip built in memory). Run `python onboarding/build.py`
after changing the prompt rules, before building the API. `OnboardingIT` unzips the skill and checks its files.

## Data export checks

`ExportIT` and `SqlDialectTest` run on H2. The real databases are checked by `scripts/export-verify/verify.sh` (needs Docker; it
loads each script with `psql`, `mysql`, `mariadb` and `sqlplus` and compares the result through Flowark's own API). Run it after
changing anything in `com.flowark.api.export` or adding a migration.
- **Agent trail**: the `trace` event is relayed like the others (validated against `events.schema.json`). When the API answers with the links
  itself (Links-Only, AI off, not set up, spend cap, agent service down before any result) it sends a small trail after the `fallback` event
  (`AskService.trail`: the request and "No agent ran: <reason>"), so every run has one. Tests in `AskIT` (the helpers keep trails apart).

- **Check attributes** (`AttributeCheckService`, `POST /products/{id}/systems/{systemId}/attributes/check`): runs the scope-only `LOG_SEARCH` query of `AttributesService.systemView` through `ConnectorService.search` (the test read with a `query` and a window) for each log tool covering the system. Statuses `found`, `none`, `failed`, `not_checked` (Links-Only product, agent service not set up, reading off for the environment, no connection, vendor outside `READABLE_VENDORS`). No model call, no spend, nothing stored, counts only. A new product starts `ai_assisted`, and `SetupService` never writes the mode (Finish keeps it). Tests `AttributeCheckIT`, `SetupSettingsIT`.
- **Attributes assistant** (`AttributeAssistService`, `POST /products/{id}/attributes/assist`): not transactional; gates like Ask (Links-Only, not configured, AI off for the environment, spend cap) answer `status: unavailable`; sends the sample, the product's environments, tools, platforms, systems (stored fields as `name=value@env`), the rule detector's reading and the history to `AgentClient.assistAttributes` (`POST {agent}/v1/attributes/assist`, 90 s); drops changes on objects that are not the product's, fills the product's own id, adds the turn's cost to the month's spend. Nothing is saved. Tests `AttributeAssistIT`, `AttributeDetectorTest`.
