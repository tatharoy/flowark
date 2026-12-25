# Dependency detection: what each application calls

Most databases, brokers and cloud services have no repository of their own. They are found **through the
applications that use them**, and sometimes confirmed by an infra repo (`06` example). For every outbound
dependency record:
- the **physical endpoint** (host and port, broker set, account and region, or base URL)
- the **technology** (`postgresql`, `kafka`, `sqs`...)
- the **workflow details** (database or schema, tables, topics, queues, buckets, URL paths), which go to `resources-used.json`
- the **evidence** (`repo:path#key`) and the **environment** it applies to

## Where to look

1. Configuration files per environment (`systems-20-stack-detection` lists them per stack): `application-<env>.yml`,
   `appsettings.<Env>.json`, `values-<env>.yaml` (`env:` and `config:` blocks), `.env.example`, ConfigMaps, Terraform
   outputs wired into the app.
2. Code that names a resource: annotations and client builders (`@KafkaListener`, `@FeignClient`, `@SqsListener`,
   `S3Client`, `boto3.client('sqs')`, `new ServiceBusClient`).
3. Infrastructure-as-code in the product's infra repos (resources the product creates).
4. Runtime wiring: Kubernetes `Secret` **names** (never values), ExternalSecrets keys, Istio `ServiceEntry`/`VirtualService`
   hosts, network policies with egress hosts.

Resolve placeholders (`${DB_HOST}`, `#{...}`, `{{ .Values.db.host }}`, `%(env)s`) through the environment files.
If a placeholder stays unresolved, record the dependency with the endpoint `unknown`, mark it `needsReview` and add an
open question. Never read secret values; a Secret's **name** and the keys it provides are enough.

## Databases (`type: database`) and caches (`type: cache`)

| Evidence | Technology (`metadata.kind`) | Physical endpoint | Workflow details |
|---|---|---|---|
| `jdbc:postgresql://H:P/DB`, `r2dbc:postgresql://`, `postgres://`, `Npgsql` `Host=` | `postgresql` | `H:P` (default 5432) | DB, `currentSchema`, entity tables |
| `jdbc:oracle:thin:@//H:P/SERVICE`, TNS `(HOST=...)(PORT=...)` | `oracle` | `H:P` (1521); for RAC/SCAN use the SCAN host | service name, schema (`spring.datasource.username` is often the schema; keep it as a schema name, never the password) |
| `jdbc:sqlserver://H:P;databaseName=DB`, `Server=H,P;Database=DB` | `sqlserver` | `H:P` (1433) | DB |
| `jdbc:db2://H:P/DB` | `db2` | `H:P` | DB, schema |
| `jdbc:mysql://`, `jdbc:mariadb://` | `mysql` / `mariadb` | `H:P` (3306) | DB |
| `mongodb://H1,H2/DB`, `mongodb+srv://CLUSTER` | `mongodb` | the host set or SRV name | DB, collections |
| DynamoDB clients, `AWS::DynamoDB::Table`, `aws_dynamodb_table` | `dynamodb` | `dynamodb.<region>` + account | table names |
| Cosmos DB `AccountEndpoint=https://ACC.documents.azure.com` | `cosmosdb` | the account host | database, containers |
| Cloud SQL instance connection names, Spanner, Bigtable, Firestore | per product | the instance or project | DB, tables |
| `spring.data.redis.host`, `REDIS_URL`, ElastiCache endpoints, `*.redis.cache.windows.net` | `redis` (`type: cache`) | `H:P` (6379) or cluster endpoint | key prefixes |
| Memcached, Hazelcast, Infinispan, Ehcache with a remote server | the technology (`type: cache`) | server address | cache names |
| `spring.elasticsearch.uris`, OpenSearch domains used as a data store | `elasticsearch` / `opensearch` (`type: database`) | cluster URL | indices |
| WebLogic JDBC module (`*-jdbc.xml`: `<url>`, `<jndi-name>`) | from the URL | `H:P` | JNDI name, schema |
| JNDI lookups (`java:comp/env/jdbc/X`) with the URL only on the server | `unknown` | ask the user which host the JNDI name points at per environment | JNDI name |

