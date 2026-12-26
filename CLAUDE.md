# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Source of truth

- `docs/prd.md` — product requirements (PR-01..PR-16). Authority for behaviour.
- `docs/technical-architecture.md` — stack, schema, API, deployment. Authority for structure.
- `docs/decisions.md` — resolutions where the two conflict, plus implementation decisions and the **product definition model** (platforms, attributes, regions, the `/configuration` API). Read before implementing; it overrides both docs.
- `docs/schema/product-definition-v1.schema.json` (+ `examples/`) — JSON Schema of the product definition document; packaged in the model jar.
- `docs/design/` — designs agreed but not yet built: `attributes-api.md` (Attributes & Tools API) and `linking-engine.md` (tool entries, link kinds, dialects, vendors, compatibility). Mocks in `docs/wireframes/`: `flowark-app-mock.html` is the app itself on recorded demo data (`npm run build:mock` in `apps/flowark-web`), the design pages are rebuilt with `python docs/wireframes/src/build-mocks.py`.

Each app folder has its own `CLAUDE.md` with module-specific rules and test scenarios.

## Current state

- `apps/flowark-model` and `apps/flowark-api-service` are implemented and tested (all PRD requirements PR-01..PR-16 are covered by the API).
- `apps/flowark-web` is a React 18 + Vite app (run with `npm run dev` on port 5173, see its `CLAUDE.md`).
- Docker: `apps/flowark-api-service/Dockerfile` (context: repo root) and `apps/flowark-web/Dockerfile` (nginx, proxies `/api`); `docker compose --profile sqlite up --build` serves the app on 5173 with SQLite in a volume, `docker compose --profile postgres up --build` instead with a persisted PostgreSQL (no demo data) — never both profiles at once, they bind the same ports. `docker-compose.persistent.yml` is a separate, self-contained stack with a persisted PostgreSQL seeded with the demo data, for ongoing local or shared development where restarts must not lose work. Shared IDE configurations: `.run/` (IntelliJ) and `.vscode/launch.json`.
- Data export (PR-18): the **Data export** page and `GET /api/v1/export/{status,preview,script}` write everything in the database as a SQL script for PostgreSQL, MySQL (and MariaDB) or Oracle, to move a database that was only for trying Flowark (in-memory H2, SQLite) to a production one. Never a secret; the new Flowark must run in UTC. Checked against real databases by `scripts/export-verify/verify.sh` (Docker).
- Product documentation: a static site built from `docs/site-src` (tracked in git) into `docs/site` (ignored) with `python docs/site-src/build.py --check`; screenshots by `npm run docs:capture`, commands verified by `docs/site-src/verify.py`. It is the single source of truth for users; the root `README.md` is a short front door that links into it. To refresh it after changes, use the `update-docs` skill (`.claude/skills/update-docs`). `docs/technical-architecture.md` is historical.
- `apps/flowcli` (Go) is `flowcli`, the guided setup tool: `flowcli setup` asks questions, checks and installs Java, uv, Node and Docker, and keeps secrets in the OS keychain, a private `.env` or Vault (only references are saved). Built: the questions, the Docker Compose install and the minikube install (embedded Helm chart, Secrets, port-forward) with `flowcli start|stop|status|logs` (tested with fakes, `docker compose config` and `helm template`; not yet run against real containers or a cluster). The first-run setup through the API, the process target and the cloud Kubernetes bundles come next. See its own `CLAUDE.md`; its question catalog is checked by `docs/site-src/build.py --check`.
- Kubernetes: the Helm chart in `deploy/helm/flowark` (API, web, optional agent, ingress, example values for minikube, AKS and EKS; see its README). Check it with `helm lint deploy/helm/flowark -f deploy/helm/flowark/values-<minikube|aks|eks>.yaml` and `helm template` (Helm 4, installed with winget). The agent also runs in both profiles of `docker-compose.yml`, and falls back to links when it has no model key.
- The API models an **organization** that owns environments, tools and (shared) platforms, shared by the organization's **products**; each product chooses the ones it uses (optionally overriding their attributes for itself) and owns its platforms, systems and workflows with typed `attributes`, embedded `dashboards` and `metadata`. A product can be exported/validated/applied as one JSON document (`/configuration`); the document still carries full environment and tool definitions, which now live in the organization (see "Organization scope" in `docs/decisions.md`).
- `apps/flowark-linking` (plain Java engine) and `apps/flowark-dialects` (YAML vendor dialects) build deep links; see their own `CLAUDE.md`-level notes in `apps/flowark-api-service/CLAUDE.md`.
- Not implemented yet: auth (sign-in and roles), MCP transport for the agent adapters, secret stores beyond `env:`/`file:` references, the Flow Pulse scheduler and page, per-organization roles, PII masking execution, investigation sessions, Caffeine caching, Azure SQL (PostgreSQL, MySQL/MariaDB and Oracle are supported — see `apps/flowark-api-service/CLAUDE.md`).

