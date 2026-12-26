# Example 01: Spring Boot service on EKS, deployed with Helm

## Setup answers

- Product **Orders**, GitHub organization `acme`, scope rule "repos starting with `ord-`"
- Flowark environments `dev`, `prod`. The repos spell them `dev` and `prd`.
- Flowark tools: `Splunk` (logging, Splunk OTel Collector), `Datadog` (apm)
- Field conventions confirmed: `k8s.deployment.name`, `k8s.namespace.name`, `k8s.cluster.name`
- Company domains: `*.acme.internal`. Other products found so far: `customer-api.*.acme.internal` is **Customer 360**,
  team `@acme/customer-team`.
- Existing Flowark platforms: none
- Naming: as deployed. Managed services get one platform per service and region (the default).

## Repo `acme/ord-order-api` (class `app`)

`CODEOWNERS`
```
* @acme/orders-team
```

`pom.xml` (excerpt)
```xml
<parent><artifactId>spring-boot-starter-parent</artifactId><version>3.2.5</version></parent>
<artifactId>order-api</artifactId><version>2.4.1</version>
<dependency><artifactId>spring-boot-starter-web</artifactId></dependency>
<dependency><artifactId>spring-boot-starter-data-jpa</artifactId></dependency>
<dependency><artifactId>spring-kafka</artifactId></dependency>
<dependency><artifactId>spring-cloud-starter-openfeign</artifactId></dependency>
<dependency><groupId>org.postgresql</groupId><artifactId>postgresql</artifactId></dependency>
<dependency><groupId>org.testcontainers</groupId><artifactId>postgresql</artifactId><scope>test</scope></dependency>
```

`src/main/resources/application.yml`
```yaml
spring:
  application.name: order-api
  datasource:
    url: ${DB_URL}
    username: ${DB_USER}
    password: ${DB_PASSWORD}
  kafka.bootstrap-servers: ${KAFKA_BOOTSTRAP}
app:
  topics.orders: orders.v1
clients:
  customer.url: ${CUSTOMER_API_URL}
stripe:
  base-url: https://api.stripe.com
```

`src/main/resources/logback-spring.xml` (excerpt)
```xml
<pattern>%d %level [%X{correlationId}] %logger - %msg%n</pattern>
```

`src/main/java/com/acme/orders/CustomerClient.java`
```java
@FeignClient(name = "customer", url = "${clients.customer.url}")
interface CustomerClient { @GetMapping("/customers/{id}") Customer get(@PathVariable String id); }
```

`src/main/java/com/acme/orders/StripeClient.java`: posts to `/v1/payment_intents` on `${stripe.base-url}`.

`src/main/java/com/acme/orders/OrderEntity.java`: `@Table(name = "orders", schema = "sales")`.

`chart/Chart.yaml`: `name: order-api`, `appVersion: 2.4.1`

`chart/values-dev.yaml`
```yaml
podAnnotations:
  splunk.com/index: ord_nonprod
env:
  DD_SERVICE: order-api
  DB_URL: jdbc:postgresql://orders-db.dev.acme.internal:5432/orders?currentSchema=sales
  KAFKA_BOOTSTRAP: b-1.ord-msk-dev.k3x9q.c2.kafka.eu-west-1.amazonaws.com:9092,b-2.ord-msk-dev.k3x9q.c2.kafka.eu-west-1.amazonaws.com:9092
  CUSTOMER_API_URL: https://customer-api.dev.acme.internal
envFrom:
  - secretRef: { name: order-api-db }        # DB_USER / DB_PASSWORD: never read the values
```

`chart/values-prd.yaml`: the same keys, with these values:
- `splunk.com/index: ord_prod`
- `DB_URL: jdbc:postgresql://orders-db.prd.acme.internal:5432/orders?currentSchema=sales`
- `KAFKA_BOOTSTRAP: b-1.ord-msk-prd.p7m2w.c3.kafka.eu-west-1.amazonaws.com:9092,b-2.ord-msk-prd.p7m2w.c3.kafka.eu-west-1.amazonaws.com:9092`
- `CUSTOMER_API_URL: https://customer-api.prd.acme.internal`

`.github/workflows/deploy.yml` (excerpt)
```yaml
- run: aws eks update-kubeconfig --name acme-eks-${{ inputs.env }} --region eu-west-1
- run: helm upgrade --install order-api ./chart -n orders-${{ inputs.env }} -f chart/values-${{ inputs.env }}.yaml
```

## Questions asked and answers

1. Are `orders-db.dev|prd.acme.internal` Amazon RDS PostgreSQL instances? Yes, RDS, eu-west-1.
2. One EKS platform with the cluster name per environment, or one platform per cluster? One platform.
3. Where should Stripe and Customer 360 live as platforms? Stripe on its own SaaS platform; other Acme products on a
   platform `Other Acme products`.
