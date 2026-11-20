# Attributes and metadata

**Attributes** are the log and APM fields Flowark writes into deep-link queries (`index=crm k8s.deployment.name=order-api`).
**Metadata** is informational and never used in a query.

Get both right at three levels:

1. **Metadata.** Always fill it.
2. **Common fields.** Field names whose values are the same in every environment, for example the deployment name
   or the APM service name. These are unscoped fields.
3. **Per-environment fields.** Values that differ by environment, for example the namespace, the cluster or the
   index. Each such field carries `environment`. Fill them only where an environment file gives the value and the
   environment maps to a Flowark environment from Setup.

Anything you are not sure of goes to the report as "to check against a sample log", not into the JSON. The user
finishes it in Flowark under **Attributes & Tools**, where a sample log is compared with the fields.

## Shape

```json
"attributes": [
  {
    "type": "logging",
    "tool": "Splunk",
    "fields": [
      { "name": "kubernetes.deployment.name", "value": "order-api", "role": "application" },
      { "name": "kubernetes.namespace", "value": "crm-dev", "environment": "dev", "role": "namespace" },
      { "name": "kubernetes.namespace", "value": "crm-prod", "environment": "prod", "role": "namespace" }
    ]
  },
  {
    "type": "apm",
    "tool": "Datadog",
    "fields": [ { "name": "service", "value": "order-api", "role": "service" } ]
  }
]
```

- One entry per tool, named with `tool` exactly as in Flowark and `type` set to the tool's category. An entry
  without `tool` is shared by every tool of its `type`, or by every tool when it has no `type` either. Use an
  untyped, toolless entry only for field names that really are the same in every tool.
- `name` is the field name **as the tool knows it**. It must match `^@?[A-Za-z_][A-Za-z0-9_.-]*$`, so Datadog facets
  may start with `@`.
- `value` is at most 500 characters. Wildcards are allowed only when the company uses them (`crm-*`).
- `role` is optional but strongly preferred. It is one of:
  - `application`, `service`, `cluster`, `namespace`, `region`, `account`, `environment_tag`
  - `index`, `data_view`, `log_group`, `stream`, `logger`
  - `level`, `message`, `timestamp`
  - `correlation_id`, `object_id`
  - `other`
- `environment` uses the Flowark environment name. `region` is set only on multi-region environments and must be
  one of the platform's `locations`.
- **Where a field belongs:**
  - On the **platform**, the fields every system on it shares, such as the cluster name and the index for the
    whole cluster.
  - On the **system**, its own fields, such as the deployment name, the namespace when it is per app, and the
    service name.

  Flowark merges the layers, and the system overrides the platform by field name.

## Defaults per platform kind and tool

These are **common defaults, not facts**. In Setup, show the user the rows for their tools and ask them to confirm
or correct them. Companies rename fields in their log pipelines. Store the confirmed table in the checkpoint
(`fieldConventions`) and apply it everywhere.

### Kubernetes (EKS, AKS, GKE, OpenShift, on-prem)

| Tool (collector) | Deployment / app (`application`) | Namespace (`namespace`) | Cluster (`cluster`) | Where to search |
|---|---|---|---|---|
| Splunk (Splunk OTel Collector) | `k8s.deployment.name` | `k8s.namespace.name` | `k8s.cluster.name` | `index` (role `index`) |
| Splunk (Splunk Connect for Kubernetes, older) | `container_name` or `pod` | `namespace` | `cluster_name` | `index` |
| Datadog | `kube_deployment` | `kube_namespace` | `kube_cluster_name` | — (APM `service`, `env` with role `environment_tag`) |
| Elastic (Elastic Agent or Filebeat) | `kubernetes.deployment.name` | `kubernetes.namespace` | `orchestrator.cluster.name` | data view (role `data_view`) |
| Dynatrace | `k8s.deployment.name` | `k8s.namespace.name` | `k8s.cluster.name` | — (APM `dt.entity.service`) |
| CloudWatch (Container Insights, Fluent Bit) | `kubernetes.container_name` | `kubernetes.namespace_name` | — | log group `/aws/containerinsights/<cluster>/application` (role `log_group`) |
| Grafana Loki | `app` (label) | `namespace` | `cluster` | — |

Where the values come from:
- **Deployment name:** the Helm release name, or `fullnameOverride` / `nameOverride`, or the Deployment's
  `metadata.name`.
- **Namespace:** the ArgoCD `destination.namespace`, the `helm upgrade --namespace` argument, or the overlay's
  `namespace:`.
- **Cluster:** the platform evidence (`30-platform-detection`).

### Serverless and containers without Kubernetes