- `apps/flowark-agent` (Python 3.12, uv, FastAPI, LangGraph) is the phase-two agent service for natural-language Investigate (graph, contracts, fake/replay adapters, offline evals, and real adapters for Dynatrace (`dtctl`), Datadog (`pup`) and Splunk (`splunkctl`, experimental)). Design in `docs/design/ai-agents.md`, contracts in `docs/schema/agents`, its own `CLAUDE.md`. The API side is `/ask`, `/internal/agent-tools/*` and `/organizations/{id}/ai-model`.

- **Flowark 1.0.0 supports AI agents only for Dynatrace, Datadog and Splunk (experimental, `splunkctl` is not GA).** Grafana and every other tool or profile tested with ShopFlark (Elastic, Loki, Tempo, Jaeger, Prometheus, CloudWatch...) do not support AI agents in 1.0.0: they stay links-only. Decision in `docs/decisions.md` ("AI agents in Flowark 1.0.0"). Do not add an agent adapter for another vendor without a new decision.

## Product principles that constrain code

- Read-only: never write to or modify investigated systems, and never call the tools being linked to (this is why `validate-tool` checks URL format only).
- Links-only MVP: generate deep links into Splunk/Datadog/ELK/Dynatrace/Grafana/CloudWatch/custom tools; no log querying, no AI, no raw log storage.
- Investigation modes: **A** identifier + workflow and/or system (per-system links table), **B** identifier only (one aggregated link), **C** workflow and/or system only (health table). Environment is mandatory; at least one of identifier/workflow/system is required.

## Architecture

| App | Stack | Notes |
|---|---|---|
| `apps/flowark-model` | Java 21 library, produces `flowark-model.jar` | Contracts only: DTO records, enums, topology/log-hints POJOs, Bean Validation, error envelope. No logic, no Spring/JPA/Lombok. |
| `apps/flowark-api-service` | Spring Boot 3.5, Java 21, JPA, Flyway, Lombok | Depends on the model JAR. H2 (default, tests), SQLite, PostgreSQL, MySQL/MariaDB and Oracle. |
| `apps/flowark-web` | React 18 + Vite | Independent npm project; mirrors model DTOs as TypeScript types. |

## Conventions

