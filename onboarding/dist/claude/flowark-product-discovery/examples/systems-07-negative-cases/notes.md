# Why nothing is emitted

Every item below goes to the report's **Excluded** section with its reason. None becomes a system or a platform.

| Found | Rule | Reason written in the report |
|---|---|---|
| `ord-common` | 10, 80 | library: a jar with no main class, no deploy config, published to Artifactory |
| `jdbc:h2:mem:orders`, embedded Kafka | 80 | test-only (`src/test`, `application-test.yml`) |
| `docker-compose.yml` postgres, localstack, wiremock | 80 | local development only (README); production uses RDS, which example 01 already found |
| Spring Cloud Config Server, Eureka | 80 | service discovery and configuration; platform infrastructure |
| Vault | 80 | secret store, read at start-up |
| Datadog agent, OTel collector | 80 | observability agents: these feed Flowark **tools**, they are not systems. Noted as a tool hint: Datadog APM is in use. |
| Artifactory (`acme.jfrog.io`), SonarQube | 80 | build and delivery |

Notes:
- The dependencies of `ord-common` (`spring-kafka`, JPA) say nothing about which systems run. Only deployable units
  that use the library count, and `order-api` was already scanned.
- If the user had opted in "config server" during Setup, `config-server.platform.svc.cluster.local` would still not
  be an `ord-` repo. It would become an external system with kind `other_product` (the platform team's product), not
  an internal one.
