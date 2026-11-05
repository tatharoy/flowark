# CLAUDE.md — flowark-api-service

Spring Boot 3.5 / Java 21 REST API under `/api/v1/products/{productId}/...`. Depends on `flowark-model` for all request/response types. Runs on H2 (default, tests) and SQLite.

## TDD workflow

1. Pick a PRD requirement; write its scenarios as failing tests (names `shouldXxx`).
2. Implement the minimum to pass; refactor.
3. Levels: unit tests in `src/test` (`LinkRendererTest`, `DeepLinkEngineTest`, `TabularReaderTest`, `TopologyLayouterTest`, `SupportTest`); integration tests in `src/integrationTest` extending `AbstractApiIT` (full context, MockMvc, each test rolls back): `FoundationIT`, `SystemIT`, `WorkflowIT`, `DashboardLinkIT`, `InvestigationIT`, `SetupSettingsIT`, `HardeningIT`, and `SqliteIT` (same flows on the `sqlite` profile).
4. Coverage gate: 80% lines on `service`, `deeplink`, `importing` (currently about 95-100%). `./gradlew check` also runs Checkstyle and SpotBugs/Find Security Bugs.

## Layout (`com.flowark.api`)

- `config` — CORS, `SecurityHeadersFilter`, `OpenApiConfig` (API overview and quick start, tag descriptions, shared error responses, parameter descriptions) and `config/doc` (`@Errors`, `ApiExamples`)
- `domain/model`, `domain/repository` — JPA entities (JSON fields kept as TEXT and (de)serialised by `JsonSupport`), Spring Data repos
- `service` — all business logic; never touches HTTP
- `deeplink` — `DeepLinkEngine`, `LinkRenderer` (`{{var}}`, URL-encoded, unresolved vars flagged), `adapter/VendorAdapters` (one bean per `ToolVendor`)
- `importing` — `TabularReader` (CSV/XLSX/JSON/YAML into rows); each service validates rows, reports a summary, and commits in a separate call
- `support` — `JsonSupport`, `TextSanitizer`, `SecretCipher`
- `web` — thin controllers, `DtoMapper`, `GlobalExceptionHandler` (404/409/400/500 to model `ErrorResponse`)
- Flyway SQL in `src/main/resources/db/migration/{h2,sqlite}/` (keep the two in step)

Implementation decisions that differ from or extend the architecture doc are in `docs/decisions.md`.

Profiles: `default` (H2 in-memory), `h2-file`, `sqlite`.

## Gotchas (learned the hard way)

- **Child collections are synced in place**, never `clear()` then re-add. Hibernate inserts before it deletes, so re-adding the same (tool, environment), (workflow, system) or connection key violates the unique constraint. See `ToolService.replaceEnvironments` and `WorkflowService.syncSystems`/`syncConnections`.
- **Do not rely on database `ON DELETE` cascades for behaviour.** Integration tests share one persistence context per test, so cascaded rows look stale. Unlink explicitly with `@Modifying(clearAutomatically = true, flushAutomatically = true)` queries (`DashboardLinkRepository.untagWorkflow`, `deleteBySystemId`); this also keeps H2 and SQLite identical.
- **Test database isolation:** all contexts using the default URL share the in-memory H2 `flowark`. `AbstractApiIT` sets `flowark.seed.enabled=false`; any test that needs seeded data must use its own database URL (see `SeedIT`).
- **Pageable needs `@ParameterObject`**, otherwise Swagger UI shows one required object and sends `sort=["name"]`, which the sort whitelist rejects. Sort fields are whitelisted in each controller through `Sorts.allow`.
- **OpenAPI parameter examples must match the schema type** (array parameters need an array example, integers a number). Otherwise Swagger UI logs `Could not parse parameter value string as JSON Object or JSON Array` and "Execute" spins forever without sending a request. `OpenApiConfig.typedExample` handles it and `OpenApiDocsIT` checks it; after changing parameter docs, click Execute in Swagger UI once.
- **Spring Data derived queries with underscores** (`existsByEnvironments_Id`) break Checkstyle's `MethodName`; write a `@Query` instead.
- **Find Security Bugs fails the build on** string-concatenated SQL (even in tests: use literal SQL) and on passing `null` to Spring methods (package `@NonNullApi`).
- **Jackson tests:** `IntNode(1)` is not equal to `LongNode(1)`; compare a round trip through JSON text, not `valueToTree`.
- **Instants in links** are truncated to seconds so deep links stay readable.
- JSON columns are plain TEXT handled by `JsonSupport`; keep `db/migration/h2` and `db/migration/sqlite` in step.

## Business rules

- Workflow needs an entry point and at least one system; connections reference workflow systems only; removing a system drops its connections.
- Missing correlation mapping is a non-blocking warning.
- A system in any workflow cannot be deleted (409, message lists workflow names). Deleting a workflow never touches systems.
- Workflow import: array only; systems not in inventory are flagged, never auto-created; partial selection works.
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
- **PR-13 dashboard links**: shouldCreateLinkWithSystemAndEnvironment, shouldRejectInvalidUrl, shouldTagLinkToWorkflow, shouldEditAndRemoveLink
- **PR-14 import links**: shouldImportYamlJsonCsvXlsx, shouldReportErrorsAndDuplicates, shouldAssociateCorrectSystem
- **PR-01 mode A**: shouldReturnLinkPerSystemInScope, shouldPrefillIdentifierTimeRangeEnvironment, shouldIncludeLoginUrl, shouldListTaggedDashboardLinks, shouldReportSystemsWithoutTool
- **PR-02 mode B**: shouldReturnSingleAggregatedLink, shouldFailWhenNoToolConfigured
- **PR-03 mode C**: shouldListEverySystemInWorkflow, shouldMarkSystemsWithoutDashboardLink, shouldUseSelectedEnvironmentLinks, shouldNotListSystemsOutsideWorkflow
- **Investigation input**: shouldRejectWhenNoIdentifierWorkflowOrSystem, shouldRejectMissingEnvironment
- **PR-15 wizard**: shouldValidateEachStep, shouldPersistProgress, shouldAllowBackAndRerun, shouldProduceUsableConfiguration
- **PR-16 settings**: shouldGroupSettingsIntoThreeTiers, shouldValidateUrlsAndKeys, shouldNotBreakExistingWorkflows
- **Deeplink units**: shouldRenderSplunkSearchUrl, shouldRenderDatadogLogUrl, shouldRenderKibanaDiscoverUrl, shouldUrlEncodeVariableValues, shouldFlagUnresolvedVariables, shouldApplyVariablePrecedence

## Commands

```bash
./gradlew :apps:flowark-api-service:check
./gradlew :apps:flowark-api-service:test --tests "com.flowark.api.service.SystemServiceTest"
./gradlew :apps:flowark-api-service:integrationTest
./gradlew :apps:flowark-api-service:bootRun --args="--spring.profiles.active=sqlite"
```