In-memory or embedded databases (H2, HSQLDB, Derby, SQLite) used only in tests or local profiles are **not**
systems. A local `docker-compose` database is not a system unless the same compose file is the production deployment.

## Messaging (`type: messaging`)

| Evidence | Technology | Physical endpoint | Workflow details |
|---|---|---|---|
| `spring.kafka.bootstrap-servers`, `bootstrap.servers`, `KAFKA_BROKERS` | `kafka` | the **set** of broker hosts (sorted, ports included); MSK `b-1.X.kafka.<region>.amazonaws.com` → the cluster `X` | topics (`@KafkaListener(topics)`, `KafkaTemplate.send("t")`, `spring.cloud.stream.bindings.*.destination`), consumer groups |
| Confluent Cloud `pkc-xxxx.<region>.<cloud>.confluent.cloud:9092` | `kafka` (Confluent Cloud) | the `pkc-` cluster host | topics |
| Event Hubs `NS.servicebus.windows.net:9093` (Kafka protocol) or Event Hubs SDK | `event_hubs` | namespace `NS` | event hubs |
| Service Bus `Endpoint=sb://NS.servicebus.windows.net` | `service_bus` | namespace `NS` | queues, topics, subscriptions |
| SQS `https://sqs.<region>.amazonaws.com/<account>/Q`, `arn:aws:sqs:<region>:<account>:Q`, `@SqsListener` | `sqs` | account + region | queue names |
| SNS `arn:aws:sns:<region>:<account>:T` | `sns` | account + region | topic names |
| Kinesis stream ARNs or names, Firehose | `kinesis` | account + region | stream names |
| EventBridge `PutEvents`, bus ARNs | `eventbridge` | account + region | bus and rules |
| Pub/Sub `projects/P/topics/T`, `projects/P/subscriptions/S` | `pubsub` | project `P` | topics, subscriptions |
| `spring.rabbitmq.host`, `amqp://H:P/vhost`, `CELERY_BROKER_URL=amqp://` | `rabbitmq` | `H:P` (5672) | vhost, exchanges, queues, routing keys |
| IBM MQ `ibm.mq.connName=H(P)`, `queueManager` | `ibm_mq` | `H(P)` + queue manager | queues |
| ActiveMQ / Artemis `tcp://H:P`, JMS connection factories, WebLogic JMS modules (`*-jms.xml`) | `activemq` / `weblogic_jms` | `H:P` or JMS server | destinations |
| NATS, Pulsar, Redis Streams used as a broker | the technology | server URL | subjects or streams |

## Storage (`type: storage`)

| Evidence | Technology | Physical endpoint | Workflow details |
|---|---|---|---|
| `S3Client`, `boto3.client('s3')`, `s3://B/`, `aws_s3_bucket`, `AWS::S3::Bucket` | `s3` | account + region (all buckets of one account and region are one system) | bucket names, prefixes |
| `https://ACC.blob.core.windows.net`, `AccountName=ACC` | `blob_storage` | storage account `ACC` | containers |
| Azure Files, Data Lake (`dfs.core.windows.net`) | `azure_files` / `adls` | storage account | shares, filesystems |
| `gs://B`, `storage.googleapis.com` clients | `gcs` | project | buckets |
| NFS mounts (`nfs:` volumes, `server:/export` in PersistentVolumes or `/etc/fstab`) | `nfs` | NFS server host (all exports on one server are one system) | export paths |
| SFTP/FTP servers the app pushes files to | `sftp` | host | directories |
| EFS, Azure NetApp Files, Filestore | per product | file system id | paths |

## HTTP, gRPC and SOAP calls

