# Stack detection: what kind of system an application is

For every deployable unit decide:
- `type`: the coarse category Flowark uses
- `metadata.kind`: the finer kind
- `metadata.language`, `metadata.framework`, `metadata.version`

## Type and kind

| `type` | `metadata.kind` | Decide it when |
|---|---|---|
| `application` | `service` | it serves an API or processes requests (REST, gRPC, SOAP, GraphQL) |
| `application` | `ui` | it builds a browser front end and serves only static files (nginx, S3/CloudFront, a static web app) |
| `application` | `bff` | a UI repo that also contains a server-side API used only by that UI (Next.js API routes, Express next to React) |
| `application` | `batch` | scheduled or one-shot jobs: Spring Batch, a Kubernetes `CronJob`, Quartz, Airflow DAGs owned by the product, cron entries |
| `application` | `worker` | it only consumes queues or topics and has no inbound API |
| `application` | `function` | a serverless function (Lambda, Azure Functions, Cloud Functions, Cloud Run jobs) |
| `gateway` | `api_gateway` | it routes or proxies traffic to other services and holds no business logic: Spring Cloud Gateway, Zuul, Kong, Apigee, Azure APIM, AWS API Gateway definitions, Envoy, an nginx or HAProxy config that only proxies |
| `integration` | `esb` | integration runtimes: MuleSoft, Apache Camel routes as the main code, Boomi, TIBCO BusinessWorks, IBM ACE/IIB, BizTalk, SAP PI/PO |
| `database`, `cache`, `messaging`, `storage` | per technology | resources found as dependencies (`systems-40-dependency-detection`), not repos |
| `other` | describe it | anything else; say why in the report |

Tie-breakers:
- A Spring Boot app with `spring-cloud-starter-gateway` **and** its own controllers or business logic is an
  `application` of kind `service`. Note "also routes" in the report.
- A UI served by its own Node server that only serves files is `ui`; if the server has its own business endpoints
  it is `bff`.

## Marker files by stack

Read these first in each unit. Stop as soon as the stack is clear; read more only to fill in values.

### JVM

| Marker | Conclusion | Read next |
|---|---|---|
| `pom.xml` / `build.gradle(.kts)` with `spring-boot-starter-*` | Spring Boot; language `java` or `kotlin` (from `src/main/kotlin`); version from the Boot parent or plugin | `src/main/resources/application*.yml`, `application*.properties`, `bootstrap*.yml`, `logback*.xml`, `log4j2*.xml` |
| `spring-boot-starter-web` / `-webflux` | REST service (`service`) | `@RestController`, `@FeignClient`, `WebClient` and `RestTemplate` beans |
| `spring-boot-starter-batch`, `@Scheduled` only | `batch` | job configs |
| `quarkus-*` dependencies | Quarkus | `application.properties` (`%dev.`, `%prod.` profile prefixes) |
| `micronaut-*` | Micronaut | `application*.yml` |
| `packaging` `war`/`ear`, `WEB-INF/web.xml`, `META-INF/application.xml` | Java EE / Jakarta EE on an application server | `weblogic.xml`, `weblogic-application.xml`, `jboss-web.xml`, `ibm-web-bnd.xml`, `context.xml` (`systems-30-platform-detection`) |
| `mule-artifact.json`, `src/main/mule/*.xml` | MuleSoft, type `integration` | `*.yaml` property files per environment, `<http:request-config>`, `<db:config>`, `<jms:config>` |
| `camel-*` as the main dependency, routes in `RouteBuilder` | Camel, type `integration` when routing is the whole app | route endpoints (`kafka:`, `jms:`, `sql:`, `http:`) |

### .NET

| Marker | Conclusion | Read next |
|---|---|---|
| `*.csproj` with `Microsoft.NET.Sdk.Web` | ASP.NET Core service; language `csharp`; version from `TargetFramework` | `appsettings.json`, `appsettings.{Environment}.json`, `Program.cs`, `launchSettings.json` |
| `Microsoft.NET.Sdk.Worker` | `worker` | `appsettings*` |
| `web.config` with `<system.web>`, `*.svc`, `packages.config` | .NET Framework on IIS (platform type `application_server`, technology `iis`) | `web.config` `<connectionStrings>`, `<appSettings>`, `<system.serviceModel><client>` |
| `host.json` + `Microsoft.NET.Sdk.Functions` or `Microsoft.Azure.Functions.Worker` | Azure Functions, `function` | `local.settings.json` (keys only, never values that look like secrets), bindings |

### JavaScript / TypeScript

| Marker | Conclusion | Read next |
|---|---|---|
| `package.json` with `express`, `fastify`, `@nestjs/core`, `koa`, `hapi` | Node service; framework from the dependency | `.env.example`, `config/*.json` (node-config), `src/config*` |
| `angular.json`, `react`/`react-dom` with `vite` or `react-scripts`, `vue`, `svelte` | `ui` | `environment*.ts`, `.env.*` (`VITE_*`, `REACT_APP_*`, `NEXT_PUBLIC_*`), `proxy.conf.json`, `nginx.conf` |
| `next.config.*`, `nuxt.config.*`, `remix.config.*` | UI with server rendering; `ui`, or `bff` if `pages/api` or `app/api` exists | API routes, `.env.*` |
| `serverless.yml` / `template.yaml` with `nodejs*` runtime | `function` | handlers, `environment:` blocks |

### Python, Go, others

| Marker | Conclusion | Read next |
|---|---|---|
| `pyproject.toml`, `requirements*.txt`, `Pipfile` with `django` / `flask` / `fastapi` | Python service; framework from the dependency | `settings*.py` (`DATABASES`, `CACHES`), `.env.example`, `config.py` |
| `celery` | `worker` (and a broker dependency) | `CELERY_BROKER_URL` |
| `go.mod` | Go; framework from `gin`, `echo`, `fiber` or `grpc` imports | `config/*.yaml`, `cmd/*/main.go` flags and env vars |
| `Cargo.toml`, `*.rb`/`Gemfile` (Rails `config/database.yml`), `composer.json` (Laravel `.env.example`), `*.php` | the respective stack | the framework's standard config files |
| COBOL, JCL, CICS definitions | mainframe: `application`, kind `batch` or `service`; platform type `mainframe` | ask the user how it is deployed |

## Values

- `metadata.language`: lowercase (`java`, `kotlin`, `csharp`, `typescript`, `javascript`, `python`, `go`).
- `metadata.framework`: as the project names it, with the major version when visible (`Spring Boot 3.2`, `ASP.NET Core 8`,
  `Angular 17`, `FastAPI`).
- `metadata.version`: the artifact's own version (`<version>` in `pom.xml`, `version` in `package.json`, `Chart.yaml`
  `appVersion`) only when it is a real release number; omit `0.0.1-SNAPSHOT`-style placeholders.
- `metadata.repository`: the repo's https URL; for a unit in a monorepo add the path
  (`https://github.com/acme/crm-platform/tree/main/services/billing`).
