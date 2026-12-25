# Platform detection: where each system runs

A **platform** is where systems are deployed or hosted. Examples: a Kubernetes cluster, a serverless runtime, an
application server domain, a set of VMs, a managed database service, or a SaaS. Every system needs exactly one
platform.

## Platform fields (Flowark schema)

| Field | Values |
|---|---|
| `name` | a readable, unique name that includes the vendor product: `AWS EKS cluster`, `On-prem WebLogic PAYDOM`, `AWS RDS eu-west-1`, `Salesforce` |
| `deploymentModel` | `cloud`, `saas`, `on-prem`, `other` |
| `provider` | `azure`, `aws`, `gcp`, `other`. **Only** when `deploymentModel` is `cloud`, and then required. |
| `type` | **what kind of platform it is**, one of the types below. Never a vendor product name. |
| `locations` | `[{ "name": "eu-west-1", "label": "EU (Ireland)", "default": true }]`: cloud regions or data-centre names, at most one `default` |
| `environments` | the Flowark environment names the platform exists in; leave it out when the platform is in all of them |
| `metadata` | free-form. Recommended: `technology`, the vendor product in lowercase (`eks`, `openshift`, `weblogic`, `rds-postgresql`, `salesforce`). Also `owner`, `account`, `subscription`, `project`. |

### Platform types

| Group | `type` | Typical products |
|---|---|---|
| Compute | `kubernetes` | EKS, AKS, GKE, OpenShift, Rancher, Tanzu, on-prem Kubernetes |
| | `serverless` | Lambda, Azure Functions, Cloud Functions |
| | `container_service` | ECS (EC2 or Fargate), Cloud Run, Azure Container Apps, Container Instances, App Runner, Nomad, Docker hosts |
| | `app_platform` | Azure App Service, Elastic Beanstalk, App Engine, Cloud Foundry, Heroku |
| | `application_server` | WebLogic, WebSphere / Liberty, JBoss / WildFly, Tomcat, IIS |
| | `virtual_machine` | EC2, Azure VMs, Compute Engine, VMware VMs |
| | `bare_metal` | physical Linux or Windows servers |
| | `mainframe` | z/OS (CICS, IMS, batch), AS/400 |
| | `static_hosting` | S3 + CloudFront, Azure Static Web Apps, Firebase Hosting, Netlify, Vercel |
| Integration | `integration` | MuleSoft (CloudHub or Runtime Fabric), Boomi, TIBCO, IBM ACE/IIB, BizTalk, SAP PI/PO, Logic Apps |
| | `api_gateway` | AWS API Gateway, Azure APIM, Apigee, Kong (managed), Layer7 |
| | `workflow_orchestration` | Step Functions, Durable Functions, GCP Workflows, Airflow (MWAA, Composer), Control-M |
| Messaging | `event_streaming` | MSK, Kafka, Confluent Cloud, Event Hubs, Kinesis, Pulsar |
| | `message_queue` | SQS, Service Bus, Storage Queues, RabbitMQ, IBM MQ, ActiveMQ, Cloud Tasks |
| | `event_bus` | SNS, EventBridge, Event Grid, Pub/Sub, Eventarc |
| Data | `relational_database` | RDS, Aurora, Azure SQL / SQL MI, Cloud SQL, AlloyDB, Spanner, Oracle, DB2, SQL Server, PostgreSQL, MySQL |
| | `document_database` | DocumentDB, Cosmos DB, MongoDB / Atlas, Firestore, Couchbase |
| | `key_value_database` | DynamoDB, Bigtable, Cassandra / Keyspaces, Cosmos DB Table |
| | `cache` | ElastiCache, MemoryDB, Azure Cache for Redis, Memorystore, Redis, Memcached, Hazelcast |
| | `search` | OpenSearch, Elasticsearch, Azure AI Search, Solr |
| | `data_warehouse` | Redshift, Synapse, BigQuery, Snowflake, Teradata |
| | `data_processing` | EMR, Glue, Databricks, Dataflow, Data Factory, HDInsight |
| | `graph_database` | Neptune, Cosmos DB Gremlin, Neo4j |
| Storage | `object_storage` | S3, Blob Storage, Cloud Storage, MinIO |
| | `file_storage` | EFS, FSx, Azure Files, Filestore, NFS / NAS, SFTP servers |
| AI | `ai_service` | Bedrock, SageMaker endpoints, Azure OpenAI, Vertex AI |
| SaaS and external (usually `deploymentModel: saas`) | `crm` | Salesforce, Dynamics 365, HubSpot |
| | `erp` | SAP, Oracle Fusion / EBS, NetSuite, Workday |
| | `payments` | Stripe, Adyen, PayPal, card networks |
| | `identity` | Okta, Auth0, Entra ID, Ping |
| | `communications` | Twilio, SendGrid, SES, Azure Communication Services |
| | `itsm` | ServiceNow, Jira Service Management |
| | `external_api` | partner APIs, other products of the company, any other SaaS API |
| Fallback | `other` | anything else; then `metadata.technology` is required, and the report lists it |

