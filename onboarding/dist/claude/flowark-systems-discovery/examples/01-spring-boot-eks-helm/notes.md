# Why this output

- **Stack (20).** `spring-boot-starter-web` makes this a Spring Boot `service`. The name comes from
  `spring.application.name`, the version from `pom.xml` `<version>` (a real release, not a SNAPSHOT), and the
  framework from the Boot parent: `Spring Boot 3.2`.
- **Platform (30).** `aws eks update-kubeconfig --name acme-eks-<env> --region eu-west-1` shows an EKS cluster in
  eu-west-1: type `kubernetes`, with `technology: eks` in metadata. The user chose one platform, so the cluster name is a per-environment field with role `cluster` on the
  **platform**. It is a property of the cluster, not of Orders. Pipeline env `prd` maps to Flowark `prod`.
- **Attributes (60).**
  - The deployment name is the Helm release `order-api`, the same in every environment, so the field is unscoped.
  - The namespace comes from `-n orders-<env>` and is per environment.
  - The index comes from the `splunk.com/index` pod annotation. It is product-level but goes on the system, because
    the EKS platform is shared with other products.
  - Datadog `service` comes from `DD_SERVICE`.
  - `identifierField` comes from `%X{correlationId}` in the log pattern.
- **Dependencies (40).**
  - `DB_URL` resolves through the values files to host `orders-db.<env>.acme.internal:5432`. The database `orders`
    and the schema `sales` are workflow details, so the table `sales.orders` goes to `resources-used.json`.
  - The two `KAFKA_BOOTSTRAP` broker sets are one MSK cluster per environment. The names differ only by
    `dev`/`prd`, so they are one system, `Kafka ord-msk`. Topic `orders.v1` is a workflow detail.
  - Testcontainers is test scope and ignored (80).
- **Boundary (50).**
  - `customer-api.*.acme.internal` is on a company domain, but no confirmed `ord-` repo builds it, so it is
    `other_product`. Its repo is not opened.
  - `api.stripe.com` is a third party (`external_api`).
- **Platform types (30).** Each managed service gets its own platform typed by kind: RDS is `relational_database`
  and MSK is `event_streaming`. Stripe is a `saas` platform of type `payments`. Other Acme products are
  `external_api`.
- **Secrets.** `DB_USER` and `DB_PASSWORD` come from the Secret `order-api-db`. Its values are never read or written.
- **No `environments` on systems.** Every system is in both of its platform's environments.
