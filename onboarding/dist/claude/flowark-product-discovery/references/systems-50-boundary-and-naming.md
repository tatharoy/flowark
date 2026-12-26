# Boundary, merging and naming

## Internal or external

Write `metadata.boundary` on **every** system: `internal` or `external`.

| Situation | `boundary` | `metadata.kind` | Scan further? |
|---|---|---|---|
| Built and deployed from a confirmed repo | `internal` | from `systems-20-stack-detection` | yes |
| A database, broker, cache or storage endpoint that the product's apps use, created in the product's infra repo or named with the product's prefix or tag | `internal` | technology | no repo to scan |
| A shared enterprise resource run by another team (the company-wide Kafka, a central Oracle) that the product uses | `internal`; it is part of the product's flows. Set `metadata.owner` to the owning team. Ask if unsure. | technology | no |
| An API of **another product** of the same company (host on the company's domains but not built from a confirmed repo) | `external` | `other_product` | **no**: never open that product's repos |
| A SaaS or third-party API (Stripe, Salesforce, Twilio, SAP, a partner) | `external` | `external_api` | no |
| A host you cannot place | ask | — | — |

**Why a shared database is internal and another product's API is external.** Flowark builds log links for internal
systems. For external systems it shows only the contact details.
- The product team can usually see the logs and metrics of a database it writes to.
- The team usually cannot see another product's logs, and calling it is where an investigation hands over.

When the company's rule differs, follow the user's answer.

### `externalInfo` for external systems

Fill in what the repos tell you and leave the rest for the user:

```json
"metadata": {
  "boundary": "external",
  "kind": "external_api",
  "owner": "<product team that calls it>",
  "externalInfo": {
    "vendorName": "Stripe",
    "docsUrl": "https://docs.stripe.com/api",
    "ownerTeam": "",
    "pointOfContact": "",
    "escalationChannel": "",
    "sla": "",
    "notes": "Called by order-api for card payments (evidence in the report)."
  }
}
```

For `other_product`, `vendorName` is the other product's name and `ownerTeam` its team. Take them from the host
name, the API spec title or a client library's README. Ask the user to confirm.

### Recognising other products

Ask in Scoping for host patterns that identify the company's own domains (`*.acme.internal`, `*.svc.cluster.local`,
`api.acme.com`). A call to such a host that does not resolve to a confirmed repo's deployment is another product.
To tell whether a host belongs to a confirmed repo, match these from the scanned repos:
- Kubernetes Service names: `http://order-api` or `order-api.crm.svc.cluster.local` → the `order-api` chart
- ingress hosts
- gateway routes
- API Gateway custom domains

## One system per physical resource

Databases, caches, brokers and storage are grouped by **physical endpoint**, not by what is stored in them.

| Technology | One system per | Never a separate system |
|---|---|---|
| Relational and document databases | host and port (an RDS instance or Aurora cluster endpoint, a SCAN host, a Cosmos account) | database, schema, table, collection |
| Redis and other caches | host and port or cluster endpoint | key prefix, DB number |
| Kafka | bootstrap broker set or cluster (MSK cluster, `pkc-` host, Event Hubs namespace) | topic, consumer group |
| RabbitMQ, IBM MQ, ActiveMQ | broker host (and queue manager for MQ) | vhost, exchange, queue |
| SQS, SNS, Kinesis, EventBridge | AWS account and region (one SQS system per account and region) | queue, topic, stream |
| Service Bus | namespace | queue, topic, subscription |
| Pub/Sub | GCP project | topic, subscription |
| S3 | AWS account and region | bucket, prefix |
| Azure Blob or ADLS | storage account | container, path |
| GCS | GCP project | bucket |
| NFS, SFTP | server host | export, path |

Examples:
- `order-api` reads table `orders` in schema `sales` on `crm-pg.abc.eu-west-1.rds.amazonaws.com:5432`.
  `billing-api` reads table `invoices` in schema `billing` on the **same host and port**. That is **one** system.
  Both tables go to `resources-used.json`.