- JSON is **camelCase**, DB columns `snake_case`, Java fields `camelCase`. Enum wire values are lowercase (`message_broker`), HTTP methods uppercase.
- Paths: `/api/v1/products/{productId}/...` (products at `/api/v1/products`), `/api/v1/organizations/{organizationId}/...` (organizations at `/api/v1/organizations`). `/api/v1/products/{productId}/environments` and `/tools` still read and write the organization's environments and tools, scoped to the ones this product uses; `/api/v1/products/{productId}/scope` lists all of the organization's and starts/stops using one.
- Error envelope: `{timestamp, status, error, message, details:[{field,message}]}` (type in the model). Unexpected errors return a generic 500 with no internals.
- Systems carry a coarse lowercase `type` (`application`, `database`, `messaging`...); owner, language, framework, `identifierField`, `logIndex`, `boundary` and the like are free-form `metadata`. Environments and platforms are read through `EnvironmentCatalog` / `PlatformCatalog` only (`ArchitectureTest`).
- Pagination: only systems and workflows are paged, with optional `?page=0&size=20&sort=name,asc` (size capped at 200; sort fields are whitelisted per resource). Products, environments, tools and dashboard links return plain lists (products by name, environments in creation order).
- Controllers are thin, services hold logic, entities never leave the service layer; `DtoMapper` converts entities to model DTOs.
- **TDD for the API**: scenarios come from the PRD; unit tests `*Test` (`src/test`), integration tests `*IT` (`src/integrationTest`, full Spring context on H2; `SqliteIT` on SQLite). Test names use `shouldXxx`.
- Model changes are additive only; every DTO needs a golden JSON fixture and a contract test.
- **API documentation is mandatory** and enforced by `OpenApiDocsIT`: every endpoint needs `@Operation` (operationId, summary, a description that explains how to use it) and `@Errors` for the statuses it can return; every model type and field needs `@Schema(description, example)`; create/complex requests get `@ExampleObject` examples (`config/doc/ApiExamples`). Swagger UI is at `/swagger-ui.html`, the spec at `/v3/api-docs`.
- Free text is stripped of HTML tags on input (`TextSanitizer`); user-supplied URLs must be http(s) (`@ValidHttpUrl`).

## Quality gates (`./gradlew check`)

Tests (unit + integration), JaCoCo 80% line coverage on `service`/`importing`, Checkstyle (`config/checkstyle`), SpotBugs with Find Security Bugs (`config/spotbugs`). All must pass; no warnings are tolerated.

## Gotchas (tooling)

- **Python and PowerShell heredocs:** pasting Java with quotes through a shell heredoc breaks easily. For multi-line edits write a script file with the editor tools and run it; open files with `os.path.join` absolute paths (relative paths after `os.chdir` failed with `Errno 22`).

- **Windows file writes:** use the editor tools. Never write source with PowerShell 5.1 `Set-Content`/`Out-File -Encoding utf8`: it adds a BOM and javac fails with `illegal character: '﻿'`. In scripts use `[IO.File]::WriteAllText(path, text, (New-Object Text.UTF8Encoding $false))`.
- **Static analysis noise:** `The following errors occurred during analysis: CorsRegistryCORSDetector` is a known Find Security Bugs crash on `WebConfig` and is harmless. Real findings fail the build; read them in `apps/*/build/reports/spotbugs/<sourceSet>.xml` (the console only says "exit code 3").
- Git prints LF-to-CRLF warnings on Windows; ignore them. There is no `gh` CLI here, so open PRs through the URL git prints after a push.
- Keep the model's `swagger-annotations` version equal to the one springdoc resolves (check `dependencies --configuration runtimeClasspath`).

## Commands

Requires JDK 21 (Temurin). The Gradle wrapper is at the repo root; set `JAVA_HOME` if `java` is not on PATH. Build scripts use the Groovy DSL (`build.gradle`, `settings.gradle`), not Kotlin DSL; keep it that way. In Groovy scripts write `Confidence.valueOf('MEDIUM')`, not `Confidence.MEDIUM`, for SpotBugs enums (the latter resolves to a nested class).

```bash
./gradlew check                                          # everything
./gradlew :apps:flowark-model:test
./gradlew :apps:flowark-api-service:test                 # unit tests
./gradlew :apps:flowark-api-service:integrationTest      # integration tests
./gradlew :apps:flowark-api-service:test --tests "com.flowark.api.service.TopologyLayouterTest"
./gradlew :apps:flowark-api-service:integrationTest --tests "com.flowark.api.WorkflowIT"
./gradlew :apps:flowark-api-service:bootRun
./gradlew :apps:flowark-api-service:bootRun --args="--spring.profiles.active=sqlite"
./gradlew :apps:flowark-model:publishToMavenLocal
```

Demo data: `flowark.seed.enabled` (default `true`) loads two populated products on startup via `DemoDataSeeder` ("Flowark Demo": 3 environments, 7 tools, 14 systems of every type, 4 enriched workflows, 14 dashboard links, settings, completed wizard; "Logistics Platform": a small second product). It runs in one transaction and skips itself when the data already exists, so file-backed databases keep their data. Set `flowark.seed.enabled=false` (or `FLOWARK_SEED_ENABLED=false`) for real use. Integration tests disable it, except `SeedIT`, which uses its own H2 database. The datasource is HikariCP (`flowark-hikari`, 10 max / 2 idle on H2, 1 connection on SQLite).

