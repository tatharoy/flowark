# CLAUDE.md — flowark-model

Contracts-only Java 21 library. Produces `flowark-model.jar` (group `com.flowark`), consumed by `flowark-api-service`, other Java clients, and mirrored as TypeScript types in `flowark-web`. Not runnable.

## Rules

- Java records only. No logic, no Spring, JPA or Lombok. Allowed runtime deps: `jackson-annotations`, `jakarta.validation-api`, `swagger-annotations-jakarta` (annotations only; keep its version equal to the one springdoc brings).
- Every record needs a class-level `@Schema(description = ...)` and every component `@Schema(description = ..., example = ...)` (objects and enums may omit the example). The API's `OpenApiDocsIT` fails when one is missing. Say what the field means, its constraints and who sets it, not just its name.
- JSON is camelCase (Jackson default); no naming strategy.
- Changes are additive. Never rename or remove a field once published.
- Every DTO needs a golden JSON fixture in `src/test/resources/contracts/` and a round-trip test. Every request record needs validation tests.
- Validators here are structural only (blank, size, URL shape, "at least one of identifier/workflowId/systemId"). Cross-entity checks (system exists, name unique) live in the API.

## Package `com.flowark.model`

- `enums`: SystemType, Boundary, Protocol, ConnectionMode, HttpMethod, ToolCategory, ToolVendor, InvestigationResultMode (A/B/C), DuplicatePolicy, ThemeMode
- `common`: PageResponse, ErrorResponse + FieldErrorDetail, ImportValidationSummary
- `product`, `environment`, `tool`, `system`, `workflow` (EntryPoint, ConnectionDto, RequestSpec, ResponseSpec, CorrelationMapping, LogHints), `topology` (layout only), `dashboardlink`, `investigation`, `setup`, `settings`
- `validation`: custom constraints (`@AtLeastOneOf`, `@ValidHttpUrl`)

## Commands

```bash
./gradlew :apps:flowark-model:test
./gradlew :apps:flowark-model:publishToMavenLocal
```
