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

## Where a field comes from

Kubernetes is only one case. On every platform (a Docker host, a cloud container service, a function, an application
server, a VM, a static site) and for every stack, work through these sources **in this order** for each system and
tool, and stop at the first one that answers. Each field has evidence from one of them.

1. **The log shipper or agent configuration, when it is in a confirmed repository** (the product's, or an ops or
   gitops repo). Only it says for certain what the tool calls a field:

   | File | Read |
   |---|---|
   | Fluent Bit / Fluentd (`fluent-bit.conf`, `fluent.conf`, a ConfigMap) | `[FILTER]` record modifiers and `kubernetes` filter keys, `[OUTPUT]` (`index`, `Logstash_Prefix`, `splunk_send_raw`, `tag`) |
   | OpenTelemetry Collector (`otel-collector*.yaml`) | `processors` (`resource`, `attributes`, `k8sattributes`), `exporters` (index, dataset, endpoint) |
   | Filebeat / Elastic Agent (`filebeat.yml`, policies) | `fields`, `processors.add_fields`, `index`, the data stream name |
   | Vector (`vector.toml` / `.yaml`), Promtail (`promtail.yaml`), Grafana Alloy | transforms and `labels` (these are the Loki label names) |
   | Splunk Universal Forwarder (`inputs.conf`, `props.conf`) | `index`, `sourcetype`, `source`, `host` per `[monitor://...]` stanza |
   | Datadog Agent (`datadog.yaml`, `conf.d/*.d/conf.yaml`), autodiscovery (`ad.datadoghq.com/<container>.logs` annotations, `com.datadoghq.ad.logs` Docker labels) | `service`, `source`, `tags` (`env:`, `team:`) |
   | Dynatrace (OneAgent or operator values, `DT_TAGS`, `DT_CUSTOM_PROP`, `dynakube.yaml`) | host group, tags, the log ingest rules if present |

2. **The logging settings of the deployment descriptor.** They say where the output goes and under which name:

   | Descriptor | Read |
   |---|---|
   | `docker-compose.yml` / `compose.yaml`, `docker run` in a deploy script, Swarm stack files | `logging.driver` and `options`: `splunk` (`splunk-index`, `splunk-source`, `splunk-sourcetype`, `tag`), `awslogs` (`awslogs-group`, `awslogs-stream`), `fluentd` (`tag`), `gelf` (`tag`), `loki` (`loki-external-labels`), `json-file` (a host agent tails it: go to source 1). Also `container_name`, the service key and `labels` |
   | ECS task definition | `logConfiguration` (`awslogs-group`, `awslogs-stream-prefix`, FireLens `Name`, `index`), `dockerLabels` |
   | Kubernetes manifests and Helm values | pod annotations and labels (`splunk.com/index`, `ad.datadoghq.com/*`, `tags.datadoghq.com/*`, `app.kubernetes.io/name`) |
   | Lambda, Azure Functions, Cloud Functions | the function name (it fixes the log group or the role name), log group overrides, the Datadog or Dynatrace layer and its `DD_*` / `DT_*` variables |
   | Cloud Run, Azure Container Apps, App Service, Elastic Beanstalk, Cloud Foundry, Heroku | the service or app name, the diagnostic setting or log drain that sends logs to the tool |
   | systemd units, application-server configuration, deploy scripts on VMs | the log file path (`StandardOutput=`, `-Dlog.dir`, the server log configuration), the service name, the host names per environment |