How to choose:
- **Pick the kind, not the vendor.** Both EKS and OpenShift are `kubernetes`. The vendor product goes in the `name`
  and in `metadata.technology`.
- **Pick the hosting, not what runs on it.** Use `kubernetes` for the cluster even when Kafka runs on it, and
  `event_streaming` only for a Kafka service (MSK, Confluent, a dedicated Kafka estate).
- **Version 1 types.** Flowark still accepts the old values (`aks`, `eks`, `gke`, `lambda`, `function`, `ecs`,
  `linux`, `weblogic`, `tomcat`, `kafka`) but stores the kind. Always write the new types.

## Detection markers

| Evidence | Platform |
|---|---|
| `Chart.yaml`, `templates/deployment.yaml`, `kustomization.yaml`, `k8s/*.yaml` with `kind: Deployment` | `kubernetes`; the cluster comes from the next rows |
| ArgoCD `Application` (`spec.destination.server` or `name`), Flux `Kustomization`/`HelmRelease` in a gitops repo | the named cluster per environment |
| CI steps: `aws eks update-kubeconfig --name X --region R` | `cloud`, `aws`, `kubernetes` (technology `eks`), cluster X in R |
| `az aks get-credentials -n X -g G` | `cloud`, `azure`, `kubernetes` (technology `aks`) |
| `gcloud container clusters get-credentials X --region R` | `cloud`, `gcp`, `kubernetes` (technology `gke`) |
| Terraform `aws_eks_cluster`, `azurerm_kubernetes_cluster`, `google_container_cluster` | confirms the cluster, its region and its name |
| `oc` commands, `Route` objects, `DeploymentConfig` | `kubernetes` (technology `openshift`), usually `on-prem` |
| `serverless.yml` (`provider.name: aws`), SAM `template.yaml` (`AWS::Serverless::Function`), CDK `lambda.Function`, Terraform `aws_lambda_function` | `cloud`, `aws`, `serverless` (technology `lambda`); region from `provider.region` or the pipeline |
| `host.json` + Functions SDK, Terraform `azurerm_*_function_app` | `cloud`, `azure`, `serverless` (technology `azure-functions`) |
| Cloud Functions (`gcloud functions deploy`) | `cloud`, `gcp`, `serverless` (technology `cloud-functions`) |
| ECS task definition JSON, `aws ecs update-service`, Terraform `aws_ecs_service`, Copilot CLI manifests | `cloud`, `aws`, `container_service` (technology `ecs` or `fargate`, from `requiresCompatibilities`/`launch_type`) |
| `gcloud run deploy`, Terraform `google_cloud_run_service` | `cloud`, `gcp`, `container_service` (technology `cloud-run`) |
| Terraform `azurerm_container_app`, `az containerapp` | `cloud`, `azure`, `container_service` (technology `container-apps`) |
| `azure-pipelines.yml` `AzureWebApp@1`, Terraform `azurerm_linux_web_app` / `azurerm_windows_web_app` | `cloud`, `azure`, `app_platform` (technology `app-service`) |
| `.ebextensions`, `eb deploy` | `cloud`, `aws`, `app_platform` (technology `elastic-beanstalk`) |
| `weblogic.xml`, `weblogic-application.xml`, WLST (`*.py` with `connect(`, `deploy(`), domain `config.xml`, `wldeploy` Ant tasks | `application_server` (technology `weblogic`), `on-prem` unless the hosts are cloud VMs; name it after the domain |
| Tomcat `context.xml`, `server.xml`, deploy scripts copying a `.war` to `webapps/` | `application_server` (technology `tomcat`) |
| JBoss `standalone.xml`, `jboss-web.xml`; WebSphere `ibm-web-bnd.xml`, `server.xml` (Liberty) | `application_server` (technology `jboss` / `websphere`) |
| IIS `web.config` with MSDeploy or `appcmd` steps | `application_server` (technology `iis`) |
| Ansible or shell deploys over ssh, systemd units, `.service` files | `virtual_machine`. Use `bare_metal` only when the user says the servers are physical. |
| `mule-artifact.json` + CloudHub deploy (`mule-maven-plugin` `<cloudHubDeployment>`) | `saas`, `integration` (technology `cloudhub`) |
| S3 + CloudFront deploy of a UI build (`aws s3 sync dist/`), `staticwebapp.config.json` | `static_hosting` |
| COBOL, JCL, CICS definitions | `mainframe`; ask how it is deployed |
| A Compose file, `docker run` or Swarm stack used by the **deploy** (ssh or Ansible running `docker compose up -d`) | `container_service` (technology `docker-compose`, `docker`, `swarm`) on the named hosts: `cloud` when they are cloud VMs, else `on-prem`. A Compose file for local test dependencies is not a platform |
| Only a `Dockerfile`, no deploy evidence | ask the user where it runs |

