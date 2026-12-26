# Example 08: several apps on the same database host and the same Kafka cluster

## Setup answers

- Product **Fulfilment**, GitHub organization `acme`, scope rule `ful-*`
- Flowark environments `dev`, `prod`. The repos spell them `dev` and `prod`.
- Flowark tools: `Splunk` (logging)
- Existing Flowark platforms: `AWS EKS cluster`, `AWS MSK eu-west-1`, `AWS RDS eu-west-1`
- Field conventions: `k8s.deployment.name`, `k8s.namespace.name`

## Repo `acme/ful-order-intake` (Spring Boot, `spring.application.name: order-intake`)

`chart/values-dev.yaml`
```yaml
env:
  DB_URL: jdbc:postgresql://ful-pg-dev.cluster-c1a2b3.eu-west-1.rds.amazonaws.com:5432/fulfilment?currentSchema=intake
  KAFKA_BOOTSTRAP: b-1.ful-msk-dev.x8y7z6.c1.kafka.eu-west-1.amazonaws.com:9094,b-2.ful-msk-dev.x8y7z6.c1.kafka.eu-west-1.amazonaws.com:9094
```
`chart/values-prod.yaml`
```yaml
env:
  DB_URL: jdbc:postgresql://ful-pg.cluster-d4e5f6.eu-west-1.rds.amazonaws.com:5432/fulfilment?currentSchema=intake
  KAFKA_BOOTSTRAP: b-2.ful-msk.q1w2e3.c4.kafka.eu-west-1.amazonaws.com:9094,b-1.ful-msk.q1w2e3.c4.kafka.eu-west-1.amazonaws.com:9094
```
`application.yml`: `app.topics.intake: fulfilment.orders.received`. `IntakeEntity` maps to table `intake.received_order`.
Helm release `order-intake`, namespace `fulfilment-<env>`.

## Repo `acme/ful-shipping-worker` (Spring Boot, `spring.application.name: shipping-worker`, no controllers)

`chart/values-dev.yaml`
```yaml
env:
  DB_URL: jdbc:postgresql://ful-pg-dev.cluster-c1a2b3.eu-west-1.rds.amazonaws.com:5432/fulfilment?currentSchema=shipping
  KAFKA_BOOTSTRAP: b-2.ful-msk-dev.x8y7z6.c1.kafka.eu-west-1.amazonaws.com:9094,b-1.ful-msk-dev.x8y7z6.c1.kafka.eu-west-1.amazonaws.com:9094
```
`chart/values-prod.yaml`: the same, with the prod hosts of `ful-pg` and `ful-msk`.
`@KafkaListener(topics = "fulfilment.orders.received")`, and it produces to `fulfilment.shipments.created`.
`ShipmentEntity` maps to table `shipping.shipment`. Helm release `shipping-worker`.

## Repo `acme/ful-reporting` (Python FastAPI, `name = "ful-reporting"`)

`chart/values-prod.yaml`: `DATABASE_URL: postgresql://ful-reporting-pg.cluster-g7h8i9.eu-west-1.rds.amazonaws.com:5432/reports`
(dev uses `ful-reporting-pg-dev.cluster-j1k2l3...`). Helm release `ful-reporting`.

All three repos: `CODEOWNERS` is `* @acme/fulfilment-team`, deployed with
`aws eks update-kubeconfig --name acme-eks-<env>` and `-n fulfilment-<env>`.