| Platform | Field | Role | Value source |
|---|---|---|---|
| Lambda + CloudWatch | log group `/aws/lambda/<FunctionName>` | `log_group` | `FunctionName`, or the stack and logical id naming (ask if it is generated) |
| Lambda + Datadog | `functionname` | `application` | function name |
| ECS + CloudWatch | log group from the task definition `awslogs-group`, stream prefix `awslogs-stream-prefix` | `log_group`, `stream` | task definition |
| ECS + Datadog | `ecs_container_name` or `task_family` | `application` | task definition |
| Azure Functions / App Service + Application Insights | `cloud_RoleName` | `service` | the app name, or `WEBSITE_SITE_NAME` |
| Cloud Run + Cloud Logging | `resource.labels.service_name` | `service` | service name |

### Application servers and VMs

| Platform | Typical fields | Role | Value source |
|---|---|---|---|
| WebLogic, JBoss, Tomcat, IIS, Linux VMs with Splunk forwarders | `host` | `other` | server names per environment (ask; often not in the repo) |
| | `source` (log file path, for example `/u01/logs/PAYDOM/PaySrv1.log`) | `stream` | the domain or server log configuration |
| | `sourcetype` | `other` | `inputs.conf` if it is in a repo |
| | `index` | `index` | `inputs.conf` / company convention |
| Elastic on VMs | `host.name`, `log.file.path` | `other`, `stream` | the Filebeat config |

### APM, applied to any platform

| Tool | Field | Role | Value source, in order |
|---|---|---|---|
| Datadog | `service` | `service` | `DD_SERVICE`, `tags.datadoghq.com/service` label, `spring.application.name` |
| Dynatrace | `dt.entity.service` (an entity id) | `service` | rarely in repos: leave it to the user, note it in the report |
| Elastic APM | `service.name` | `service` | `ELASTIC_APM_SERVICE_NAME`, `elastic.apm.service_name` |
| OpenTelemetry back-ends (Grafana Tempo, Honeycomb, New Relic) | `service.name` | `service` | `OTEL_SERVICE_NAME`, `OTEL_RESOURCE_ATTRIBUTES=service.name=` |
| New Relic | `appName` | `service` | `NEW_RELIC_APP_NAME`, `newrelic.yml` `app_name` |
| AppDynamics | `tier` | `service` | `APPDYNAMICS_AGENT_TIER_NAME` |

### Index, environment tag and level

- **Index:**
  - Kubernetes annotations `splunk.com/index`, `collectord.io/index`.
  - Fluent Bit or Fluentd outputs (`index`, `logstash_prefix`).
  - Splunk `inputs.conf`.
  - Otherwise ask for the company convention, for example "one index per product per environment:
    `crm_prod`, `crm_nonprod`".

  An index that is the same for the whole product is a **product-level** field. Put it on each of the product's
  systems, and in the report suggest moving it to the product's own attributes in Flowark. Put it on a platform only
  when the platform is private to this product. A shared platform is used by other products, which have their own
  indexes.
- **Environment tag:** a field that carries the environment (`env:prod` in Datadog, `deployment.environment` in OTel).
  Use role `environment_tag`, environment-scoped.
- **Level:** add a role `level` field only when the logging config shows a non-standard level field (JSON layouts
  with `severity`). Flowark already knows the vendor defaults.

### Resources (databases, brokers, storage)

Most resources have **no logs of their own** in the product's tools. Flowark then searches the calling application's
logs.
- Emit attributes for a resource only when the repos show the resource is monitored, for example a Datadog
  integration config (`postgres.d/conf.yaml`), a CloudWatch log group for RDS, or a dashboard JSON in the repo.
- The physical hosts per environment go to `metadata.endpoints`, never to attributes (`50-boundary-and-naming`).

## Metadata

| Key | Applies to | Source |
|---|---|---|
| `owner` | all | `50-boundary-and-naming` → Owner |
| `kind` | all | `20-stack-detection` (apps) or the technology (resources) |
| `boundary` | all | `internal` / `external` |
| `language`, `framework`, `version` | apps | `20-stack-detection` |
| `repository` | apps | repo URL (plus the path for monorepos) |
| `identifierField` | apps | the correlation id the app writes to its logs, from: MDC keys in the log pattern (`%X{correlationId}`, `%X{traceId}`), JSON encoder `includeMdcKeyName`, Serilog `Enrich.WithProperty`, `X-Correlation-Id` filters, Sleuth/Micrometer tracing (`traceId`). Default `correlationId` only if the user agrees. |
| `logIndex` | apps | an app-specific index, if there is one (otherwise use the platform-level index attribute) |
| `endpoints` | resources and external systems | `{ "<environment>": "<host:port or base URL>" }`, no credentials |
| `appId` | all | the APM or CMDB id from the spreadsheet or catalog file |
| `externalInfo` | external | `50-boundary-and-naming` |
| `needsReview` | any | `true` when a guess remains; say why in the report |
| `technology` | **platforms** only | when platform `type` is `other` |

Keep metadata to at most 50 keys, and keep values short. Never put secrets, full connection strings or file
contents in metadata.