| Evidence | What it gives |
|---|---|
| `@FeignClient(name, url = "${x.url}")`, `RestTemplate`/`WebClient` beans with a base URL, `HttpClient` named clients in `Program.cs`, axios instances with `baseURL`, Python `requests` with config URLs | base URL per environment |
| OpenAPI generator configs (`openapi-generator` plugin `inputSpec`, `basePath`), generated client packages | which API is called |
| gRPC stubs (`*.proto` imported from another repo, `ManagedChannelBuilder.forAddress(H, P)`) | target host and service |
| SOAP `wsdl` locations, `<jaxws:client address=...>`, WCF `<client><endpoint address=...>` | target host |
| Env vars `*_URL`, `*_HOST`, `*_ENDPOINT`, `*_BASE_PATH` in values files, ConfigMaps, appsettings | target hosts |
| Gateway route files (Kong `services[].url`, Spring Cloud Gateway `routes[].uri`, APIM backends) | gateway → backends |
| UI `environment*.ts`, `.env.*` (`VITE_API_URL`), `proxy.conf.json` | UI → BFF or gateway |
| Istio `ServiceEntry`, egress gateways | allowed external hosts (confirms a dependency, but not proof that it is called) |

Then classify each target host (`systems-50-boundary-and-naming`):
- **Built from a confirmed repo:** an internal call between two systems. Note it in `resources-used.json` and create
  no new system.
- **Another product of the company:** an external system, kind `other_product`.
- **A third party or SaaS:** an external system, kind `external_api`.
- **Unknown:** add an open question.

The URL path (`/v1/payments`) is a workflow detail and goes to `resources-used.json`.

## Cloud services: quick reference

| AWS | Azure | GCP | `type` | `metadata.kind` |
|---|---|---|---|---|
| RDS, Aurora | Azure SQL, Database for PostgreSQL/MySQL | Cloud SQL, AlloyDB | `database` | engine name (`postgresql`, `sqlserver`...) |
| DynamoDB | Cosmos DB, Table Storage | Firestore, Bigtable, Spanner | `database` | `dynamodb`, `cosmosdb`, `firestore`... |
| ElastiCache, MemoryDB | Azure Cache for Redis | Memorystore | `cache` | `redis` / `memcached` |
| MSK | Event Hubs (Kafka) | Managed Kafka | `messaging` | `kafka`, `event_hubs` |
| SQS | Service Bus queues, Storage Queues | Pub/Sub, Cloud Tasks | `messaging` | `sqs`, `service_bus`, `storage_queue`, `pubsub`, `cloud_tasks` |
| SNS, EventBridge | Service Bus topics, Event Grid | Pub/Sub, Eventarc | `messaging` | `sns`, `eventbridge`, `event_grid`, `eventarc` |
| Kinesis, Firehose | Event Hubs | Pub/Sub, Dataflow | `messaging` | `kinesis`, `firehose` |
| S3 | Blob Storage, ADLS | Cloud Storage | `storage` | `s3`, `blob_storage`, `adls`, `gcs` |
| EFS | Azure Files | Filestore | `storage` | `efs`, `azure_files`, `filestore` |
| OpenSearch | Cognitive Search | — | `database` | `opensearch`, `azure_search` |
| SES, Pinpoint | Communication Services | — | `other` | `ses`, `acs` (an external-style dependency; internal if the product owns the account) |
| Step Functions | Logic Apps, Durable Functions | Workflows | `integration` | `step_functions`, `logic_apps`, `gcp_workflows` |
| API Gateway | API Management | API Gateway, Apigee | `gateway` | `aws_api_gateway`, `apim`, `apigee` |

Not systems by default (`systems-80-exclusions`): IAM, KMS, Secrets Manager, Key Vault, Secret Manager, Parameter Store,
CloudWatch, Azure Monitor, Cloud Logging, X-Ray, Application Insights, ECR/ACR/Artifact Registry, Route 53, DNS,
CloudFront/Front Door CDN in front of a UI (record it as UI metadata instead), load balancers.