3. **The application's own logging configuration.** It names the fields written inside each line (level, message,
   the correlation id, a service name) and shows whether lines are JSON. A JSON key is a field in any tool that
   parses JSON; a key in a plain-text pattern is one only if the tool extracts it, so report it as "to check".

   | Stack | Read |
   |---|---|
   | Spring Boot, Quarkus, Micronaut (JVM) | `logback-spring.xml` / `logback.xml` (`LogstashEncoder`, `JsonLayout`, `includeMdcKeyName`, `customFields`, `%X{...}` in a pattern), `log4j2*.xml` (`JsonTemplateLayout`, `%X{...}`), `logging.pattern.*`, `logging.structured.format.*`, `spring.application.name`, `management.tracing.*` |
   | Python (FastAPI, Django, Flask, Celery, Lambda) | `logging.config.dictConfig` / `LOGGING`, `python-json-logger` (`JsonFormatter` format string, `rename_fields`), `structlog` processors, `loguru` sinks, AWS Lambda Powertools `Logger` (`service`, `correlation_id_path`) |
   | Node and TypeScript (Express, NestJS, Next.js server side) | `pino` (`base`, `messageKey`, `mixin`), `winston` (`defaultMeta`, `format.json`), `bunyan` (`name`), NestJS logger setup |
   | .NET | `Serilog` (`Enrich.WithProperty`, `WriteTo` sinks, `appsettings*.json` `Serilog`), `NLog.config` layouts, `Logging` in `appsettings*.json`, Application Insights `cloud_RoleName` |
   | Go, Ruby, PHP | `zap` / `zerolog` / `slog` fields, `lograge` (Rails), Monolog processors |
   | Browser front ends (React, Angular, Vue) | no server logs; see "Static front ends" |

4. **One sample log line per tool and platform kind, from the user**, asked once in Setup. Read the field names from
   it, match them to the values you found (the field whose value equals the deployment, service or function name is
   the `application` or `service` field), and apply the same **names** to every system on that kind of platform with
   each system's own **values**. Never ask for a line per system. A sample wins over sources 1 to 3; say so in the
   report.

5. **The vendor defaults below**, only when sources 1 to 4 give nothing. List every such field in the report under
   "Log fields to check", with the system and tool.

Field **names** belong to the platform kind and the tool: decide them once per pair and keep them in the checkpoint
(`fieldConventions`). Field **values** belong to the system and its environment.

## Values per environment: ask for what you could not find

A sample line or a values file shows **one** environment. Before you emit, build a table of every environment-scoped
value (cluster, namespace, servers or hosts, index, log group, an application name that carries the environment) for
every Flowark environment. Each cell is either found (with evidence) or missing. Never copy one environment's value
into another, and never invent the pattern silently.

Ask for the missing cells in **one** message, with your guess in brackets when the found values suggest a pattern:

| What | dev | test | prod |
|---|---|---|---|
| AKS cluster | `dev_aks` (values-dev.yaml) | [`test_aks`]? | [`prod_aks`]? |
| WebLogic servers (settlement-ear) | ? | ? | `wls-pay-01, wls-pay-02` (deploy.py) |