Swagger UI: `http://localhost:8080/swagger-ui.html`. Profiles: default (H2 in memory), `h2-file`, `sqlite` (file `./flowark.db`, override with `FLOWARK_SQLITE_PATH`), `postgres` (see `apps/flowark-api-service/CLAUDE.md`, `flowark.seed.enabled` defaults to `false` on this profile). Set `FLOWARK_SECURITY_SECRET` to encrypt stored secrets with your own key.

## Base images and download sites (company mirrors)

`apps/flowark-api-service/Dockerfile` and `apps/flowark-web/Dockerfile` take their base images as build `ARG`s with
public defaults, so an organization can swap in its own vulnerability-scanned mirror without editing either
Dockerfile or any compose file — just set the matching environment variable (or put it in a `.env` file at the repo
root, which Docker Compose loads automatically) before running `docker compose build`/`up`:

| Variable | Default | Used by |
|---|---|---|
| `FLOWARK_JAVA_BUILD_IMAGE` | `eclipse-temurin:21-jdk` | API build stage |
| `FLOWARK_JAVA_RUNTIME_IMAGE` | `eclipse-temurin:21-jre` | API runtime stage |
| `FLOWARK_NODE_BUILD_IMAGE` | `node:24-alpine` | Web build stage |
| `FLOWARK_NGINX_RUNTIME_IMAGE` | `nginxinc/nginx-unprivileged:1.27-alpine` | Web runtime stage |
| `FLOWARK_POSTGRES_IMAGE` | `postgres:17-alpine` | `db` service (`postgres` profile and `docker-compose.persistent.yml`) |
| `FLOWARK_PYTHON_IMAGE` | `python:3.12-slim` | Agent image (every stage) |
| `FLOWARK_UV_IMAGE` | `ghcr.io/astral-sh/uv:0.11` | Agent build stage |
| `FLOWARK_MAVEN_REPO_URL` | Maven Central + Gradle Plugin Portal | One repository serving both; read by `settings.gradle` (env, or `-Dflowark.mavenRepo`), so it also works for a local Gradle build. `FLOWARK_MAVEN_USER`/`FLOWARK_MAVEN_PASSWORD` are read there too (never pass them as Docker build args) |
| `FLOWARK_GRADLE_DISTRIBUTION_URL` | `services.gradle.org` | API build stage: rewrites `distributionUrl` of the Gradle wrapper |
| `FLOWARK_NPM_REGISTRY` | `registry.npmjs.org` | Web build stage |
| `FLOWARK_PYPI_INDEX_URL` | `pypi.org` | Agent build stage: `uv.lock` is exported with its hashes and installed from this index with `--require-hashes` (`uv sync --frozen` ignores an index: it uses the lock's own addresses) |
| `FLOWARK_DTCTL_URL`, `FLOWARK_PUP_URL`, `FLOWARK_SPLUNKCTL_URL` | GitHub releases | Agent build stage: where the vendor CLI archives come from; the checksums still apply |
| `FLOWARK_API_IMAGE`, `FLOWARK_WEB_IMAGE`, `FLOWARK_AGENT_IMAGE` | the images Compose builds | Full names to pull instead (flowcli sets them to the released images, or the company registry's copy) |

An empty value always means the public site. The docs site has the user-facing table (`docker.html#approved-download-sites`) and `flowcli setup` asks about all of it (`mirrors` in its catalog).

`docker-compose.yml` and `docker-compose.persistent.yml` both pass these through as `build.args`, so overriding them
once covers every compose file in the repo. Keep an override of `FLOWARK_JAVA_RUNTIME_IMAGE` on the same OS family
(Debian/Ubuntu-based): the API image's runtime stage creates its user with `groupadd`/`useradd`, which an
Alpine-based image does not have.
