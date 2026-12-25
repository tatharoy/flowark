# Example 07: things that look like systems but are not

These come from the Orders product. The application `order-api` itself is already in the inventory (example 01).

## Repo `acme/ord-common` (looks like `app`, is `library`)

`pom.xml`: `<artifactId>ord-common</artifactId><packaging>jar</packaging>`. It depends on
`spring-boot-starter-data-jpa` and `spring-kafka`, but it has no `@SpringBootApplication` class, no Dockerfile and no
chart. It is published to Artifactory by `.github/workflows/publish.yml`. `README.md`: "Shared DTOs and Kafka serializers".

## Repo `acme/ord-order-api`: test and local files

`src/test/resources/application-test.yml`
```yaml
spring.datasource.url: jdbc:h2:mem:orders;MODE=PostgreSQL
spring.kafka.bootstrap-servers: ${spring.embedded.kafka.brokers}
```

`docker-compose.yml` (README: "for local development")
```yaml
services:
  postgres: { image: postgres:15, ports: ["5432:5432"] }
  localstack: { image: localstack/localstack, environment: { SERVICES: "s3,sqs" } }
  wiremock: { image: wiremock/wiremock, volumes: ["./stubs:/home/wiremock"] }
```

`src/main/resources/bootstrap.yml`
```yaml
spring.cloud.config.uri: http://config-server.platform.svc.cluster.local:8888
eureka.client.serviceUrl.defaultZone: http://eureka.platform.svc.cluster.local:8761/eureka
spring.cloud.vault.uri: https://vault.acme.internal
```

`chart/values-prd.yaml`: `DD_AGENT_HOST: datadog-agent.datadog.svc`, `OTEL_EXPORTER_OTLP_ENDPOINT: http://otel-collector:4317`

`.github/workflows/build.yml`: pushes to `acme.jfrog.io`, then runs a SonarQube scan.

## Setup answers

No exclusions were opted back in.