- `order-api` produces to topic `orders.v1` and `shipping-worker` consumes `shipments.v1`, both with the
  bootstrap servers `b-1.crm-msk...:9092,b-2.crm-msk...:9092`. That is **one** Kafka system.
- Two different RDS instances, even with the same engine, are two systems.

### The same resource in several environments

Environments usually point at different hosts for the same resource (`orders-db.dev.acme.internal` and
`orders-db.prd.acme.internal`). Treat them as **one system** when either of these holds:
- the hosts differ only by an environment token (`dev`, `test`, `uat`, `stg`, `prd`, `prod`, `np`, `nonprod`)
- the same Terraform module or resource creates them per environment

Otherwise, or when unsure, ask.

Record the host per environment in `metadata.endpoints`. It is informational and never used in log queries:

```json
"metadata": {
  "kind": "postgresql",
  "endpoints": {
    "dev": "orders-db.dev.acme.internal:5432",
    "prod": "orders-db.prd.acme.internal:5432"
  }
}
```

Write endpoints in a fixed form, so that equal resources produce equal strings:

| Technology | Endpoint form | Example |
|---|---|---|
| Databases, caches, brokers with a host | `host:port`, lowercase | `orders-db.prd.acme.internal:5432` |
| Kafka | broker `host:port` list, **sorted**, comma-separated | `b-1.x...:9092,b-2.x...:9092` |
| IBM MQ | `host(port)` | `mqpay01.dc1.acme.local(1414)` |
| Account-wide cloud services (SQS, SNS, S3, DynamoDB, Kinesis) | `<service> <region> <account>` | `sqs eu-west-1 111111111111` |
| Namespaced Azure services | the namespace or account host | `bil-sb-prod.servicebus.windows.net` |
| HTTP APIs | base URL without credentials or query | `https://api.stripe.com` |

Two systems must never share an `endpoints` value. If they do, merge them.

If one environment uses a shared non-production host for several resources, keep the per-environment mapping
and note the sharing in the report.

## Naming

- **Applications:** the deployed name, in the style agreed in Setup. Sources, in this order:
  - `spring.application.name` or the APM service name
  - the Helm release or chart name
  - the Kubernetes Deployment name
  - the function name
  - the package name
  - the repo name

  Keep it stable across environments; never put an environment in the name.
- **Resources:** `<Technology> <identifier>`. The identifier is the cluster or instance name with environment
  tokens removed, for example:
  - `PostgreSQL orders-db`
  - `Kafka crm-msk`
  - `SQS crm (eu-west-1)`
  - `S3 crm (eu-west-1)`
  - `Oracle PAYDB`
  - `IBM MQ QM_PAY01`

  When the identifier is only an IP address, ask the user for a name.
- **External systems:** the vendor or product name plus what is called, for example `Stripe API`, `Salesforce`,
  `Identity Service (product IAM)`.
- **Never** name a system after a topic, queue, table, bucket or URL path. Those are workflow details.
- Names must be unique in the product, compared case-insensitively. If two units in different repos have the same
  name, ask the user which one wins or how to rename them.

## Merging duplicates

Merge two findings into one system when they have:
- the same deployable name and platform, for example the same app defined in a gitops repo and in its own repo
- the same physical endpoint
- the same external base host

When merging:
- keep every piece of evidence
- union the environments
- union the attribute fields, removing duplicates by field name, tool and environment
- if values conflict, keep the one from the more specific source and report the conflict. The order is:
  the app's own repo, then the gitops repo, then the infra repo.

## Owner

`metadata.owner` comes from, in this order:
- the user's spreadsheet
- `catalog-info.yaml` `spec.owner`
- CODEOWNERS for `/` or `*`
- the GitHub team with admin rights

For resources, the owner is the team of the infra repo that creates them, otherwise the product team. Mark the
resource `needsReview` when it is shared.