In the same message, list the systems whose deployed name does not follow the product's naming pattern and ask for
their application field (for example "fraud-check is deployed as `fraud-check-fn-${env}`: is its Splunk field
`function_name`?"). The user replies "all defaults" or corrects some. Keep the answers in the checkpoint
(`answers.environmentValues`). A cell still unknown after the answer is left out of the JSON and listed in the report.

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
- **Cluster:** the platform evidence (`systems-30-platform-detection`).

### Docker and Compose on a server, and containers without an orchestrator

A Compose file or a `docker run` that the **deploy** uses (not one that only starts local test dependencies).

| Tool, by how logs leave the host | Application field (`application`) | Other fields | Value source |
|---|---|---|---|
| Splunk logging driver | `source` (role `stream`) = `splunk-source`, or the `tag` | `index` = `splunk-index`, `sourcetype`, `host` per environment | the `logging.options` of the service |
| Datadog Agent container | `container_name` or `service` | `image_name`, `env` (role `environment_tag`), `host` | `container_name`, `DD_SERVICE`, `com.datadoghq.tags.service` label |
| Dynatrace OneAgent on the host | `container.name` or `dt.process.name` | `host.name`, `dt.host_group.id` | `container_name`; host and host group from the user |
| Elastic (Filebeat `container` input, Docker autodiscover) | `container.name` | `host.name`, `docker.container.labels.com_docker_compose_service` | `container_name`, the Compose service key |
| Grafana Loki (Docker driver or Promtail) | `container_name` (label) or `compose_service` | `compose_project`, `host` | the Compose project and service keys |
| CloudWatch (`awslogs` driver) | log group = `awslogs-group` (role `log_group`) | stream = `awslogs-stream` (role `stream`) | the `logging.options` |

`container_name` wins over the Compose service key. Without it the container is `<project>-<service>-1`: ask how
the company searches for it.

### A local or developer environment

A laptop or a developer host is an environment only when the user listed it in Flowark (for example `local`). Then
treat it by what runs there (usually Compose, above) and scope every field to it. Never invent a local environment,
and never copy `localhost` addresses into another environment's fields.

### Cloud container services and app platforms

| Platform | Tool | Field | Role | Value source |
|---|---|---|---|---|
| ECS / Fargate | Splunk or Elastic through FireLens | `ecs_task_definition` or `container_name`, plus the index | `application`, `index` | task definition family, container name, FireLens options |
| ECS / Fargate | Dynatrace | `aws.ecs.task.family` or `container.name` | `application` | task definition |
| Cloud Run | Cloud Logging, or a tool fed from it | `resource.labels.service_name`, `resource.labels.revision_name` | `service`, `other` | the service name in `gcloud run deploy` or Terraform |
| Azure Container Apps | Log Analytics | `ContainerAppName_s`, `RevisionName_s` | `application`, `other` | the app name |
| Azure App Service | Application Insights / Log Analytics | `cloud_RoleName` / `_ResourceId` | `service`, `other` | the app name, `WEBSITE_SITE_NAME` |
| Elastic Beanstalk | CloudWatch | log group `/aws/elasticbeanstalk/<env-name>/...` | `log_group` | the environment name per Flowark environment |
| Cloud Foundry, Heroku | any tool behind a log drain | `cf_app_name` / `app` (ask), `cf_space_name` | `application`, `namespace` | `manifest.yml` `name`, the space per environment |

### Static front ends (React, Angular, Vue on static hosting)

A browser application writes no server logs. Give a `ui` system attributes only for what really exists:
- **Access logs of what serves it**: a CDN (CloudFront logs), an nginx or Apache container (treat it by its platform).
- **Browser monitoring (RUM)**: Datadog RUM `service` (`datadogRum.init`), Dynatrace RUM application (ask for the
  entity), Splunk RUM `applicationName`, Elastic APM RUM `serviceName`, Application Insights `cloud_RoleName`. Use
  `type` `apm` and role `service`.
- With neither, emit **no attributes** for the UI and say in the report that it is seen through the gateway or API
  behind it. Never copy the API's fields onto the UI.

A `bff` or a server-rendered UI (Next.js, Nuxt) has a server process: treat it as a service on its platform.

### Serverless and ECS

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
- The physical hosts per environment go to `metadata.endpoints`, never to attributes (`systems-50-boundary-and-naming`).

## Metadata

| Key | Applies to | Source |
|---|---|---|
| `owner` | all | `systems-50-boundary-and-naming` → Owner |
| `kind` | all | `systems-20-stack-detection` (apps) or the technology (resources) |
| `boundary` | all | `internal` / `external` |
| `language`, `framework`, `version` | apps | `systems-20-stack-detection` |
| `repository` | apps | repo URL (plus the path for monorepos) |
| `identifierField` | apps | the correlation id the app writes to its logs, from: MDC keys in the log pattern (`%X{correlationId}`, `%X{traceId}`), JSON encoder `includeMdcKeyName`, Serilog `Enrich.WithProperty`, `X-Correlation-Id` filters, Sleuth/Micrometer tracing (`traceId`). Default `correlationId` only if the user agrees. |
| `logIndex` | apps | an app-specific index, if there is one (otherwise use the platform-level index attribute) |
| `endpoints` | resources and external systems | `{ "<environment>": "<host:port or base URL>" }`, no credentials |
| `appId` | all | the APM or CMDB id from the spreadsheet or catalog file |
| `externalInfo` | external | `systems-50-boundary-and-naming` |
| `needsReview` | any | `true` when a guess remains; say why in the report |
| `technology` | **platforms** only | when platform `type` is `other` |

Keep metadata to at most 50 keys, and keep values short. Never put secrets, full connection strings or file
contents in metadata.
