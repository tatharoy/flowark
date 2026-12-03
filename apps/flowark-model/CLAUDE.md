# CLAUDE.md — flowark-model

Contracts-only Java 21 library. Produces `flowark-model.jar` (group `com.flowark`), consumed by `flowark-api-service`, other Java clients, and mirrored as TypeScript types in `flowark-web`. Not runnable.

## Rules

- Java records only. No logic, no Spring, JPA or Lombok. Allowed runtime deps: `jackson-annotations`, `jakarta.validation-api`, `swagger-annotations-jakarta` (annotations only; keep its version equal to the one springdoc brings).
- Every record needs a class-level `@Schema(description = ...)` and every component `@Schema(description = ..., example = ...)` (objects and enums may omit the example). The API's `OpenApiDocsIT` fails when one is missing. Say what the field means, its constraints and who sets it, not just its name.
- JSON is camelCase (Jackson default); no naming strategy.
- Changes are additive. Never rename or remove a field once published (the v0.2 product definition redesign was the one deliberate exception).
- Every DTO needs a golden JSON fixture in `src/test/resources/contracts/` and a round-trip test. Every request record needs validation tests.
- Validators here are structural only (blank, size, URL shape, "at least one of identifier/workflowId/systemId"). Cross-entity checks (system exists, name unique) live in the API.

## Package `com.flowark.model`

- `enums`: Boundary, Protocol, ConnectionMode, HttpMethod, ToolCategory (incl. `other`), InvestigationMode, InvestigationResultMode (A/B/C), DeploymentModel, CloudProvider, PlatformType, EntryType (how a workflow starts), ConfigurationMode, ChangeAction, DefinitionKind, DuplicatePolicy, ThemeMode
- `common`: PageResponse, ErrorResponse + FieldErrorDetail, ImportValidationSummary
- `organization` (OrganizationDto/Request, ScopeItemDto/Request, ProductScopeDto — environments and tools belong to an organization, a product uses some of them and may override their attributes for itself), `product` (carries `organizationId` and the chosen `environmentIds`/`toolIds`), `environment`, `tool`, `platform` (Location), `system`, `workflow` (EntryPoint, ConnectionDto, RequestSpec, ResponseSpec, CorrelationMapping, LogHints), `topology` (layout only), `context` (AttributeEntry, AttributeField, Dashboard, ContextField, ContextPreview), `configuration` (ConfigurationPlan, ConfigurationChange, ConfigurationIssue), `investigation`, `setup`, `settings`
- `validation`: custom constraints (`@AtLeastOneOf`, `@ValidHttpUrl`)

## Agent contracts

`docs/schema/agents/*.schema.json` (packaged into the jar under `schema/agents`) and the fixtures in `docs/schema/agents/examples` (test resources under `agents/examples`) define the messages of the agent-driven Investigate. `com.flowark.model.agent` holds the records (`AgentCommon`, `AgentMessages`, `FlowarkTools`, `PulseMessages`, `AgentEnums`, `AskRequest`); `AgentContractTest` validates every fixture and round-trips the valid ones (including `ConnectorTestRequest`/`ConnectorTestResult`, the probe read of Settings → Connectors). The API-facing DTOs of Settings → Connectors are `settings/ConnectorDto`, `ConnectorRequest` and `ConnectorTestResult` (`ConnectorModelTest`: golden fixtures `connector-*.json`, validation); `IdentifierRole` has `any` (searched in its field or as free text) and `AnswerScope` carries `correlationId`; `InvestigationRequest.searchAnywhere` is the additive switch behind it. `ConnectorTestResult` there is {ok, message, durationMs}, not the agent contract record of the same name in `AgentMessages`. The Python side generates its models from the same schemas. `Answer` has an optional `scope` (`AnswerScope`: identifier, workflowId, systemId, environmentId, window) and `AggregatedLink` an optional `query`. Additive changes only. M2e additions: `Status.NOT_APPLICABLE`, `IdentifierRole`, `Verdict`, optional `identifierRole` on `GetQueriesRequest` and `AnswerScope`, optional `verdict` on `Answer`. M2h additions: `Clarification.index/max/allowText` (several questions per run, at most four) and `ClarificationAnswer.text` (typed answer, `@Size(max = 300)`); the old 4/3-argument constructors remain.

## Product definition schema

`docs/schema/product-definition-v1.schema.json` is copied into the jar (`schema/`) at build time and the examples in `docs/schema/examples` are test resources; `ProductDefinitionSchemaTest` validates the example and rejects typical mistakes. Change the schema and the records together.

## Commands

```bash
./gradlew :apps:flowark-model:test
./gradlew :apps:flowark-model:publishToMavenLocal
```