## Platforms for resources and external systems

Databases, brokers, storage and SaaS found as dependencies also need a platform. Use **one platform per kind of
managed service, per provider and region**. Name it after the service and region, and give it that service's type:

| Resource | Platform name | `type` (technology) |
|---|---|---|
| Amazon RDS / Aurora | `AWS RDS eu-west-1` | `relational_database` (`rds`) |
| DynamoDB | `AWS DynamoDB eu-west-1` | `key_value_database` (`dynamodb`) |
| DocumentDB | `AWS DocumentDB eu-west-1` | `document_database` (`documentdb`) |
| ElastiCache / MemoryDB | `AWS ElastiCache eu-west-1` | `cache` (`elasticache`) |
| MSK | `AWS MSK eu-west-1` | `event_streaming` (`msk`) |
| Kinesis | `AWS Kinesis eu-west-1` | `event_streaming` (`kinesis`) |
| SQS | `AWS SQS eu-west-1` | `message_queue` (`sqs`) |
| SNS / EventBridge | `AWS SNS eu-west-1` | `event_bus` (`sns`) |
| S3 | `AWS S3 eu-west-1` | `object_storage` (`s3`) |
| Azure SQL / SQL MI | `Azure SQL westeurope` | `relational_database` (`azure-sql`) |
| Cosmos DB | `Azure Cosmos DB westeurope` | `document_database` (`cosmosdb`) |
| Service Bus | `Azure Service Bus westeurope` | `message_queue` (`service-bus`) |
| Event Hubs | `Azure Event Hubs westeurope` | `event_streaming` (`event-hubs`) |
| Azure Cache for Redis | `Azure Cache for Redis westeurope` | `cache` (`azure-redis`) |
| Blob / ADLS | `Azure Storage westeurope` | `object_storage` (`blob-storage`) |
| Cloud SQL, Pub/Sub, GCS, Memorystore | `GCP Cloud SQL europe-west1` and so on | the matching type |
| Self-hosted Oracle, DB2, SQL Server | `On-prem Oracle DC1` | `relational_database` (`oracle`, `db2`...) |
| Self-hosted Kafka | `On-prem Kafka DC1` | `event_streaming` (`kafka`) |
| IBM MQ, RabbitMQ, ActiveMQ | `On-prem IBM MQ DC1` | `message_queue` (`ibm-mq`...) |
| NFS / NAS, SFTP servers | `On-prem NFS DC1` | `file_storage` (`nfs`, `sftp`) |
| Confluent Cloud | `Confluent Cloud` | `saas`, `event_streaming` (`confluent`) |
| A SaaS vendor | the vendor name (`Stripe`, `Salesforce`) | `saas` plus its purpose: `payments`, `crm`, `erp`, `identity`, `communications`, `itsm`, else `external_api` |
| Another product of the same company | that product's name if it is already in Flowark, else `Other <company> products` | `external_api`, `deploymentModel: other` |

Several systems can share one of these platforms: two RDS instances are two systems on `AWS RDS eu-west-1`.
Ask once in Setup whether the company prefers coarser platforms, for example one `AWS eu-west-1 data services`
for every managed data service. If so, use the dominant type, or `other`, with `metadata.technology` listing the
services.

## Environments and regions

- Environments come from per-environment files: `values-<env>.yaml`, overlays `overlays/<env>`, ArgoCD apps per
  environment, `application-<env>.yml`, `appsettings.<Env>.json`, pipeline stages. Map their spellings to the
  Flowark environments agreed in Setup (`prd` → `prod`).
- A platform used in **every** Flowark environment omits `environments`. Otherwise list the ones it serves.
- One cluster per environment: ask the user, once, which of these they want.
  - **Default: one platform** (`AWS EKS cluster`) with the cluster name as an environment-scoped attribute field
    (role `cluster`). Use it when the same team runs the same setup in every environment.
  - **Separate platforms** (`AWS EKS dev cluster`, `AWS EKS prod cluster`), each with its own `environments`.
    Use it when the clusters differ in kind, account or ownership.
- Multi-region: `locations` lists every region; mark the primary one `default: true`.

## Reuse existing platforms

Before emitting a new platform, match it against the platforms the user listed in Setup (same cloud, type,
region or name). If one matches, use its exact name and do not emit it again. If unsure, ask.
