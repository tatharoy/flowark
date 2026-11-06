# Flowark — Technical Architecture & Design

Oct 28, 2026 · @tathagata roy

> **Implementation note.** This document was written before the MVP was built. Where it differs from the running system, [decisions.md](decisions.md) takes precedence (product-scoped paths, camelCase JSON, H2/SQLite first, hand-written mappers, no Caffeine cache, Groovy Gradle scripts and more). Sections that changed with the latest simplification are updated below: unpaged products, environments without a sort order, and tools without an identifier field or log index.

## 1. Introduction

Flowark is an open-source (AGPL-3.0) distributed data-flow investigation platform that helps support teams (L1 through L3) trace a request's journey across microservices, message queues, databases and third-party APIs — and pinpoint where it failed, stalled or produced unexpected results.

### 1.1 Purpose

This document defines the system architecture, data model, API surface, deployment topology, testing strategy and security posture for Flowark's MVP release. It is the single reference for every implementation decision and serves as the contract between design and development.

### 1.2 Scope

MVP (Phase 1) delivers:

- System and workflow registration through a drag-and-drop builder, JSON import and AI-assisted code scanning
- Three investigation modes: guided path walk, full trace view and direct deep-link dashboard
- Deep-link generation into tools (Splunk, Datadog, ELK, Dynatrace, Grafana) without querying those tools directly
- A setup wizard for first-run configuration
- Single-package distribution as a standalone JAR, Docker image or Kubernetes deployment

Phase 2 and Phase 3 features (live log querying, AI root-cause suggestions, PII masking, ServiceNow integration, multi-agent coordination) are referenced for architectural extensibility but not implemented in MVP.

### 1.3 Audience

- **Contributors** building Flowark's codebase
- **DevOps engineers** deploying and configuring Flowark
- **Product stakeholders** reviewing technical feasibility against the PRD

### 1.4 Conventions

- Requirement IDs (PR-01 through PR-16) trace back to the [Flowark PRD](https://claude.ai/artifact/9NjJYoygYrbkpGgcBsCB8i)
- API paths are prefixed `/api/v1/`
- JSON field names use `snake_case`
- Database column names use `snake_case`; Java fields use `camelCase`
- Diagrams in this document are authored as inline SVG widgets and render in both light and dark themes

## 2. System Architecture Overview

Flowark ships as a single distributable package: a Spring Boot JAR that embeds the React frontend as static resources and bundles an H2 database for zero-configuration startup. The H2 database is file-based and persisted between sessions. Production deployments swap H2 for PostgreSQL, MySQL, or Azure SQL MI via a Spring profile.

&#91;embedded content: Flowark single-package architecture · 3 tiers\]

### 2.1 Design Principles

- **Single artifact**: one JAR produces one Docker image, one VM package and one Kubernetes deployment — no separate frontend or database containers required for MVP
- **Configuration over code**: tool endpoints, dashboard links and system topologies live in the database, not in source files
- **Stateless request handling**: every API call is self-contained; the embedded Caffeine cache accelerates reads but is not authoritative
- **Extensibility by adapter**: each tool (Splunk, Datadog, ELK, Dynatrace, Grafana) is a pluggable adapter that implements a shared interface, so adding a new tool requires only one class

### 2.2 Deployment Topology Options

| Mode | How it runs | Database | Best for |
| --- | --- | --- | --- |
| Local standalone | `java -jar flowark.jar` | H2 file | Individual developer or single L2 engineer |
| Docker | `docker run flowark:latest` | H2 file or external PostgreSQL / MySQL / Azure SQL MI | Small team, CI environments |
| Kubernetes | Helm chart with `Deployment` + `Service` + `ConfigMap` | External PostgreSQL / MySQL / Azure SQL MI | Shared team tool in AKS, EKS or GKE |
| VM | systemd service from the JAR | External PostgreSQL / MySQL / Azure SQL MI | On-premise environments without container orchestration |

## 3. Tech Stack

### 3.1 Frontend

| Technology | Version | Role |
| --- | --- | --- |
| React | 18.x | Component framework |
| Vite | 5.x | Build tool and dev server |
| React Router | 6.x | Client-side routing |
| React Flow | 11.x | Drag-and-drop topology canvas (PR-04, PR-11) |
| Zustand | 4.x | Lightweight global state management |
| Axios | 1.x | HTTP client for REST API calls |
| React Query (TanStack) | 5.x | Server-state caching, background refetch, optimistic updates |
| Tailwind CSS | 3.x | Utility-first styling |
| Vitest | 1.x | Unit and component testing |
| Playwright | 1.x | End-to-end browser testing |

The React app is built into static assets (`dist/`) during Gradle's `processResources` phase and served by Spring Boot's embedded Tomcat from `classpath:/static/`.

### 3.2 Backend

| Technology | Version | Role |
| --- | --- | --- |
| Java | 21 (LTS) | Language runtime |
| Spring Boot | 3.3.x | Application framework, embedded Tomcat |
| Spring Data JPA | 3.3.x | Repository abstraction over JPA |
| Hibernate | 6.x | ORM, JSON column mapping |
| Caffeine | 3.x | In-process cache (systems, workflows, templates) |
| Jackson | 2.17.x | JSON serialisation and deserialisation |
| Springdoc OpenAPI | 2.x | Auto-generated Swagger UI at `/swagger-ui.html` |
| Flyway | 10.x | Database schema migrations |
| Lombok | 1.18.x | Boilerplate reduction (getters, builders) |
| JUnit 5 | 5.10.x | Unit and integration testing |
| Mockito | 5.x | Mocking framework |
| Testcontainers | 1.19.x | Database integration tests in Docker (PostgreSQL, MySQL) |

### 3.3 Database

| Engine | Use case | Notes |
| --- | --- | --- |
| H2 | Default embedded database | File-mode persistence (`flowark.mv.db`), auto-created on first run, persisted between sessions |
| PostgreSQL | Server deployments (recommended) | Connected via `spring.datasource.url` in `application-prod.yml` |
| MySQL 8.x | Server deployments (alternative) | Connected via spring.datasource.url in application-mysql.yml |
| Azure SQL MI | Server deployments (Azure) | Azure SQL Managed Instance, configured via application-azure.yml |
| SQLite | Lightweight local option | Single-file, no server process, configured via `application-sqlite.yml` |

All three engines use the same JPA entities and Flyway migrations (with engine-specific SQL in `db/migration/{vendor}/` when syntax differs).

### 3.4 Build and Distribution

| Tool | Role |
| --- | --- |
| Gradle 8.x (Groovy DSL) | Build orchestration with Groovy DSL (`build.gradle`), multi-module |
| com.github.node-gradle.node plugin | Runs `npm install` and `npm run build` during Gradle build |
| Docker (multi-stage) | Produces a \~200 MB image: JRE 21 slim + the fat JAR |
| Helm 3 | Kubernetes deployment chart (Deployment, Service, ConfigMap, optional PVC) |
| GitHub Actions | CI pipeline: lint → test → build → Docker push → Helm publish |

## 4. Data Model

### 4.1 Relational Schema

All tables use auto-increment `BIGINT` primary keys with `snake_case` column names. JSON serialisation uses `camelCase` field names. Timestamps are `TIMESTAMP WITH TIME ZONE` where supported, falling back to `TIMESTAMP` on H2/MySQL.

**products**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Product identifier |
| name | VARCHAR(255) | NOT NULL, UNIQUE | Product display name |
| description | TEXT |  | Optional description |
| default\_environment\_id | BIGINT | FK → environments.id | Default environment for investigations |
| investigation\_mode\_default | VARCHAR(20) | NOT NULL, DEFAULT 'links\_only' | Default mode: links\_only or ai\_assisted |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |
| updated\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Last update timestamp |

**environments**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Environment identifier |
| product\_id | BIGINT | FK → products.id, NOT NULL | Owning product |
| name | VARCHAR(100) | NOT NULL | Environment name (e.g., dev, staging, prod). Environments are listed in the order they were created, so there is no separate sort order |
| label | VARCHAR(255) |  | Human-readable label |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |
|  |  | UNIQUE(product\_id, name) | One name per product |

**tools**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Tool identifier |
| product\_id | BIGINT | FK → products.id, NOT NULL | Owning product |
| name | VARCHAR(100) | NOT NULL | Tool name (e.g., Splunk, Datadog, Dynatrace) |
| category | VARCHAR(50) | NOT NULL | Category: logging, apm, metrics, tracing |
| vendor | VARCHAR(50) | NOT NULL | Adapter that builds the search deep links: splunk, datadog, elk, dynatrace, grafana, cloudwatch, custom |
| icon | VARCHAR(100) |  | Icon identifier for UI |
| search\_url\_template | VARCHAR(2000) |  | Optional. Overrides the vendor's search URL; must start with `{{base_url}}` or http(s) |
| variables | TEXT (JSON) |  | Optional extra template tokens, for example the Grafana `datasource` or the AWS `region` |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |
|  |  | UNIQUE(product\_id, name) | One name per product |

A tool does **not** carry an identifier field or a log index. Those are properties of each system (`systems.identifier_field`, `systems.log_index`) because every system can name the identifier differently.

**tool\_environments**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Junction identifier |
| tool\_id | BIGINT | FK → tools.id, NOT NULL | Tool reference |
| environment\_id | BIGINT | FK → environments.id, NOT NULL | Environment reference |
| base\_url | VARCHAR(1000) | NOT NULL | Environment-specific base URL for this tool |
|  |  | UNIQUE(tool\_id, environment\_id) | One URL per tool per environment |

**systems**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | System identifier |
| product\_id | BIGINT | FK → products.id, NOT NULL | Owning product |
| name | VARCHAR(255) | NOT NULL | System display name |
| type | VARCHAR(50) | NOT NULL | microservice, database, queue, api\_gateway, lambda, cache, external\_api, service\_mesh, load\_balancer |
| framework | VARCHAR(100) |  | Tech framework (Spring Boot, Express, Django, etc.) |
| platform | VARCHAR(100) |  | Hosting platform (EKS, AKS, GKE, EC2, Lambda, on-prem) |
| team | VARCHAR(255) |  | Owning team name |
| tool\_id | BIGINT | FK → tools.id | Primary tool for this system |
| log\_index | VARCHAR(255) |  | Optional. Log index/source searched for this system; when empty all indexes (`*`) are searched |
| identifier\_field | VARCHAR(255) |  | Optional. Log field that holds the identifier in this system's logs; when empty Flowark searches `correlationId` |
| repository\_url | VARCHAR(1000) |  | Optional: source code repository URL |
| icon | VARCHAR(100) |  | Icon identifier for UI |
| metadata | JSON |  | Extensible properties |
| boundary | VARCHAR(20) | NOT NULL, DEFAULT 'internal' | Whether this system is internal (belongs to this product suite) or external (third-party/out-of-scope). External systems are terminal nodes — no outbound edges rendered on canvas. |
| external\_info | JSON |  | Operational metadata for external systems: ownerTeam, pointOfContact, escalationChannel, documentationUrl, sla, vendorName, notes. Ignored for internal systems. |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |
|  |  | UNIQUE(product\_id, name) | One name per product |

**Boundary rules:** Systems with `boundary = 'external'` are terminal nodes on the canvas. The UI must not render outbound edges from external systems — they represent third-party or out-of-scope services where Flowark has no visibility into downstream calls. The `external_info` JSON field stores operational metadata (owner team, contact, escalation channel, documentation URL, SLA, vendor name, notes) to help support teams know who to reach when an external dependency is involved in an incident.

**system\_environments**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Junction identifier |
| system\_id | BIGINT | FK → systems.id, NOT NULL | System reference |
| environment\_id | BIGINT | FK → environments.id, NOT NULL | Environment reference |
|  |  | UNIQUE(system\_id, environment\_id) | One entry per system per environment |

**system\_log\_fields**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Field identifier |
| system\_id | BIGINT | FK → systems.id, NOT NULL | Owning system |
| field\_name | VARCHAR(255) | NOT NULL | Log field name as it appears in logs |
| field\_type | VARCHAR(50) | NOT NULL, DEFAULT 'string' | Data type: string, number, boolean, timestamp |
| description | TEXT |  | What this field represents |
| sample\_value | VARCHAR(500) |  | Example value for documentation |
|  |  | UNIQUE(system\_id, field\_name) | One definition per field per system |

**log\_schema\_fields** is not part of the MVP schema. The log schema (which field holds the identifier, which index to search) is configured per system and is therefore not stored as a separate product-level table.

**workflows**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Workflow identifier |
| product\_id | BIGINT | FK → products.id, NOT NULL | Owning product |
| name | VARCHAR(255) | NOT NULL | Workflow display name |
| description | TEXT |  | What this workflow does |
| entry\_system\_id | BIGINT | FK → systems.id | System where the flow begins |
| entry\_method | VARCHAR(10) |  | HTTP method: GET, POST, PUT, DELETE, PATCH |
| entry\_endpoint | VARCHAR(1000) |  | API path (e.g., /api/v1/orders) |
| topology | JSON | NOT NULL, DEFAULT '{}' | Visual layout for React Flow (node positions, viewport) |
| is\_active | BOOLEAN | NOT NULL, DEFAULT true | Whether this workflow is active |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |
| updated\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Last update timestamp |
|  |  | UNIQUE(product\_id, name) | One name per product |

**workflow\_systems**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Junction identifier |
| workflow\_id | BIGINT | FK → workflows.id, NOT NULL | Workflow reference |
| system\_id | BIGINT | FK → systems.id, NOT NULL | System reference |
| sort\_order | INT | NOT NULL, DEFAULT 0 | Order in the workflow path |
| node\_config | JSON |  | React Flow node position and style overrides |
|  |  | UNIQUE(workflow\_id, system\_id) | One entry per system per workflow |

**connections**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Connection identifier |
| workflow\_id | BIGINT | FK → workflows.id, NOT NULL | Owning workflow |
| from\_system\_id | BIGINT | FK → systems.id, NOT NULL | Source system |
| to\_system\_id | BIGINT | FK → systems.id, NOT NULL | Target system |
| protocol | VARCHAR(50) | NOT NULL | http, grpc, kafka, sqs, sns, kinesis, rabbitmq, ibm\_mq, activemq, database\_write, database\_read, service\_mesh |
| mode | VARCHAR(20) | NOT NULL, DEFAULT 'sync' | sync or async |
| label | VARCHAR(255) |  | Display label on the edge |
| edge\_config | JSON |  | React Flow edge style overrides |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |
|  |  | UNIQUE(workflow\_id, from\_system\_id, to\_system\_id, protocol) | One connection per protocol per direction per workflow |

**dashboard\_links**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Link identifier |
| system\_id | BIGINT | FK → systems.id, NOT NULL | System this link belongs to |
| environment\_id | BIGINT | FK → environments.id, NOT NULL | Environment this link targets |
| workflow\_id | BIGINT | FK → workflows.id | Optional workflow scope |
| tool\_id | BIGINT | FK → tools.id, NOT NULL | Tool providing this dashboard |
| name | VARCHAR(255) | NOT NULL | Link display name |
| url\_pattern | VARCHAR(2000) | NOT NULL | Dashboard link with placeholders: `{correlationId}`, `{timestamp}`, `{environment}`, `{systemName}` |
| description | TEXT |  | What this dashboard shows |
| sort\_order | INT | NOT NULL, DEFAULT 0 | Display ordering |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |

**product\_settings**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Settings identifier |
| product\_id | BIGINT | FK → products.id, NOT NULL, UNIQUE | One settings row per product |
| ai\_provider | VARCHAR(50) | DEFAULT 'none' | AI provider: none, anthropic, openai, azure\_openai, bedrock |
| ai\_model | VARCHAR(100) |  | Selected model identifier |
| ai\_api\_key\_encrypted | TEXT |  | Encrypted API key |
| pii\_masking\_enabled | BOOLEAN | NOT NULL, DEFAULT true | Whether to mask PII before sending to AI |
| pii\_patterns | JSON |  | Custom regex patterns for PII detection |
| theme | VARCHAR(20) | DEFAULT 'system' | UI theme: light, dark, system |
| data\_retention\_days | INT | DEFAULT 90 | How long to keep investigation sessions |
| canvas\_edge\_style | VARCHAR(20) | NOT NULL, DEFAULT 'bezier' | Edge routing style on the workflow canvas: bezier (curved), straight, or step (right-angle) |
| canvas\_arrow\_size | VARCHAR(10) | NOT NULL, DEFAULT 'md' | Arrow size on canvas edges: sm, md, or lg |
| canvas\_layout | VARCHAR(20) | NOT NULL, DEFAULT 'horizontal' | Default canvas layout direction: horizontal or vertical |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Creation timestamp |
| updated\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Last update timestamp |

**investigation\_sessions**

| Column | Type | Constraints | Description |
| --- | --- | --- | --- |
| id | BIGINT | PK, AUTO\_INCREMENT | Session identifier |
| product\_id | BIGINT | FK → products.id, NOT NULL | Owning product |
| workflow\_id | BIGINT | FK → workflows.id, NOT NULL | Workflow being investigated |
| environment\_id | BIGINT | FK → environments.id, NOT NULL | Target environment |
| correlation\_id | VARCHAR(500) | NOT NULL | The request/correlation ID being traced |
| status | VARCHAR(20) | NOT NULL, DEFAULT 'in\_progress' | Status: in\_progress, completed, failed |
| results | JSON |  | Investigation results with per-system findings |
| ai\_analysis | TEXT |  | AI-generated analysis (if AI mode enabled) |
| created\_at | TIMESTAMP | NOT NULL, DEFAULT NOW() | Session start time |
| completed\_at | TIMESTAMP |  | Session completion time |


> **Update (product definition model).** Section 4.1 and sections 5.3, 5.4 and 5.6 predate the platform model. The
> current schema is migrations V1 to V4, the current API is the OpenAPI spec (`/v3/api-docs`), and the current rules are in
> `decisions.md` ("Product definition model"). In short: `platforms` is a new table; systems reference one platform;
> `systems.type`, `attributes`, `dashboards` and `metadata` carry what separate columns used to; `dashboard_links` is
> unused; products, environments, tools and workflows gained `attributes` / `metadata` (and `dashboards`) JSON columns.

### 4.4 Product Definition Document

One JSON document (`flowark/v1`) describes a product: `environments`, `tools`, `platforms`, `systems`, `workflows`,
plus product-level `attributes`, `dashboards` and `metadata`. Its JSON Schema is `docs/schema/product-definition-v1.schema.json`
(packaged in the model jar, served at `GET /api/v1/schemas/product-definition`). It is the unit that is exported, validated
and applied (`/configuration`), and it is storage neutral: the `ProductDefinitionStore` port has one relational adapter
today, and a document database would keep one JSON per product with a version for optimistic locking.

Resolution of a link for system S in environment E (optional region R, optional workflow W):

1. S is available in E when its platform exists in E (no list = everywhere).
2. Covering tools are those named in S's and its platform's `attributes`, else the product's default tool (not for external systems).
3. For each tool, attribute fields are merged by name over the layers environment, platform, product, system, workflow (later wins).
   Within a layer: tool-bound beats type-only beats untyped, then environment+region beats environment beats unscoped.
4. The region (multi-region environments only) is the requested one or the platform's default location.
5. The vendor adapter renders the merged fields as filter clauses into the `{{filters}}` template token; the same fields are
   available as `{{attr.<name>}}` and are returned as `context` in the result.

### 4.2 Topology JSON Schema

The `topology` column in the `workflows` table stores React Flow layout data. JSON fields use `camelCase` naming convention throughout the API and storage layer.

```json
{
  "nodes": [
    {
      "id": "system_1",
      "systemId": 1,
      "position": { "x": 100, "y": 200 },
      "data": {
        "label": "Order API",
        "systemType": "microservice",
        "framework": "Spring Boot",
        "boundary": "internal"
      }
    },
    {
      "id": "system_2",
      "systemId": 2,
      "position": { "x": 450, "y": 200 },
      "data": {
        "label": "Inventory Service",
        "systemType": "microservice",
        "framework": "Spring Boot",
        "boundary": "internal"
      }
    },
    {
      "id": "system_3",
      "systemId": 3,
      "position": { "x": 800, "y": 200 },
      "data": {
        "label": "Kafka",
        "systemType": "queue",
        "platform": "MSK",
        "boundary": "internal"
      }
    },
    {
      "id": "system_4",
      "systemId": 4,
      "position": { "x": 1150, "y": 200 },
      "data": {
        "label": "Warehouse Consumer",
        "systemType": "microservice",
        "framework": "Spring Boot",
        "boundary": "internal"
      }
    }
  ],
  "edges": [
    {
      "id": "conn_1",
      "connectionId": 1,
      "source": "system_1",
      "target": "system_2",
      "data": {
        "protocol": "http",
        "mode": "sync",
        "label": "POST /api/inventory/reserve",
        "logHints": {
          "request": {
            "params": [
              { "name": "firstName", "location": "body", "ppiCategory": "PII" },
              { "name": "lastName", "location": "body", "ppiCategory": "PII" },
              { "name": "orderId", "location": "body" }
            ],
            "headers": [
              { "name": "X-Correlation-ID", "logFieldAlias": "correlationId" }
            ]
          },
          "response": {
            "success": {
              "statusCodes": [200, 201],
              "indicators": [
                { "field": "status", "value": "RESERVED" }
              ]
            },
            "failure": {
              "statusCodes": [400, 422, 500],
              "retryable": [500, 503],
              "indicators": [
                { "field": "errorCode", "value": "*" }
              ]
            }
          }
        }
      }
    },
    {
      "id": "conn_2",
      "connectionId": 2,
      "source": "system_2",
      "target": "system_3",
      "data": {
        "protocol": "kafka",
        "mode": "async",
        "label": "inventory.events topic",
        "logHints": {
          "request": {
            "topic": "inventory.events",
            "params": [
              { "name": "orderId", "location": "messageKey" },
              { "name": "reservationId", "location": "body" }
            ],
            "headers": [
              { "name": "correlationId", "logFieldAlias": "correlationId" }
            ]
          },
          "response": {
            "success": {
              "indicators": [
                { "field": "offset", "value": "*" },
                { "field": "partition", "value": "*" }
              ]
            },
            "failure": {
              "retryable": true,
              "indicators": [
                { "field": "error", "value": "*" }
              ]
            }
          }
        }
      }
    },
    {
      "id": "conn_3",
      "connectionId": 3,
      "source": "system_3",
      "target": "system_4",
      "data": {
        "protocol": "kafka",
        "mode": "async",
        "label": "inventory.events consumer",
        "logHints": {
          "request": {
            "topic": "inventory.events",
            "consumerGroup": "warehouse-consumer-group",
            "params": [
              { "name": "orderId", "location": "messageKey" }
            ],
            "headers": [
              { "name": "correlationId", "logFieldAlias": "correlationId" }
            ]
          },
          "response": {
            "success": {
              "indicators": [
                { "field": "lag", "value": "0" },
                { "field": "status", "value": "PROCESSED" }
              ]
            },
            "failure": {
              "retryable": true,
              "indicators": [
                { "field": "error", "value": "*" },
                { "field": "dlqTopic", "value": "*" }
              ]
            }
          }
        }
      }
    }
  ],
  "viewport": {
    "x": 0,
    "y": 0,
    "zoom": 1.0
  }
}
```

**Edge Log Hints schema** — each edge carries an optional `logHints` object that tells both the links-only engine and the AI-assisted analyzer what to look for when tracing a call.

| Field | Type | Description |
| --- | --- | --- |
| `logHints` | `object` | Optional. Request/response contract for this edge — what to search for in logs. |
| `logHints.request.params[]` | `array` | Parameters passed. Each: `name`, `location` (`body`, `query`, `path`, `messageKey`), optional `ppiCategory` (`PII`, `PCI`, `PHI`) for masking. |
| `logHints.request.headers[]` | `array` | Headers sent. Each: `name`, optional `logFieldAlias` mapping to log schema field. |
| `logHints.request.topic` | `string` | Async edges only — queue/topic name (Kafka topic, SQS queue, SNS topic, MQ queue). |
| `logHints.response.success.statusCodes` | `int[]` | Sync: HTTP codes indicating success (e.g. `[200, 201]`). |
| `logHints.response.success.indicators[]` | `array` | Fields confirming success. Each: `field`, `value` (`*` = any non-null). Async: `offset`, `partition`, `messageId`. |
| `logHints.response.failure.statusCodes` | `int[]` | Sync: HTTP codes indicating failure. |
| `logHints.response.failure.retryable` | `int[] or boolean` | Sync: retryable status codes. Async: `true` if broker retries. |
| `logHints.response.failure.indicators[]` | `array` | Fields signaling failure (e.g. `errorCode`). Same format as success indicators. |

**How log hints are used:**

- **Links-only mode**: The deep-link engine uses parameter names and header aliases as search terms in generated dashboard links. Success/failure indicators give support engineers patterns to look for once they land in the tool.
- **AI-assisted mode**: `ppiCategory` tags tell the PII masking engine which fields to redact before sending log data to the AI model. Success/failure indicators give the AI context about healthy vs. unhealthy calls, pinpointing where and why a failure occurred.
- **Async edges**: The `topic` field anchors the search to the right queue. Success indicators like `offset` and `partition` confirm the message was accepted; their absence flags a publish failure.

This JSON is persisted as-is from the React Flow canvas state. The `systemId` and `connectionId` fields link visual nodes back to their relational records. Node positions and viewport are saved on every canvas interaction so the layout is preserved between sessions.

### 4.3 Data Dictionary Summary

| Entity | Owns / Contains | Owned By |
| --- | --- | --- |
| Product | Environments, Tools, Systems, Workflows, Settings | — (top-level) |
| Environment | — | Product |
| Tool | Tool Environments (base URLs per env) | Product |
| System | System Log Fields, System Environments (many-to-many), boundary classification, external\_info metadata | Product, monitored by Tool |
| Workflow | Workflow Systems (ordered), Connections, Topology JSON | Product |
| Connection | — | Workflow (from System → to System) |
| Dashboard Link | — | System + Environment, optionally scoped to Workflow |
| Product Settings | AI config, PII masking, theme, retention, canvas rendering preferences | Product (1:1) |
| Investigation Session | Results JSON, AI analysis | Product + Workflow + Environment |

All foreign keys use `ON DELETE CASCADE` from Product downward, ensuring a product deletion cleanly removes all associated configuration. System and Workflow deletions cascade to their junction tables and connections respectively.

Flowark uses a hybrid storage approach: relational tables for entities with strong identity and querying needs, and a JSON column on the `workflows` table for the topology graph. **Product** is the top-level entity — everything (environments, tools, systems, workflows, log schema fields and settings) belongs to a Product.

**Entity Relationship Summary**

| Parent | Relationship | Child |
| --- | --- | --- |
| Product | has many | Environments |
| Product | has many | Tools |
| Product | has many | Systems |
| Product | has many | Workflows |
| Product | has one | Settings |
| Workflow | has many (ordered) | Systems (via workflow\_systems) |
| Workflow | has many | Connections |
| Connection | from / to | System |
| System | belongs to many | Environments (via system\_environments) |
| System | covered by one | Tool |
| System | has many | System Log Fields |
| Dashboard Link | belongs to | System + Environment |
| Dashboard Link | optionally tagged to | Workflow |

```json
{
  "nodes": [
    {
      "id": "node_1",
      "system_id": 1,
      "position": { "x": 100, "y": 200 },
      "is_entry_point": true
    },
    {
      "id": "node_2",
      "system_id": 3,
      "position": { "x": 400, "y": 200 },
      "is_entry_point": false
    }
  ],
  "connections": [
    {
      "id": "conn_1",
      "source_node_id": "node_1",
      "target_node_id": "node_2",
      "connection_type": "http",
      "label": "POST /process",
      "request": {
        "identifier_field": "correlation_id",
        "fields": ["order_id", "amount", "currency"]
      },
      "response": {
        "success_codes": [200, 201],
        "error_codes": [400, 500],
        "response_fields": ["transaction_id", "status"]
      },
      "correlation_mapping": {
        "upstream_field": "order_id",
        "downstream_field": "external_order_ref"
      }
    }
  ]
}
```

## 5. API Design

All endpoints live under `/api/v1/`. Responses follow a uniform envelope for errors. Swagger UI is auto-generated at `/swagger-ui.html` via Springdoc.

### 5.1 Conventions

- **Content type**: `application/json` for request and response bodies
- **Pagination**: only systems and workflows are paged, with the optional `?page=0&size=20&sort=name,asc` (size at most 200, sort fields whitelisted); the response includes `totalElements`, `totalPages`, `number`, `size`. Products, environments, tools and dashboard links return plain lists (products ordered by name, environments in creation order)
- **Error envelope**: `{ "timestamp": "...", "status": 400, "error": "Bad Request", "message": "Validation failed", "details": [ { "field": "name", "message": "must not be blank" } ] }`
- **Versioning**: URL path (`/api/v1/`); breaking changes increment the version
- **CORS**: configurable origins via `flowark.cors.allowed-origins` in `application.yml`

### 5.2 Products API

| Method | Path | Description | Request Body | Response | Status Codes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/v1/products` | List all products, ordered by name (not paged) | — | `ProductDTO[]` | 200 |
| GET | `/api/v1/products/{id}` | Get one product | — | `ProductDTO` | 200, 404 |
| POST | `/api/v1/products` | Create a product | `CreateProductRequest` | `ProductDTO` | 201, 400 |
| PUT | `/api/v1/products/{id}` | Update a product | `UpdateProductRequest` | `ProductDTO` | 200, 400, 404 |
| DELETE | `/api/v1/products/{id}` | Delete a product | — | — | 204, 404, 409 |

### 5.3 Systems API

| Method | Path | Description | Request Body | Response | Status Codes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/v1/systems` | List all systems | — | `Page<SystemDTO>` | 200 |
| GET | `/api/v1/systems/{id}` | Get one system | — | `SystemDTO` | 200, 404 |
| POST | `/api/v1/systems` | Create a system | `CreateSystemRequest` | `SystemDTO` | 201, 400 |
| PUT | `/api/v1/systems/{id}` | Update a system | `UpdateSystemRequest` | `SystemDTO` | 200, 400, 404 |
| DELETE | `/api/v1/systems/{id}` | Delete a system | — | — | 204, 404, 409 (if referenced by workflows) |

**CreateSystemRequest**:

```json
{
  "name": "Payment Service",
  "type": "microservice",
  "subtype": "Spring Boot",
  "environment": "production",
  "host": "https://payments.internal.corp.com",
  "toolId": 1,
  "icon": "server",
  "metadata": { "team": "payments", "region": "us-east-1" }
}
```

### 5.4 Tools API

| Method | Path | Description | Request Body | Response | Status Codes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/v1/tools` | List all tools | — | `Page<ToolDTO>` | 200 |
| GET | `/api/v1/tools/{id}` | Get one tool | — | `ToolDTO` | 200, 404 |
| POST | `/api/v1/tools` | Create a tool | `CreateToolRequest` | `ToolDTO` | 201, 400 |
| PUT | `/api/v1/tools/{id}` | Update a tool | `UpdateToolRequest` | `ToolDTO` | 200, 400, 404 |
| DELETE | `/api/v1/tools/{id}` | Delete a tool | — | — | 204, 404, 409 |

### 5.5 Workflows API

| Method | Path | Description | Request Body | Response | Status Codes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/v1/workflows` | List workflows (filterable by tags, favorites, entry point) | — | `Page<WorkflowSummaryDTO>` | 200 |
| GET | `/api/v1/workflows/{id}` | Get full workflow with topology | — | `WorkflowDetailDTO` | 200, 404 |
| POST | `/api/v1/workflows` | Create a workflow manually | `CreateWorkflowRequest` | `WorkflowDetailDTO` | 201, 400 |
| POST | `/api/v1/workflows/import` | Import workflows from JSON (array) | `ImportWorkflowsRequest` | `WorkflowDetailDTO[]` | 201, 400 |
| POST | `/api/v1/workflows/ai-extract` | AI-assisted extraction from code snippet | `AiExtractRequest` | `WorkflowDetailDTO[]` | 200, 400, 503 |
| PUT | `/api/v1/workflows/{id}` | Update a workflow | `UpdateWorkflowRequest` | `WorkflowDetailDTO` | 200, 400, 404 |
| PATCH | `/api/v1/workflows/{id}/favorite` | Toggle favorite status | `{ "is_favorite": true }` | `WorkflowSummaryDTO` | 200, 404 |
| PATCH | `/api/v1/workflows/{id}/tags` | Update tags | `{ "tags": ["critical", "payments"] }` | `WorkflowSummaryDTO` | 200, 404 |
| DELETE | `/api/v1/workflows/{id}` | Delete a workflow | — | — | 204, 404 |

**Query parameters for list**: `?tag=critical&favorite=true&entry_method=POST&search=payment&page=0&size=20`

### 5.6 Dashboard Links API

Dashboard links replace URL templates. Each link belongs to a System + Environment pair and is optionally tagged to a Workflow. They store a complete base URL plus a URL pattern with Mustache-style variables.

| Method | Path | Description | Request Body | Response | Status Codes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/v1/systems/{systemId}/dashboard-links` | List dashboard links for a system | — | `DashboardLinkDTO[]` | 200 |
| GET | `/api/v1/systems/{systemId}/dashboard-links?environmentId={envId}` | Filter by environment | — | `DashboardLinkDTO[]` | 200 |
| POST | `/api/v1/systems/{systemId}/dashboard-links` | Create a dashboard link | `CreateDashboardLinkRequest` | `DashboardLinkDTO` | 201, 400 |
| PUT | `/api/v1/dashboard-links/{id}` | Update a dashboard link | `UpdateDashboardLinkRequest` | `DashboardLinkDTO` | 200, 400, 404 |
| DELETE | `/api/v1/dashboard-links/{id}` | Delete a dashboard link | — | — | 204, 404 |

### 5.7 Investigation API

| Method | Path | Description | Request Body | Response | Status Codes |
| --- | --- | --- | --- | --- | --- |
| POST | `/api/v1/investigations/deep-links` | Generate deep links for a workflow + correlation ID | `GenerateDeepLinksRequest` | `DeepLinkResultDTO` | 200, 400 |
| POST | `/api/v1/investigations/sessions` | Start an investigation session (Phase 2) | `StartSessionRequest` | `InvestigationSessionDTO` | 201, 400 |
| GET | `/api/v1/investigations/sessions/{id}` | Get session status and results | — | `InvestigationSessionDTO` | 200, 404 |

**GenerateDeepLinksRequest**:

```json
{
  "workflow_id": 42,
  "correlation_id": "ord-2026-10-28-7f3a",
  "additional_variables": {
    "time_from": "2026-10-28T10:00:00Z",
    "time_to": "2026-10-28T11:00:00Z"
  }
}
```

**DeepLinkResultDTO**:

```json
{
  "workflow_id": 42,
  "correlation_id": "ord-2026-10-28-7f3a",
  "links": [
    {
      "node_id": "node_1",
      "system_name": "Payment Service",
      "tool": "Splunk Production",
      "url": "https://splunk.corp.com/en-US/app/search/search?q=search%20index%3Dpayments%20correlation_id%3D%22ord-2026-10-28-7f3a%22&earliest=2026-10-28T10:00:00Z&latest=2026-10-28T11:00:00Z",
      "linkName": "Search by correlation ID"
    }
  ],
  "missing_links": [
    {
      "node_id": "node_3",
      "system_name": "Fraud Check Lambda",
      "reason": "No tool configured for this system"
    }
  ]
}
```

### 5.8 Setup Wizard API

| Method | Path | Description | Request Body | Response | Status Codes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/v1/products/{productId}/setup/state` | Saved wizard progress, so the wizard can resume | — | `SetupStateDTO` | 200, 404 |
| PUT | `/api/v1/products/{productId}/setup/state` | Save a step; steps 1 to the saved step are validated | `SetupStepRequest` | `SetupStateDTO` | 200, 400, 404 |
| POST | `/api/v1/products/{productId}/setup/complete` | Apply the saved choices (rename product, create or update tools, mark setup complete) | — | `SetupStateDTO` | 200, 400, 404, 409 |
| POST | `/api/v1/products/{productId}/setup/validate-tool` | Check that a tool URL is well-formed. No connection is made: Flowark is read-only and never calls the tools it links to | `ValidateToolRequest` | `ValidationResultDTO` | 200, 400, 404 |

The wizard has five steps (product name, default mode, tools with base URLs, log schema, review). Step 4 collects nothing now that the identifier field and log index are set per system; it stays in the sequence so the flow and saved progress are stable.

### 5.9 Health and Meta

| Method | Path | Description | Response |
| --- | --- | --- | --- |
| GET | `/actuator/health` | Liveness and readiness probes | `{ "status": "UP" }` |
| GET | `/actuator/info` | Build version and git commit | `{ "build": { "version": "...", "time": "..." } }` |
| GET | `/swagger-ui.html` | Interactive API documentation | Swagger UI page |

## 6. Frontend Architecture

### 6.1 Project Structure

```
frontend/
├── index.html
├── vite.config.ts
├── tailwind.config.ts
├── tsconfig.json
├── package.json
├── src/
│   ├── main.tsx                    # App entry point
│   ├── App.tsx                     # Root layout + router
│   ├── api/                        # TanStack Query hooks + Axios client
│   │   ├── client.ts               # Axios instance with base URL, interceptors
│   │   ├── systems.ts              # useSystemsQuery, useCreateSystem, etc.
│   │   ├── workflows.ts            # useWorkflowsQuery, useWorkflowDetail, etc.
│   │   ├── tools.ts
│   │   ├── investigations.ts
│   │   └── setup.ts
│   ├── components/
│   │   ├── layout/                 # Shell, Sidebar, TopBar
│   │   ├── canvas/                 # React Flow wrappers
│   │   │   ├── WorkflowCanvas.tsx   # React Flow instance + controls
│   │   │   ├── SystemNode.tsx       # Custom node for systems
│   │   │   ├── ConnectionEdge.tsx   # Custom edge with enrichment badge
│   │   │   └── CanvasToolbar.tsx    # Zoom, fit, export actions
│   │   ├── panels/                 # Right-side detail panels
│   │   │   ├── NodeDetailPanel.tsx
│   │   │   ├── EdgeDetailPanel.tsx
│   │   │   └── InvestigationPanel.tsx
│   │   ├── forms/                  # Reusable form components
│   │   ├── investigation/          # Deep-link result cards
│   │   └── ui/                     # Primitives: Button, Input, Modal, Toast
│   ├── pages/
│   │   ├── DashboardPage.tsx       # Workflow list with filters + favorites
│   │   ├── WorkflowEditorPage.tsx  # Canvas + panels for one workflow
│   │   ├── InvestigatePage.tsx     # Correlation ID input → deep links
│   │   ├── SystemsPage.tsx         # System registry CRUD
│   │   ├── ToolsPage.tsx          # Tool + dashboard link management
│   │   └── SetupWizardPage.tsx     # First-run onboarding
│   ├── stores/
│   │   ├── canvasStore.ts          # Zustand: selected node/edge, panel open
│   │   └── uiStore.ts             # Zustand: sidebar collapsed, theme
│   ├── hooks/                      # Shared custom hooks
│   ├── types/                      # TypeScript interfaces mirroring DTOs
│   └── utils/                      # Formatters, validators, constants
└── tests/
    ├── components/
    └── pages/
```

### 6.2 Routing (React Router v6)

| Path | Page | Description |
| --- | --- | --- |
| `/` | `DashboardPage` | Workflow list, search, tag/favorite filters |
| `/workflows/new` | `WorkflowEditorPage` | Blank canvas for new workflow |
| `/workflows/:id` | `WorkflowEditorPage` | Edit existing workflow |
| `/investigate` | `InvestigatePage` | Select workflow + enter correlation ID |
| `/investigate/:workflowId` | `InvestigatePage` | Pre-selected workflow |
| `/systems` | `SystemsPage` | System registry |
| `/tools` | `ToolsPage` | Tool + dashboard link management |
| `/setup` | `SetupWizardPage` | First-run wizard (redirected to if no systems exist) |

### 6.3 State Management

**Server state** is managed by TanStack Query (React Query). Every API entity (systems, workflows, tools) has its own query key and mutation hooks in `src/api/`. Stale time is 30 seconds for list queries, infinite for detail queries (invalidated on mutation). Optimistic updates are used for favorites and tags.

**Client state** is managed by Zustand. Two stores:

- `canvasStore`: selectedNodeId, selectedEdgeId, isPanelOpen, panelMode ('node' | 'edge' | 'investigation'), zoomLevel. Reset when navigating between workflows.
- `uiStore`: sidebarCollapsed, theme ('light' | 'dark' | 'system'), toasts queue. Persisted to localStorage.

### 6.4 React Flow Integration

The workflow canvas is the core UI. React Flow handles:

- **Nodes** represent systems placed on the workflow. Custom `SystemNode` renders the system icon, name, type badge, and a status indicator (green if tool assigned, amber if not).
- **Edges** represent connections between systems. Custom `ConnectionEdge` renders the connection type label (POST /endpoint or kafka:topic-name) and a small badge showing enrichment completeness (e.g., "3/5 fields mapped").
- **Drag-and-drop** from a system palette (sidebar or a floating panel listing registered systems). On drop, a node is added to the topology JSON with the drop position.
- **On connect** (user drags a handle from one node to another), an `EdgeDetailPanel` opens to configure connection type, request/response fields, and correlation mapping.
- **Topology serialization**: the canvas auto-saves the `topology_json` (nodes array with positions + connections array) back to the workflow via a debounced PUT call (500ms after last change).

### 6.5 Component Hierarchy (Key Screens)

**WorkflowEditorPage**:

```
WorkflowEditorPage
├── CanvasToolbar (zoom, fit-view, export, undo/redo)
├── SystemPalette (draggable list of registered systems)
├── WorkflowCanvas (React Flow)
│   ├── SystemNode × N
│   └── ConnectionEdge × N
└── DetailPanel (conditional)
    ├── NodeDetailPanel (system info, tool link)
    ├── EdgeDetailPanel (connection config form)
    └── InvestigationPanel (deep-link results)
```

**InvestigatePage**:

```
InvestigatePage
├── WorkflowSelector (dropdown or search)
├── CorrelationIdInput (text field + time range picker)
├── GenerateButton
└── DeepLinkResults
    ├── WorkflowMiniMap (read-only React Flow, nodes colored by link status)
    └── LinkCard × N (system name, tool name, clickable URL, copy button)
```

### 6.6 Build & Embedding

Vite builds the React app into `frontend/dist/`. The Gradle build copies this into `src/main/resources/static/` via the `com.github.node-gradle.node` plugin during the `processResources` phase. Spring Boot serves the SPA with a catch-all forwarding rule: any request not matching `/api/**` or `/actuator/**` returns `index.html`, allowing client-side routing.

```kotlin
// build.gradle snippet (illustrative; this repo uses the Groovy DSL)
plugins {
    id("com.github.node-gradle.node") version "7.0.1"
}

node {
    version.set("20.11.0")
    download.set(true)
    nodeProjectDir.set(file("frontend"))
}

tasks.register<com.github.gradle.node.npm.task.NpmTask>("npmBuild") {
    args.set(listOf("run", "build"))
    dependsOn(tasks.npmInstall)
}

tasks.processResources {
    dependsOn("npmBuild")
    from("frontend/dist") { into("static") }
}
```

## 7. Backend Architecture

### 7.1 Package Structure

```
com.flowark/
├── FlowarkApplication.java            # Spring Boot main class
├── config/
│   ├── WebConfig.java                  # CORS, SPA forwarding
│   ├── CacheConfig.java                # Caffeine cache beans
│   ├── JacksonConfig.java              # ObjectMapper customization
│   └── OpenApiConfig.java              # Springdoc/Swagger configuration
├── domain/
│   ├── model/                          # JPA entities
│   │   ├── SystemEntity.java
│   │   ├── Tool.java
│   │   ├── DashboardLink.java
│   │   └── Workflow.java               # topology_json stored as JSON column
│   ├── repository/                     # Spring Data JPA repositories
│   │   ├── SystemRepository.java
│   │   ├── ToolRepository.java
│   │   ├── DashboardLinkRepository.java
│   │   └── WorkflowRepository.java
│   └── service/                        # Business logic
│       ├── SystemService.java
│       ├── ToolService.java
│       ├── WorkflowService.java
│       ├── InvestigationService.java   # Deep-link generation orchestrator
│       └── SetupService.java
├── deeplink/
│   ├── DeepLinkEngine.java             # Link variable resolution
│   ├── LinkRenderer.java               # Mustache-style URL rendering
│   └── adapter/                        # Per-tool URL strategies
│       ├── ToolAdapter.java             # Interface
│       ├── SplunkAdapter.java
│       ├── DatadogAdapter.java
│       ├── ElkAdapter.java
│       ├── DynatraceAdapter.java
│       ├── GrafanaAdapter.java
│       ├── CloudWatchAdapter.java
│       └── CustomAdapter.java          # Generic template-only adapter
├── web/
│   ├── controller/                     # REST controllers
│   │   ├── SystemController.java
│   │   ├── ToolController.java
│   │   ├── WorkflowController.java
│   │   ├── InvestigationController.java
│   │   └── SetupController.java
│   ├── dto/                            # Request/response DTOs
│   │   ├── system/
│   │   ├── workflow/
│   │   ├── tool/
│   │   ├── investigation/
│   │   └── ErrorResponse.java
│   ├── mapper/                         # MapStruct entity ↔ DTO mappers
│   └── exception/
│       ├── GlobalExceptionHandler.java  # @ControllerAdvice
│       ├── ResourceNotFoundException.java
│       └── ConflictException.java
└── migration/
    └── db/
        ├── h2/       V1__init.sql
        ├── postgresql/ V1__init.sql
        └── sqlite/   V1__init.sql
```

### 7.2 Key Design Patterns

**Repository pattern**: Spring Data JPA repositories provide CRUD. Custom queries use `@Query` with JPQL for filtered workflow listing (by tag, favorite, search text).

**Service layer**: all business logic in `@Service` classes. Controllers are thin — validate input, delegate to service, return DTO. The `InvestigationService` orchestrates deep-link generation by:

1. Loading the workflow and parsing its topology JSON
2. For each node, resolving the system's tool
3. For each tool, finding matching dashboard links
4. Rendering each template with the correlation ID and additional variables
5. Collecting results into a `DeepLinkResultDTO` with both successful links and missing-link explanations

**Adapter pattern** (`ToolAdapter interface): each` tool type has an adapter that knows its URL conventions. The `CustomAdapter` is the fallback that uses raw dashboard link patterns. Adapters are Spring beans, selected at runtime via a `Map<ToolType, ToolAdapter>` injected by Spring.

```java
public interface ToolAdapter {
    ToolType supports();
    String renderUrl(DashboardLink link,
                     Map<String, String> variables);
    List<DashboardLink> defaultLinks();
}
```

**MapStruct mappers**: entity ↔ DTO conversion is generated at compile time, avoiding reflection overhead.

**Global exception handling**: `@ControllerAdvice` catches `ResourceNotFoundException` (404), `ConflictException` (409), `MethodArgumentNotValidException` (400), and any uncaught exception (500), formatting all into the uniform `ErrorResponse` envelope.

### 7.3 JSON Column Handling

The `topology_json` column in the `workflows` table stores the full graph topology. Hibernate handles this via a custom `JsonType` (using `hypersistence-utils`):

```java
@Entity
@Table(name = "workflows")
public class Workflow {
    @Type(JsonType.class)
    @Column(name = "topology_json", columnDefinition = "json")
    private TopologyGraph topologyJson;
}
```

`TopologyGraph` is a plain POJO with `List<TopologyNode>` and `List<TopologyConnection>`, serialized/deserialized by Jackson. For H2 (which has no native JSON type), the column is stored as `CLOB`; for PostgreSQL, it uses `jsonb`; for SQLite, `TEXT`. Flyway migrations handle the vendor-specific DDL.

### 7.4 Configuration Profiles

| Profile | Database | Use Case |
| --- | --- | --- |
| `default` | H2 in-memory | Development, quick start |
| `h2-file` | H2 file-based (`./flowark-data`) | Persistent local dev |
| `postgres` | PostgreSQL | Production |
| `sqlite` | SQLite | Lightweight single-user |
| `docker` | PostgreSQL (from env vars) | Container deployment |

Activated via `SPRING_PROFILES_ACTIVE` or `--spring.profiles.active`.

## 8. Deep Link Generation Engine

The deep-link engine is the core investigation feature for the MVP. It generates clickable URLs that open each tool at the exact search query for a given correlation ID, so support engineers can jump directly into the right logs without manually constructing queries.

### 8.1 Dashboard Link System

Dashboard links use a Mustache-style variable syntax with double braces:

```
https://splunk.corp.com/en-US/app/search/search?q=search%20index%3D{{index}}%20{{identifier_field}}%3D%22{{correlation_id}}%22&earliest={{time_from}}&latest={{time_to}}
```

**Variable categories**:

| Category | Variables | Source |
| --- | --- | --- |
| Investigation input | `correlation_id`, `time_from`, `time_to`, `time_from_epoch`, `time_to_epoch` (milliseconds) | Provided by the user at investigation time (time range defaults to the last hour) |
| Tool context | `base_url`, plus any tokens in the tool's `variables` (for example `datasource`, `region`) | The tool's base URL for the selected environment, and its configured variables |
| System context | `system_name`, `index`, `identifier_field`, `environment` | The system's `log_index` (default `*`) and `identifier_field` (default `correlationId`), and the selected environment |

Variable resolution order: tool variables are applied first, then the built-in tokens above, so a tool variable can never override `base_url`, `correlation_id` or the time range. Values are percent-encoded. Unresolved variables are left as literal `{{var_name}}` in the URL and flagged in the response.

### 8.2 Adapter Architecture

each tool type has a dedicated adapter that knows the tool's URL conventions and can provide sensible default dashboard links during setup.

```
┌─────────────────────────────────────────────────────┐
│            InvestigationService                   │
│  generateDeepLinks(workflowId, correlationId)      │
└──────────────────────────┬──────────────────────────┘
                                 │
                    ┌───────────┴───────────┐
                    │  DeepLinkEngine       │
                    │  resolve(link,         │
                    │    variables)         │
                    └───────────┬───────────┘
                                │
           ┌─────────────────┼─────────────────┐
           ▼                 ▼                 ▼
┌───────────────┐ ┌───────────────┐ ┌───────────────┐
│ SplunkAdapter │ │ DatadogAdapter│ │ CustomAdapter │
│ renderUrl()   │ │ renderUrl()   │ │ renderUrl()   │
│ defaults()    │ │ defaults()    │ │ defaults()    │
└───────────────┘ └───────────────┘ └───────────────┘
```

### 8.3 Default Dashboard Links per Tool

**Splunk**:

- Search by correlation ID: `{{base_url}}/en-US/app/search/search?q=search%20index%3D{{index}}%20{{identifier_field}}%3D%22{{correlation_id}}%22&earliest={{time_from}}&latest={{time_to}}`
- Search by error: `{{base_url}}/en-US/app/search/search?q=search%20index%3D{{index}}%20level%3DERROR&earliest={{time_from}}&latest={{time_to}}`

**Datadog**:

- Log search: `{{base_url}}/logs?query={{identifier_field}}%3A{{correlation_id}}&from_ts={{time_from_epoch}}&to_ts={{time_to_epoch}}`
- APM trace: `{{base_url}}/apm/traces?query={{identifier_field}}%3A{{correlation_id}}`

**ELK / Kibana**:

- Discover: `{{base_url}}/app/discover#/?_a=(query:(query_string:(query:'{{identifier_field}}:{{correlation_id}}')))`

**Dynatrace**:

- Log viewer: `{{base_url}}/#loganalysis;query={{identifier_field}}%20%3D%20%22{{correlation_id}}%22`

**Grafana**:

- Explore: `{{base_url}}/explore?left=[["{{time_from}}","{{time_to}}","{{datasource}}",{"expr":"{{identifier_field}}={{correlation_id}}"}]]`

**CloudWatch**:

- Log Insights: `{{base_url}}/cloudwatch/home?region={{region}}#logsV2:logs-insights$3FqueryDetail$3D~(query~'fields*20*40timestamp*2c*20*40message*0a*7c*20filter*20{{identifier_field}}*3d*22{{correlation_id}}*22)`

### 8.4 Generation Flow

1. User submits `workflow_id`, `correlation_id`, and optional `time_from`/`time_to`
2. `InvestigationService` loads the workflow and parses `topology_json`
3. For each node in the topology: a. Resolve the `SystemEntity` by `system_id` b. Look up the system's `Tool` c. If no tool assigned → add to `missing_links` with reason d. If tool found → load `DashboardLink`s for that tool e. For each template, build the variable map:
   - Start with dashboard link defaults (`variables` column)
   - Overlay system context (name, host, type)
   - Overlay connection context (identifier\_field from inbound edge)
   - Overlay user-supplied variables (correlation\_id, time range) f. Call the appropriate `ToolAdapter.renderUrl()` g. Flag any unresolved `{{variables}}` in the result
4. Return `DeepLinkResultDTO` with `links[]` and `missing_links[]`

### 8.5 Extensibility

To add a new tool type, a developer:

1. Adds a new enum value to `ToolType`
2. Creates a class implementing `ToolAdapter`
3. Annotates it with `@Component` — Spring auto-registers it
4. Provides default dashboard links in the `defaultLinks()` method

No changes to the engine, service, or controller are required.

## 9. Caching Strategy

Flowark uses Caffeine as an in-process cache. Since the MVP runs as a single instance, an in-process cache avoids external infrastructure. The cache sits in front of the database for read-heavy, rarely-changing configuration data.

### 9.1 What Is Cached

| Cache Name | Key | Value | Max Size | TTL | Eviction Trigger |
| --- | --- | --- | --- | --- | --- |
| `systems` | system ID | `SystemEntity` | 500 | 10 min | Create/Update/Delete system |
| `tools` | tool ID | `Tool` | 100 | 10 min | Create/Update/Delete tool |
| `dashboard-links` | tool ID | `List<DashboardLink>` | 100 | 10 min | Create/Update/Delete template |
| `workflow-topology` | workflow ID | parsed `TopologyGraph` | 200 | 5 min | Update workflow topology |
| `setup-status` | singleton | `SetupStatusDTO` | 1 | 1 min | Any system or tool mutation |

### 9.2 What Is NOT Cached

- **Workflow list queries** (paginated, filtered, sorted) — too many key combinations; database query is fast enough with proper indexing.
- **Investigation results** — each investigation is a unique correlation ID; results are generated on-demand and not stored.
- **Workflow detail (full DTO)** — the topology portion is cached separately; the rest is assembled fresh to ensure tag/favorite changes are immediate.

### 9.3 Invalidation Rules

Cache invalidation follows a write-through pattern. Service methods that perform writes call `@CacheEvict` on the relevant cache:

```java
@CacheEvict(value = "systems", key = "#id")
public SystemEntity updateSystem(Long id, UpdateSystemRequest req) { ... }

@CacheEvict(value = "dashboard-links", key = "#systemId")
public DashboardLink createDashboardLink(Long systemId, CreateDashboardLinkRequest req) { ... }
```

For the `setup-status` cache, any mutation on systems or tools evicts the singleton entry, since setup completeness depends on whether at least one system and one tool exist.

### 9.4 Configuration

```yaml
# application.yml
flowark:
  cache:
    systems:
      max-size: 500
      ttl-minutes: 10
    tools:
      max-size: 100
      ttl-minutes: 10
    dashboard-links:
      max-size: 100
      ttl-minutes: 10
    workflow-topology:
      max-size: 200
      ttl-minutes: 5
```

All cache sizes and TTLs are externally configurable. In a future multi-instance deployment, Caffeine can be replaced with Redis by swapping the `CacheConfig` bean without changing service code.

## 10. Use Case Diagrams

### 10.1 Actors

- **Support Engineer (L1–L3)**: The primary user. Investigates data-flow issues by entering a correlation ID and following deep links into tools.
- **Platform Engineer / DevOps**: Configures the system — registers systems, sets up tools and dashboard links, designs workflows.
- **Team Lead**: Views workflow dashboard, manages favorites and tags for team-relevant workflows.
- **AI Agent (Phase 2)**: Automated agent that queries logs and suggests root causes. Not an MVP actor.

### 10.2 Use Cases by Actor

**Support Engineer**:

- UC-01: Investigate a data-flow issue (select workflow → enter correlation ID → generate deep links → open tools)
- UC-02: View investigation results on the workflow map (nodes colored by link availability)
- UC-03: Copy a deep link URL for sharing with another team member
- UC-04: Filter workflows by tag or favorite to find the right one quickly

**Platform Engineer**:

- UC-05: Register a new system (name, type, host, environment)
- UC-06: Configure a tool (Splunk, Datadog, ELK, etc.)
- UC-07: Create and edit dashboard links for a tool
- UC-08: Design a workflow on the visual canvas (drag systems, draw connections)
- UC-09: Enrich connections with request/response fields and correlation mappings
- UC-10: Import workflows from JSON export
- UC-11: Run first-time setup wizard

**Team Lead**:

- UC-12: Mark workflows as favorites
- UC-13: Tag workflows for categorization (e.g., "critical", "payments", "onboarding")
- UC-14: View all workflows on the dashboard with filters

### 10.3 Use Case → PRD Traceability

| Use Case | PRD Requirement |
| --- | --- |
| UC-01 | PR-01, PR-07, PR-08 |
| UC-02 | PR-07, PR-08 |
| UC-04 | PR-05, PR-06 |
| UC-05 | PR-02 |
| UC-06 | PR-09 |
| UC-07 | PR-10 |
| UC-08 | PR-03 |
| UC-09 | PR-04 |
| UC-10 | PR-03 |
| UC-11 | PR-12 |
| UC-12, UC-13 | PR-05, PR-06 |
| UC-14 | PR-05 |

## 11. Distribution & Deployment

Flowark ships as a single artifact: a fat JAR containing both the Spring Boot backend and the React frontend. This simplifies deployment to a single `java -jar flowark.jar`.

### 11.1 Build Artifacts

| Artifact | Format | Contents |
| --- | --- | --- |
| `flowark-<version>.jar` | Executable JAR | Spring Boot app + React SPA in `/static/` |
| `flowark:<version>` | Docker image | OpenJDK 21 slim + JAR, exposes port 8080 |
| Helm chart | `flowark/` chart | K8s Deployment, Service, ConfigMap, optional Ingress |

### 11.2 Standalone JAR

```bash
# Build
./gradlew clean build -Pproduction

# Run with H2 (default)
java -jar build/libs/flowark-1.0.0.jar

# Run with PostgreSQL
java -jar build/libs/flowark-1.0.0.jar \
  --spring.profiles.active=postgres \
  --spring.datasource.url=jdbc:postgresql://db:5432/flowark \
  --spring.datasource.username=flowark \
  --spring.datasource.password=secret

# Run with MySQL
java -jar build/libs/flowark-1.0.0.jar \
  --spring.profiles.active=mysql \
  --spring.datasource.url=jdbc:mysql://db:3306/flowark \
  --spring.datasource.username=flowark \
  --spring.datasource.password=secret

# Run with SQLite
java -jar build/libs/flowark-1.0.0.jar \
  --spring.profiles.active=sqlite
```

### 11.3 Docker

```dockerfile
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY target/flowark-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
```

```bash
# Build and run
docker build -t flowark:latest .
docker run -p 8080:8080 flowark:latest

# With PostgreSQL via docker-compose
docker-compose up
```

**docker-compose.yml** (provided in the repo):

```yaml
services:
  flowark:
    image: flowark:latest
    ports: ["8080:8080"]
    environment:
      SPRING_PROFILES_ACTIVE: docker
      SPRING_DATASOURCE_URL: jdbc:postgresql://db:5432/flowark
      SPRING_DATASOURCE_USERNAME: flowark
      SPRING_DATASOURCE_PASSWORD: secret
    depends_on: [db]
  db:
    image: postgres:16-alpine
    environment:
      POSTGRES_DB: flowark
      POSTGRES_USER: flowark
      POSTGRES_PASSWORD: secret
    volumes: ["pgdata:/var/lib/postgresql/data"]
volumes:
  pgdata:
```

### 11.4 Kubernetes (AKS / EKS / GKE)

The Helm chart deploys Flowark as a single-replica Deployment with a Service and an optional Ingress. Key values:

```yaml
# values.yaml
replicaCount: 1
image:
  repository: ghcr.io/tathagataroy/flowark
  tag: "1.0.0"
service:
  type: ClusterIP
  port: 8080
ingress:
  enabled: false
  className: nginx
  hosts:
    - host: flowark.internal.corp.com
      paths: [{path: /, pathType: Prefix}]
env:
  SPRING_PROFILES_ACTIVE: postgres
  SPRING_DATASOURCE_URL: jdbc:postgresql://postgres-svc:5432/flowark
```

```bash
helm install flowark ./charts/flowark -f values-prod.yaml
```

### 11.5 Configuration Precedence

1. Command-line arguments (`--key=value`)
2. Environment variables (`SPRING_DATASOURCE_URL`)
3. `application-{profile}.yml` (profile-specific)
4. `application.yml` (defaults)

All Flowark-specific settings live under the `flowark:` namespace in YAML.

## 12. Testing Strategy

Flowark follows test-driven development (TDD): test scenarios are defined from PRD requirements before implementation begins. The test pyramid guides the ratio: many unit tests, a moderate number of integration tests, and a few end-to-end tests.

### 12.1 Test Pyramid

| Layer | Tool | Count Target | Scope |
| --- | --- | --- | --- |
| Unit | JUnit 5 + Mockito | \~70% of tests | Service logic, adapters, mappers, template rendering |
| Integration | Spring Boot Test + Testcontainers | \~25% | Controller → service → DB round-trips, Flyway migrations |
| E2E | Playwright (React) | \~5% | Critical user flows: setup wizard, investigation |
| Frontend Unit | Vitest + React Testing Library | Separate suite | Component rendering, store behavior |

### 12.2 TDD: Test Scenarios from PRD

Each PRD requirement generates test scenarios before any implementation:

**PR-01 (System Registry)**:

- `shouldCreateSystemWithAllFields`
- `shouldRejectSystemWithBlankName`
- `shouldRejectDuplicateSystemName`
- `shouldReturnSystemById`
- `shouldReturn404ForNonexistentSystem`
- `shouldDeleteSystem`
- `shouldReturn409WhenDeletingSystemReferencedByWorkflow`

**PR-03 (Workflow Canvas)**:

- `shouldCreateWorkflowWithEntryPoint`
- `shouldSaveTopologyJsonOnUpdate`
- `shouldParseTopologyWithNodesAndConnections`
- `shouldPreserveNodePositionsOnSave`
- `shouldRejectInvalidTopologyJson`

**PR-04 (Enriched Connections)**:

- `shouldStoreRequestFieldsOnConnection`
- `shouldStoreResponseExpectationsOnConnection`
- `shouldStoreCorrelationMapping`
- `shouldAllowConnectionWithoutCorrelationMapping` (with nudge)

**PR-07 (Deep Link Generation)**:

- `shouldGenerateDeepLinksForAllNodesWithTools`
- `shouldReportMissingLinksForNodesWithoutTools`
- `shouldResolveCorrelationIdVariable`
- `shouldResolveTimeRangeVariables`
- `shouldUseTemplateDefaultsForUnprovidedVariables`
- `shouldFlagUnresolvedVariables`
- `shouldReturn400ForMissingCorrelationId`

**PR-09 (Tool CRUD)**:

- `shouldCreateSplunkTool`
- `shouldCreateDatadogTool`
- `shouldProvideDefaultTemplatesOnCreation`
- `shouldDeleteToolAndCascadeToTemplates`

**PR-10 (Dashboard Links)**:

- `shouldRenderSplunkSearchUrl`
- `shouldRenderDatadogLogUrl`
- `shouldRenderKibanaDiscoverUrl`
- `shouldHandleMissingVariablesGracefully`
- `shouldUrlEncodeVariableValues`

**PR-12 (Setup Wizard)**:

- `shouldReturnIncompleteWhenNoSystemsExist`
- `shouldReturnCompleteWhenSystemAndToolExist`
- `shouldRedirectToSetupOnFirstVisit`

### 12.3 Integration Test Setup

Integration tests use `@SpringBootTest` with an H2 in-memory database (the `default` profile). Each test class uses `@Transactional` for automatic rollback. For PostgreSQL-specific behavior, Testcontainers spins up a temporary PostgreSQL instance:

```java
@SpringBootTest
@Testcontainers
@ActiveProfiles("postgres-test")
class WorkflowRepositoryPostgresIT {
    @Container
    static PostgreSQLContainer<?> pg =
        new PostgreSQLContainer<>("postgres:16-alpine");
}
```

### 12.4 Frontend Testing

Frontend tests use Vitest (fast, Vite-native) with React Testing Library:

- **Component tests**: render components with mock data, assert DOM output
- **Store tests**: test Zustand stores in isolation
- **Canvas tests**: mock React Flow hooks, verify node/edge operations
- **API hook tests**: use MSW (Mock Service Worker) to intercept API calls

### 12.5 CI Pipeline

```yaml
# .github/workflows/ci.yml
jobs:
  test:
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { java-version: 21, distribution: temurin }
      - uses: actions/setup-node@v4
        with: { node-version: 20 }
      - run: cd frontend && npm ci && npm test
      - run: ./gradlew check -Pci
      - uses: actions/upload-artifact@v4
        with: { name: test-reports, path: build/reports/ }
```

The `ci` Gradle task activates Testcontainers for PostgreSQL and MySQL integration tests and generates a JaCoCo coverage report. Target: 80% line coverage on service and adapter classes.

## 13. Security Considerations

### 13.1 MVP Security Posture

The MVP is an internal tool, not exposed to the internet. Security focuses on input safety and preventing accidental data leaks rather than authentication (which is deferred to Phase 2).

### 13.2 Input Validation

All request bodies are validated via Jakarta Bean Validation annotations:

```java
public record CreateSystemRequest(
    @NotBlank @Size(max = 255) String name,
    @NotNull SystemType type,
    @Size(max = 100) String subtype,
    @Size(max = 100) String environment,
    @Size(max = 500) String host,
    Long toolId,
    @Size(max = 50) String icon,
    Map<String, Object> metadata
) {}
```

The `topology_json` field is validated against the topology schema before persistence: nodes must reference existing system IDs, connection types must be from the allowed enum, and positions must be non-negative numbers.

### 13.3 SQL Injection Prevention

All database access goes through Spring Data JPA with parameterized queries. No raw SQL string concatenation. Custom `@Query` methods use named parameters:

```java
@Query("SELECT w FROM Workflow w WHERE w.name LIKE %:search%")
Page<Workflow> searchByName(@Param("search") String search, Pageable pageable);
```

### 13.4 XSS Prevention

The React frontend uses JSX, which auto-escapes rendered values. No `dangerouslySetInnerHTML` is used. On the backend, system names and workflow descriptions are sanitized on input (stripped of HTML tags).

### 13.5 CORS Configuration

Configurable via `flowark.cors.allowed-origins` in `application.yml`. Default: `http://localhost:5173` (Vite dev server). In production (SPA served from the JAR), CORS is not needed since frontend and backend share the same origin.

### 13.6 PII Data Masking (Groundwork)

The MVP does not query log data directly, but the deep-link URL may contain a correlation ID that could be considered sensitive. Phase 2 (AI-assisted investigation) will introduce a `PiiMaskingService` with configurable regex patterns for:

- Email addresses
- Credit card numbers
- Social security numbers
- Phone numbers
- Custom patterns defined per organization

The masking service will sit between the log data source and the AI model, ensuring no PII reaches external AI APIs. The MVP lays the groundwork by:

1. Defining the `PiiPattern` entity and configuration table
2. Providing a toggle in `application.yml`: `flowark.pii-masking.enabled: false`
3. Reserving the `/api/v1/pii-patterns` endpoint namespace

### 13.7 Secrets Management

Tool credentials (API keys, tokens) are stored in the `auth_config` JSON column of `tools`. In the MVP, these are stored as plaintext in the database (acceptable for an internal tool with local storage). Phase 2 will add:

- Encryption at rest via Jasypt or Spring Vault integration
- Support for external secret stores (AWS Secrets Manager, Azure Key Vault, HashiCorp Vault)

## 14. Wireframes

This section collects interactive wireframes and visual prototypes that demonstrate Flowark's key UI surfaces. Each wireframe is a self-contained artifact that can be opened for hands-on exploration.

### 14.1 Topology Canvas

The topology canvas is Flowark's central UI surface — a drag-and-drop graph where support engineers trace data flow across distributed systems. The interactive wireframe below demonstrates the core canvas behaviours.

**Live wireframe:** [Flowark Canvas Preview](https://claude.ai/artifact/UfwoPABczma9k1bq36zjyv)

**What the wireframe covers:**

- **Node rendering** — each system is a rounded card showing name, type badge and status indicator. Nodes are draggable; the canvas pans with click-and-drag on the background.
- **Edge routing** — connections use bézier curves with protocol-aware labels (HTTP sync in blue, Kafka async in orange). Each edge carries a pill-shaped badge showing the connection name.
- **Edge detail panel** — clicking an edge opens a pinned detail panel below the canvas showing connection metadata, log hints (log source, search query, direct link fields) and the associated systems.
- **Hover hints** — hovering an edge shows a tooltip with a quick summary of log hints and the connection protocol.
- **Minimap and zoom** — a corner minimap shows the viewport position; mouse-wheel zooms the canvas.
- **Legend** — a collapsible legend explains node types, edge styles and status colours.
- **Dark / light theme** — the canvas respects prefers-color-scheme and renders correctly in both themes with a dot-grid background.

**Sample topology in the wireframe:**

| Node | Type | Role |
| --- | --- | --- |
| Order API | Microservice | Entry point — receives HTTP requests |
| Inventory Service | Microservice | Synchronous downstream — stock lookup |
| Kafka | Message broker | Async handoff — order.placed topic |
| Warehouse Consumer | Consumer | Terminal — consumes from Kafka |

Three edges demonstrate the two connection styles: one synchronous HTTP call (Order API → Inventory Service) and two asynchronous Kafka legs (Order API → Kafka publish, Kafka → Warehouse Consumer consume).

### 14.2 Future Wireframes

Planned wireframes for subsequent PRDs:

- **Investigation view** — the read-only trace overlay that highlights a single correlation ID's path through the topology, with pass/fail badges per node.
- **Setup wizard** — the step-by-step onboarding flow for creating a product, adding systems and wiring connections.
- **Dashboard-link panel** — the configuration UI for attaching Splunk / Datadog / Grafana deep-links to systems and connections.

## 15. Performance & Observability

### 15.1 Performance Targets

| Operation | Target | Notes |
| --- | --- | --- |
| Page load (SPA) | < 2s | Gzipped assets, code splitting by route |
| API list endpoints | < 500ms | Paginated, indexed queries |
| API detail endpoints | < 200ms | Single-row fetch, cached |
| Deep-link generation | < 2s | Template rendering is CPU-only; no external calls in MVP |
| Canvas interaction | 60 fps | React Flow handles virtualization for large graphs |

### 15.2 Database Indexing

```sql
-- workflows
CREATE INDEX idx_workflows_entry ON workflows(entry_method, entry_endpoint);
CREATE INDEX idx_workflows_favorite ON workflows(is_favorite);
CREATE INDEX idx_workflows_name ON workflows(name);

-- systems
CREATE INDEX idx_systems_name ON systems(name);
CREATE INDEX idx_systems_type ON systems(type);
CREATE INDEX idx_systems_tool ON systems(tool_id);
CREATE INDEX idx_systems_boundary ON systems(boundary);

-- dashboard_links
CREATE INDEX idx_dashboard_links_tool ON dashboard_links(tool_id);
```

For workflow tag filtering: since tags are stored as a comma-separated string, the MVP uses `LIKE '%tag%'` with a full table scan. At scale (>1000 workflows), this will be migrated to a `workflow_tags` junction table or PostgreSQL array column with a GIN index.

### 15.3 Frontend Performance

- **Code splitting**: Vite splits by route using `React.lazy()`. The investigation page and editor page are separate chunks.
- **React Flow virtualization**: only visible nodes and edges are rendered. Graphs with 50+ nodes remain smooth.
- **Debounced saves**: topology changes are debounced at 500ms to avoid flooding the backend during rapid drag-and-drop.
- **Optimistic updates**: favorite and tag mutations update the UI immediately, rolling back on error.

### 15.4 Backend Observability

Spring Boot Actuator provides:

| Endpoint | Purpose |
| --- | --- |
| `/actuator/health` | Liveness and readiness probes for K8s |
| `/actuator/health/db` | Database connectivity check |
| `/actuator/info` | Build version, git commit, Java version |
| `/actuator/metrics` | Micrometer metrics (JVM, HTTP, cache stats) |
| `/actuator/prometheus` | Prometheus-format metrics export (optional dependency) |

**Key metrics exposed**:

- `flowark.investigations.generated` — counter of deep-link generation requests
- `flowark.investigations.links.total` — total links generated
- `flowark.investigations.links.missing` — links that could not be generated
- `flowark.cache.hits` / `flowark.cache.misses` — per cache name
- Standard Spring Boot HTTP metrics (request count, latency percentiles)

### 15.5 Structured Logging

Flowark uses SLF4J with Logback. In production, logs are emitted as JSON (configured via `logback-spring.xml` with the `production` profile):

```json
{
  "timestamp": "2026-10-28T14:30:00.123Z",
  "level": "INFO",
  "logger": "c.f.d.s.InvestigationService",
  "message": "Deep links generated",
  "workflowId": 42,
  "correlationId": "ord-2026-10-28-7f3a",
  "linksGenerated": 5,
  "linksMissing": 1,
  "durationMs": 83
}
```

MDC context includes `requestId` (UUID per HTTP request) for tracing. In development, logs use a human-readable format.

### 15.6 Health Check Strategy

The `/actuator/health` endpoint aggregates:

- **Database**: connection pool active/idle counts, query timeout
- **Disk space**: minimum 100MB free
- **Application**: custom `FlowarkHealthIndicator` checks that at least one system and one tool exist (returns `UP` with a `setup_complete: false` detail if not)

Kubernetes probes:

```yaml
livenessProbe:
  httpGet: { path: /actuator/health/liveness, port: 8080 }
  initialDelaySeconds: 30
  periodSeconds: 10
readinessProbe:
  httpGet: { path: /actuator/health/readiness, port: 8080 }
  initialDelaySeconds: 10
  periodSeconds: 5
```
